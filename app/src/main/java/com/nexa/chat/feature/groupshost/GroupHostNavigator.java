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
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.advanced.MessageActions;
import com.nexa.chat.feature.messaging.media.GroupAttachmentPanel;
import com.nexa.chat.feature.messaging.media.GroupMediaTransfer;
import com.nexa.chat.ui.MessageDecorations;
import com.nexa.chat.feature.messaging.inbox.ReadCursorClient;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.GroupsIntegration;
import com.nexa.chat.feature.groups.ui.GroupsActivity;
import androidx.appcompat.app.AppCompatActivity;
import com.nexa.chat.feature.messaging.realtime.GroupChatWire;

import java.util.List;
import java.util.UUID;

/** Account-scoped entry point. The dialog belongs to the foreground host. */
public final class GroupHostNavigator implements GroupsIntegration.ChatNavigator, AutoCloseable {
    private final GroupsAccountScope scope;
    private final Function<UUID, GroupHostAdapter> adapters;
    private final BooleanSupplier sendScope;
    private java.util.function.Predicate<ChatAdmission> verified = ignored -> false;
    private Window window;
    private boolean closed;
    // Only unsent text can cross GroupsActivity recreation within this navigator.
    private Draft quarantine;

    static final class Draft {
        final UUID user, epoch, group, period;
        final String text;

        Draft(GroupsAccountScope scope, UUID group, UUID period, String text) {
            this.user = scope.userId();
            this.epoch = scope.epoch();
            this.group = group;
            this.period = period;
            this.text = text;
        }

        boolean matches(GroupsAccountScope scope, UUID target, UUID verifiedPeriod) {
            return scope.hasAccess() && user.equals(scope.userId()) && epoch.equals(scope.epoch())
                    && group.equals(target) && period != null && period.equals(verifiedPeriod);
        }
    }

