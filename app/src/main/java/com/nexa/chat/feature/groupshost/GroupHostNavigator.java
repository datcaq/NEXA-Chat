package com.nexa.chat.feature.groupshost;

import android.app.Activity;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import android.widget.TextView;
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
    private Window window;
    private boolean closed;

    public GroupHostNavigator(GroupsAccountScope scope) {
        this.scope = scope;
        adapters = id -> GroupHostAdapter.create(scope, id);
    }

    public GroupHostNavigator(GroupsAccountScope scope, ForegroundAuthSession auth,
                              OkHttpClient template, HttpUrl origin, BooleanSupplier exclusive) {
        this.scope = scope;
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
        if (window != null) window.dismiss();
    }

    private final class Window implements LifecycleEventObserver, GroupHostSession.Screen {
        final GroupsActivity activity;
        final AlertDialog dialog;
        final TextView content;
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
            dialog = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.group_host_title)
                    .setView(scroll)
                    .setPositiveButton(android.R.string.ok, (d, which) -> dismiss())
                    .create();
            session = new GroupHostSession(scope, group, this::current, this, adapters);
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
                    session.request(opened ? GroupHostSession.Event.FOREGROUND : GroupHostSession.Event.OPEN);
                    opened = true;
                    break;
                case ON_PAUSE:
                    session.suspend();
                    break;
                case ON_DESTROY:
                    dismiss();
                    break;
                default: break;
            }
        }

        void dismiss() {
            if (window != this) return;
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
        @Override public void denied() { content.setText(R.string.group_host_denied); }
        @Override public void clear() { content.setText(R.string.group_host_denied); }

        @Override public void replace(List<GroupChatWire.Message> rows, boolean historyAvailable,
                                      boolean messagingAllowed, int pendingCount) {
            if (!current()) { clear(); return; }
            StringBuilder text = new StringBuilder();
            if (!historyAvailable) text.append(activity.getString(R.string.group_host_no_history));
            else if (rows.isEmpty()) text.append(activity.getString(R.string.group_host_empty));
            else for (var row : rows) text.append(row.body).append('\n');
            if (pendingCount > 0) text.append('\n').append(
                    activity.getString(R.string.group_host_pending, pendingCount));
            text.append('\n').append(activity.getString(messagingAllowed
                    ? R.string.group_host_no_transport : R.string.group_host_read_only));
            content.setText(text.toString());
        }
    }
}
