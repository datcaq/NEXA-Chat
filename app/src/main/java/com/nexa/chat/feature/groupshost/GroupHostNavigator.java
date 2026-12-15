package com.nexa.chat.feature.groupshost;

import android.app.Activity;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.Button;
import android.widget.LinearLayout;
import android.view.View;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nexa.chat.R;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.GroupsIntegration;
import com.nexa.chat.feature.groups.ui.GroupsActivity;
import com.nexa.chat.feature.messaging.realtime.GroupChatWire;

import java.util.List;
import java.util.UUID;

/** Account-scoped entry point. The dialog belongs to the foreground GroupsActivity. */
public final class GroupHostNavigator implements GroupsIntegration.ChatNavigator, AutoCloseable {
    private final GroupsAccountScope scope;
    private final Function<UUID, GroupHostAdapter> adapters;
    private final BooleanSupplier sendScope;
    private Window window;
    private boolean closed;
    // Only unsent text can cross GroupsActivity recreation within this navigator.
    private UUID draftGroup;
    private String quarantine;

    private void forget() {
        draftGroup = null;
        quarantine = null;
    }

    GroupHostNavigator(GroupsAccountScope scope, Function<UUID, GroupHostAdapter> adapters) {
        this.scope = scope;
        this.adapters = adapters;
        sendScope = scope::hasAccess;
    }

    public GroupHostNavigator(GroupsAccountScope scope) {
        this(scope, id -> GroupHostAdapter.create(scope, id));
    }

    public GroupHostNavigator(GroupsAccountScope scope, ForegroundAuthSession auth,
                              OkHttpClient template, HttpUrl origin, BooleanSupplier exclusive) {
        this.scope = scope;
        sendScope = () -> exclusive.getAsBoolean() && origin.isHttps()
                && auth.serverSessionId(scope.userId(), scope.epoch()).isPresent();
        var ui = new android.os.Handler(android.os.Looper.getMainLooper());
        adapters = id -> {
            if (!installed() || !exclusive.getAsBoolean() || !origin.isHttps()) return null;
            // Re-read on each foreground/reconnect. Never use the local epoch as server identity.
            return auth.serverSessionId(scope.userId(), scope.epoch())
                    .map(sid -> GroupHostAdapter.scoped(scope, id, sid, auth, template, origin, ui::post))
                    .orElse(null);
        };
    }

    public boolean hasWindow() { return window != null; }

    private boolean installed() {
        var dependencies = GroupsIntegration.get();
        return !closed && dependencies != null && dependencies.scope == scope
                && dependencies.chat == this && scope.hasAccess();
    }