    private void forget() { quarantine = null; }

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
        verified = admission -> admission.type == com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type.GROUP
                && scope.userId().equals(admission.session.account()) && scope.epoch().equals(admission.session.epoch())
                && auth.serverSessionId(scope.userId(), scope.epoch()).filter(admission.session.sessionId()::equals).isPresent();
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
        if (activity instanceof GroupsActivity) openInbox((GroupsActivity) activity, conversationId, null, () -> {}, null);
    }

    public void openInbox(AppCompatActivity host, String conversationId, UUID expectedPeriod, Runnable onDismiss, ReadCursorClient reader) {
        var tools = reader == null ? null : reader.tools();
        openAdvanced(host, conversationId, expectedPeriod, onDismiss, reader,
                tools == null ? null : tools.actions(), null);
    }

    /** No advanced ports are installed by the legacy or V3.2 capability set. */
    void openAdvanced(AppCompatActivity host, String conversationId, UUID expectedPeriod, Runnable onDismiss,
            ReadCursorClient reader, MessageActions actions, GroupMediaTransfer transfer) {
        if (!installed() || !resumed(host)) return;
        if (window != null) window.dismiss();
        UUID group = GroupHostSession.parseId(conversationId);
        if (group == null) {
            android.widget.Toast.makeText(host, R.string.group_host_denied,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (actions != null && (!verified.test(actions.admission()) || !actions.belongsTo(group, expectedPeriod))) return;
        if (transfer != null && (!verified.test(transfer.admission())
                || !group.equals(transfer.admission().conversation)
                || !transfer.admission().lineage.equals(expectedPeriod)
                || actions != null && actions.admission() != transfer.admission())) return;
        window = new Window(host, group, expectedPeriod, onDismiss, reader, actions, transfer);
        window.show();
    }

    private static boolean resumed(AppCompatActivity activity) {
        return !activity.isFinishing() && !activity.isDestroyed()
                && activity.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED;
    }

    @Override public void close() {
        closed = true;
        forget();
        if (window != null) window.dismiss();
    }

    private final class Window implements LifecycleEventObserver, GroupHostSession.Screen {
        final AppCompatActivity activity;
        final AlertDialog dialog;
        final com.nexa.chat.ui.MessageColumn content;
        final UUID group;
        final LinearLayout controls;
        final EditText input;
        final Button send, restore;
        final GroupComposer composer = new GroupComposer();
        boolean suspending;
        Draft suspendedDraft;
        final TextView feedback;
        final GroupHostSession session;
        GroupsAccountScope.Registration closure;
        GroupsAccountScope.Registration access;
        boolean opened;

        final Runnable onDismiss;
        final MessageDecorations extras;
        final GroupAttachmentPanel attachments;
        final UUID expectedPeriod;
        final ReadCursorClient reader;

        @Override public boolean acceptsPeriod(UUID actual) {
            return expectedPeriod == null || expectedPeriod.equals(actual);
        }

        Window(AppCompatActivity activity, UUID group, UUID expectedPeriod, Runnable onDismiss,
                ReadCursorClient reader, MessageActions actions, GroupMediaTransfer transfer) {
            this.reader = reader;
            this.expectedPeriod = expectedPeriod;
            this.onDismiss = onDismiss;
            this.activity = activity;
            content = new com.nexa.chat.ui.MessageColumn(activity);
            content.setSaveEnabled(false);
            content.setSaveFromParentEnabled(false);
            int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
            content.setPadding(padding / 2, padding / 2, padding / 2, padding / 2);
            var scroll = new android.widget.ScrollView(activity);
            scroll.setSaveFromParentEnabled(false);
            scroll.addView(content);
            this.group = group;
            var body = new LinearLayout(activity);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setSaveFromParentEnabled(false);
            body.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
            feedback = new TextView(activity);
            feedback.setSaveEnabled(false);
            feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            feedback.setPadding(padding, 0, padding, 0);
            body.addView(feedback);
            controls = new LinearLayout(activity);
            controls.setOrientation(LinearLayout.VERTICAL);
            controls.setPadding(padding, 0, padding, 0);
            controls.setVisibility(View.GONE);
            input = new EditText(activity);
            input.setSaveEnabled(false);
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            input.setMaxLines(4);
            input.setBackgroundResource(R.drawable.nx_entry);
            input.setTextSize(16);
            input.setPadding(padding / 2, padding / 2, padding / 2, padding / 2);
            input.setMinHeight(2 * padding);
            feedback.setTextAppearance(R.style.NexaCaption);
            input.setHint(R.string.group_host_input);
            restore = new Button(activity);
            restore.setText(R.string.group_host_restore);
            restore.setOnClickListener(v -> {
                if (!current() || !composer.visible() || composer.busy()
                        || !canRestore() || input.length() != 0) return;
                input.setText(quarantine.text);
                forget();
                restore.setVisibility(View.GONE);
            });
            send = new Button(activity);
            com.nexa.chat.ui.ChatStyle.action(send, R.drawable.nx_send, true);
            send.setText(R.string.group_host_send);
            send.setOnClickListener(v -> submit());
            extras = actions == null ? null : new MessageDecorations(content, actions, null);
            if (extras != null) controls.addView(extras.draft());
            attachments = transfer == null ? null : new GroupAttachmentPanel(activity, transfer,
                    () -> window == this && installed() && verified.test(transfer.admission()),
                    this::mediaAllowed);
            if (attachments != null) controls.addView(attachments);
            if (reader != null && reader.tools() != null)
                reader.tools().mount(controls, input, extras, this::mediaAllowed);
            controls.addView(restore);
            var composeRow = new LinearLayout(activity);
            composeRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
            var metrics = activity.getResources().getConfiguration();
            boolean stacked = metrics.screenWidthDp < 360 || metrics.fontScale > 1.2f;
            composeRow.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            composeRow.addView(input, stacked ? new LinearLayout.LayoutParams(-1, -2)
                    : new LinearLayout.LayoutParams(0, -2, 1));
            var sendLayout = new LinearLayout.LayoutParams(stacked ? -1 : -2, -2);
            if (!stacked) sendLayout.setMarginStart(padding / 3);
            composeRow.addView(send, sendLayout);
            controls.addView(composeRow);
            body.addView(controls);
            dialog = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.group_host_title)
                    .setView(body)
                    .setPositiveButton(android.R.string.ok, (d, which) -> dismiss())
                    .create();
            session = new GroupHostSession(scope, group, this::current, this, id -> {
                var adapter = adapters.apply(id);
                if (adapter != null && reader != null) adapter.bindReader(reader);
                return adapter;
            });
        }

        boolean mediaAllowed() {
            return current() && composer.visible() && !composer.busy() && sendScope.getAsBoolean()
                    && expectedPeriod != null && session.period().filter(expectedPeriod::equals).isPresent();
        }

        boolean canRestore() {
            return quarantine != null && quarantine.matches(scope, group, session.period().orElse(null));
        }

        void status(GroupHostAdapter.SendStatus state) {
            switch (state) {
                case DISPATCHED_UNCONFIRMED: feedback.setText(R.string.group_send_waiting); break;
                case PERSISTED_ACK: feedback.setText(R.string.group_send_saved); break;
                case SERVER_REJECTED: feedback.setText(R.string.group_send_rejected); break;
                case OUTCOME_UNKNOWN: feedback.setText(R.string.group_send_unknown); break;
                case RETIRED_OR_CANCELLED: feedback.setText(R.string.group_send_retired); break;
                case LOCAL_REJECTED: feedback.setText(R.string.group_host_failed); break;
            }
            renderControls();
        }

        void submit() {
            if (!current() || !composer.visible() || composer.busy() || session.sending()) return;
            if (!sendScope.getAsBoolean()) {
                dismiss();
                return;
            }
            String text = input.getText().toString();
            if (text.indexOf(0) >= 0 || text.codePoints().allMatch(Character::isWhitespace)) {
                input.setError(activity.getString(R.string.group_host_invalid));
                return;
            }
            feedback.setText(null);
            if (extras != null && extras.interceptReply(text, () -> input.getText().clear())) return;
            boolean dispatched = composer.submit(text, value -> session.send(value, this::status));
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
            if (attachments != null) attachments.setVisibility(mediaAllowed() ? View.VISIBLE : View.GONE);
            controls.setVisibility(composer.visible() ? View.VISIBLE : View.GONE);
            boolean idle = !composer.busy() && !session.sending();
            input.setEnabled(idle);
            send.setEnabled(idle);
            restore.setVisibility(composer.visible() && idle && canRestore() ? View.VISIBLE : View.GONE);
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
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                }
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
                        quarantine = suspendedDraft;
                        suspendedDraft = null;
                    }
                    session.request(opened ? GroupHostSession.Event.FOREGROUND : GroupHostSession.Event.OPEN);
                    opened = true;
                    break;
                case ON_PAUSE:
                    if (reader != null && reader.tools() != null) {
                        dismiss();
                        return;
                    }
                    UUID period = session.period().orElse(null);
                    suspendedDraft = composer.visible() && !composer.busy() && !session.sending()
                            && period != null && input.length() > 0
                            ? new Draft(scope, group, period, input.getText().toString()) : null;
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
                quarantine = suspendedDraft;
            } else if (!rotating) forget();
            suspendedDraft = null;
            if (extras != null) extras.close();
            if (attachments != null) attachments.close();
            window = null;
            if (reader != null) reader.close();
            session.close();
            activity.getLifecycle().removeObserver(this);
            if (access != null) access.close();
            if (closure != null) closure.close();
            dialog.setOnDismissListener(null);
            dialog.setOnCancelListener(null);
            dialog.dismiss();
            if (installed()) onDismiss.run();
        }

        @Override public void checking() { content.setText(R.string.group_host_checking); }
        @Override public void denied() {
            if (extras != null) extras.close();
            if (attachments != null) attachments.close();
            forget();
            clear();
        }

        @Override public void clear() {
            if (attachments != null) attachments.reset();
            if (extras != null && opened) extras.close();
            boolean interrupted = composer.busy();
            if (composer.visible() && !suspending && window == this) forget();
            composer.clear();
            feedback.setText(null);
            input.setError(null);
            input.getText().clear();
            renderControls();
            content.setText(interrupted ? R.string.group_host_unconfirmed : R.string.group_host_denied);
        }

        @Override public void replace(List<GroupChatWire.Message> rows, boolean historyAvailable,
                                      boolean messagingAllowed, int pendingCount) {
            if (!current()) { clear(); return; }
            content.reset();
            StringBuilder text = new StringBuilder();
            if (!historyAvailable) text.append(activity.getString(R.string.group_host_no_history));
            else if (rows.isEmpty()) text.append(activity.getString(R.string.group_host_empty));
            else for (var row : rows) {
                UUID period = session.period().orElse(null);
                var bubble = content.message(row.body, scope.userId().equals(row.senderUserId), row.createdAt, row.body,
                        () -> current() && period != null && period.equals(session.period().orElse(null)));
                if (extras != null && period != null && period.equals(expectedPeriod))
                    extras.bind(bubble, row.messageId, row.replyToMessageId,
                            scope.userId().equals(row.senderUserId) ? row.clientMessageId : null);
                if (reader != null && reader.tools() != null && period != null && period.equals(expectedPeriod))
                    reader.tools().row(row.messageId, scope.userId().equals(row.senderUserId));
                if (reader != null && reader.active()) content.observeBubble(bubble, () -> {
                    if (current() && period != null && period.equals(session.period().orElse(null)))
                        reader.visible(row.messageId);
                });
            }
            if (extras != null) extras.publish();
            if (pendingCount > 0) text.append('\n').append(
                    activity.getString(R.string.group_host_pending, pendingCount));
            if (!canRestore()) forget();
            composer.update(historyAvailable, messagingAllowed && session.period().isPresent(), pendingCount);
            if (!composer.visible()) {
                forget();
                input.getText().clear();
                if (!messagingAllowed) text.append('\n').append(activity.getString(R.string.group_host_read_only));
            }
            renderControls();
            content.note(text.toString());
        }
    }
}