    @Override public void open(Activity activity, String conversationId) {
        if (!(activity instanceof GroupsActivity) || !installed()) return;
        var host = (GroupsActivity) activity;
        if (!resumed(host)) return;
        if (window != null) window.dismiss();
        UUID group = GroupHostSession.parseId(conversationId);
        if (group == null) {
            android.widget.Toast.makeText(host, R.string.group_host_denied,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        window = new Window(host, group);
        window.show();
    }

    private static boolean resumed(GroupsActivity activity) {
        return !activity.isFinishing() && !activity.isDestroyed()
                && activity.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED;
    }

    @Override public void close() {
        closed = true;
        forget();
        if (window != null) window.dismiss();
    }

    private final class Window implements LifecycleEventObserver, GroupHostSession.Screen {
        final GroupsActivity activity;
        final AlertDialog dialog;
        final TextView content;
        final UUID group;
        final LinearLayout controls;
        final EditText input;
        final Button send, restore;
        final GroupComposer composer = new GroupComposer();
        boolean suspending;
        String suspendedDraft;
        final GroupHostSession session;
        GroupsAccountScope.Registration closure;
        GroupsAccountScope.Registration access;
        boolean opened;

        Window(GroupsActivity activity, UUID group) {
            this.activity = activity;
            content = new TextView(activity);
            content.setSaveEnabled(false);
            content.setSaveFromParentEnabled(false);
            int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
            content.setPadding(padding, padding, padding, padding);
            var scroll = new android.widget.ScrollView(activity);
            scroll.setSaveFromParentEnabled(false);
            scroll.addView(content);
            this.group = group;
            var body = new LinearLayout(activity);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setSaveFromParentEnabled(false);
            body.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
            controls = new LinearLayout(activity);
            controls.setOrientation(LinearLayout.VERTICAL);
            controls.setPadding(padding, 0, padding, 0);
            controls.setVisibility(View.GONE);
            input = new EditText(activity);
            input.setSaveEnabled(false);
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            input.setMaxLines(4);
            input.setHint(R.string.group_host_input);
            restore = new Button(activity);
            restore.setText(R.string.group_host_restore);
            restore.setOnClickListener(v -> {
                if (!current() || !composer.visible() || composer.busy()
                        || !group.equals(draftGroup) || input.length() != 0) return;
                input.setText(quarantine);
                forget();
                restore.setVisibility(View.GONE);
            });
            send = new Button(activity);
            send.setText(R.string.group_host_send);
            send.setOnClickListener(v -> submit());
            controls.addView(restore);
            controls.addView(input);
            controls.addView(send);
            body.addView(controls);
            dialog = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.group_host_title)
                    .setView(body)
                    .setPositiveButton(android.R.string.ok, (d, which) -> dismiss())
                    .create();
            session = new GroupHostSession(scope, group, this::current, this, adapters);
        }

        void submit() {
            if (!current() || !composer.visible() || composer.busy()) return;
            if (!sendScope.getAsBoolean()) {
                dismiss();
                return;
            }
            String text = input.getText().toString();
            if (text.indexOf(0) >= 0 || text.codePoints().allMatch(Character::isWhitespace)) {
                input.setError(activity.getString(R.string.group_host_invalid));
                return;
            }
            boolean dispatched = composer.submit(text, session::send);
            if (!current()) return;
            if (dispatched) {
                input.getText().clear();
                forget();
            } else if (composer.visible()) {
                input.setError(activity.getString(R.string.group_host_failed));
            }
            renderControls();
        }

        void renderControls() {
            controls.setVisibility(composer.visible() ? View.VISIBLE : View.GONE);
            input.setEnabled(!composer.busy());
            send.setEnabled(!composer.busy());
            restore.setVisibility(group.equals(draftGroup) ? View.VISIBLE : View.GONE);
        }

        boolean current() {
            return window == this && dialog.isShowing() && resumed(activity) && installed();
        }

        void show() {
            try {
                closure = scope.onClosed(this::dismiss);
                access = scope.onAccessChanged(() -> {
                    if (!installed()) dismiss();
                });
                dialog.setOnDismissListener(d -> dismiss());
                dialog.setOnCancelListener(d -> dismiss());
                dialog.show();
                // Registering a resumed owner emits ON_RESUME synchronously.
                activity.getLifecycle().addObserver(this);
            } catch (java.util.concurrent.RejectedExecutionException | android.view.WindowManager.BadTokenException e) {
                dismiss();
            }
        }

        @Override public void onStateChanged(LifecycleOwner owner, Lifecycle.Event event) {
            if (window != this) return;
            switch (event) {
                case ON_RESUME:
                    if (!current()) { dismiss(); return; }
                    if (suspendedDraft != null) {
                        draftGroup = group;
                        quarantine = suspendedDraft;
                        suspendedDraft = null;
                    }
                    session.request(opened ? GroupHostSession.Event.FOREGROUND : GroupHostSession.Event.OPEN);
                    opened = true;
                    break;
                case ON_PAUSE:
                    suspendedDraft = composer.visible() && !composer.busy() && input.length() > 0
                            ? input.getText().toString() : null;
                    suspending = true;
                    try { session.suspend(); } finally { suspending = false; }
                    break;
                case ON_DESTROY:
                    dismiss();
                    break;
                default: break;
            }
        }

        void dismiss() {
            if (window != this) return;
            boolean rotating = activity.isChangingConfigurations() && installed();
            if (rotating && suspendedDraft != null) {
                draftGroup = group;
                quarantine = suspendedDraft;
            } else if (!rotating) forget();
            suspendedDraft = null;
            window = null;
            session.close();
            activity.getLifecycle().removeObserver(this);
            if (access != null) access.close();
            if (closure != null) closure.close();
            dialog.setOnDismissListener(null);
            dialog.setOnCancelListener(null);
            dialog.dismiss();
        }

        @Override public void checking() { content.setText(R.string.group_host_checking); }
        @Override public void denied() {
            if (group.equals(draftGroup)) forget();
            clear();
        }

        @Override public void clear() {
            boolean interrupted = composer.busy();
            if (composer.visible() && !suspending && window == this) forget();
            composer.clear();
            input.setError(null);
            input.getText().clear();
            renderControls();
            content.setText(interrupted ? R.string.group_host_unconfirmed : R.string.group_host_denied);
        }

        @Override public void replace(List<GroupChatWire.Message> rows, boolean historyAvailable,
                                      boolean messagingAllowed, int pendingCount) {
            if (!current()) { clear(); return; }
            StringBuilder text = new StringBuilder();
            if (!historyAvailable) text.append(activity.getString(R.string.group_host_no_history));
            else if (rows.isEmpty()) text.append(activity.getString(R.string.group_host_empty));
            else for (var row : rows) text.append(row.body).append('\n');
            if (pendingCount > 0) text.append('\n').append(
                    activity.getString(R.string.group_host_pending, pendingCount));
            composer.update(historyAvailable, messagingAllowed, pendingCount);
            if (!composer.visible()) {
                forget();
                input.getText().clear();
                text.append('\n').append(activity.getString(R.string.group_host_read_only));
            }
            renderControls();
            content.setText(text.toString());
        }
    }
}
