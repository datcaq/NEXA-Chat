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
import com.nexa.chat.ui.ConversationScreen;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;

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

/** Account-scoped entry point. The screen belongs to the foreground host. */
public final class GroupHostNavigator implements GroupsIntegration.ChatNavigator, AutoCloseable {
    private final GroupsAccountScope scope;
    private final Function<UUID, GroupHostAdapter> adapters;
    private final BooleanSupplier sendScope;
    private java.util.function.Predicate<ChatAdmission> verified = ignored -> false;
    private java.util.function.Supplier<String> selfName = () -> null;
    private ForegroundAuthSession callAuth;
    private OkHttpClient callTemplate;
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
        callAuth = auth;
        callTemplate = template;
        verified = admission -> admission.type == com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type.GROUP
                && scope.userId().equals(admission.session.account()) && scope.epoch().equals(admission.session.epoch())
                && auth.serverSessionId(scope.userId(), scope.epoch()).filter(admission.session.sessionId()::equals).isPresent();
        selfName = () -> auth.selfProfile(scope.userId(),scope.epoch()).map(profile -> profile.displayName).orElse(null);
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
        openInbox(host, conversationId, expectedPeriod, onDismiss, reader, null);
    }

    public void openInbox(AppCompatActivity host, String conversationId, UUID expectedPeriod,
                          Runnable onDismiss, ReadCursorClient reader, String title) {
        var tools = reader == null ? null : reader.tools();
        openScoped(host,conversationId,expectedPeriod,onDismiss,reader,
                tools != null ? tools.actions() : reader == null ? null : reader.servingActions(),null,title);
    }

    /** No advanced ports are installed by the legacy or V3.2 capability set. */
    void openAdvanced(AppCompatActivity host, String conversationId, UUID expectedPeriod, Runnable onDismiss,
            ReadCursorClient reader, MessageActions actions, GroupMediaTransfer transfer) {
        openScoped(host,conversationId,expectedPeriod,onDismiss,reader,actions,transfer,null);
    }

    private void openScoped(AppCompatActivity host, String conversationId, UUID expectedPeriod,
            Runnable onDismiss, ReadCursorClient reader, MessageActions actions,
            GroupMediaTransfer transfer, String title) {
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
        window = new Window(host, group, expectedPeriod, onDismiss, reader, actions, transfer, title);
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
        final ConversationScreen screen;
        final android.widget.ScrollView scroll;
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
        ChatMembers members;
        UUID rosterPeriod;
        final String callTitle;

        final Runnable onDismiss;
        final MessageDecorations extras;
        final GroupAttachmentPanel attachments;
        final UUID expectedPeriod;
        final ReadCursorClient reader;

        @Override public boolean acceptsPeriod(UUID actual) {
            return expectedPeriod == null || expectedPeriod.equals(actual);
        }

        Window(AppCompatActivity activity, UUID group, UUID expectedPeriod, Runnable onDismiss,
                ReadCursorClient reader, MessageActions actions, GroupMediaTransfer transfer, String title) {
            this.reader = reader;
            callTitle = title;
            this.expectedPeriod = expectedPeriod;
            this.onDismiss = onDismiss;
            this.activity = activity;
            content = new com.nexa.chat.ui.MessageColumn(activity);
            content.setSaveEnabled(false);
            content.setSaveFromParentEnabled(false);
            int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
            content.setPadding(padding / 2, padding / 2, padding / 2, padding / 2);
            scroll = new android.widget.ScrollView(activity);
            scroll.setSaveFromParentEnabled(false);
            scroll.addView(content);
            this.group = group;
            var body = new LinearLayout(activity);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setSaveFromParentEnabled(false);
            body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            feedback = new TextView(activity);
            feedback.setSaveEnabled(false);
            feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            feedback.setPadding(padding, 0, padding, 0);
            body.addView(feedback);
            controls = new LinearLayout(activity);
            controls.setOrientation(LinearLayout.VERTICAL);
            controls.setPadding(padding / 6, padding / 3, padding / 4, padding / 3);
            controls.setVisibility(View.GONE);
            input = new EditText(activity);
            input.setSaveEnabled(false);
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            input.setMaxLines(4);
            input.setBackgroundResource(R.drawable.nx_entry);
            input.setTextSize(16);
            input.setPadding(padding / 2, padding / 2, padding / 2, padding / 2);
            input.setImeOptions(input.getImeOptions()
                    | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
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
            var plus = ConversationScreen.icon(activity, R.drawable.nx_plus, R.string.messaging_media_add);
            composeRow.addView(plus);
            var shortcuts = new com.nexa.chat.ui.ComposerActions(activity, composeRow, input, plus);
            if (reader != null && reader.tools() == null) reader.mountPremium(controls, shortcuts, this::mediaAllowed);
            composeRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
            ConversationScreen.sendIcon(activity, send, R.string.group_host_send);
            composeRow.addView(send);
            controls.addView(composeRow);
            shortcuts.attach(controls);
            body.addView(controls);
            screen = new ConversationScreen(activity, true, title, scroll, body, null);
            screen.translationTools(content, input, this::mediaAllowed);
            screen.addEmoji(composeRow, input);
            if (reader != null && reader.tools() != null) reader.tools().groupScreen(screen, composeRow);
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
            return window == this && screen.isShowing() && resumed(activity) && installed();
        }

        void show() {
            try {
                closure = scope.onClosed(this::dismiss);
                access = scope.onAccessChanged(() -> {
                    if (!installed()) dismiss();
                });
                screen.setExit(this::dismiss);
                screen.show();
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
                    try {
                        if (reader != null) reader.pauseWindow(session::suspend);
                        else session.suspend();
                    } finally { suspending = false; }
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
            screen.setExit(null);
            screen.dismiss();
            if (installed()) onDismiss.run();
        }

        @Override public void checking() { content.setText(R.string.group_host_checking); }
        private void retireTools() {
            if (reader != null && reader.tools() != null) reader.tools().close();
        }

        @Override public void denied() {
            retireTools();
            if (extras != null) extras.close();
            if (attachments != null) attachments.close();
            screen.clearTitle();
            forget();
            exitUnavailable();
            clear();
        }

        private void exitUnavailable() {
            if (!current() || GroupsIntegration.get().groups.lifecycleSession() == null) return;
            // End transient views synchronously. Defer window removal until the transport
            // has finished draining the previous generation's callbacks.
            screen.resetPages();
            screen.post(() -> {
                if (!current() || session.period().isPresent()) return;
                forget();
                dismiss();
                if (!installed()) return;
                if (activity instanceof GroupsActivity)
                    ((GroupsActivity) activity).retireGroup(group.toString());
                android.widget.Toast.makeText(activity, R.string.group_host_denied,
                        android.widget.Toast.LENGTH_LONG).show();
            });
        }

        @Override public void clear() {
            if (rosterPeriod != null && !suspending && window == this) exitUnavailable();
            if (attachments != null) attachments.reset();
            if (opened) {
                retireTools();
                if (extras != null && !suspending) extras.close();
            }
            if (members != null) members.close();
            members = null;
            rosterPeriod = null;
            if (opened || suspending) screen.clearTitle();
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
            boolean follow = !scroll.canScrollVertically(1);
            UUID period = session.period().orElse(null);
            if (period == null || !historyAvailable) {
                retireTools();
                screen.resetPages();
                if (members != null) members.close();
                members = null;
                rosterPeriod = null;
            }
            if (period != null && historyAvailable && !period.equals(rosterPeriod)) {
                if (members != null) members.close();
                screen.resetPages();
                rosterPeriod = period;
                var calls = new com.nexa.chat.feature.calling.CallController(
                        () -> window == this && period.equals(session.period().orElse(null)),
                        ignored -> false, null, null);
                var port = reader != null && period.equals(expectedPeriod) && reader.admission() != null
                        && verified.test(reader.admission()) && group.equals(reader.admission().conversation)
                        && period.equals(reader.admission().lineage)
                        ? com.nexa.chat.feature.calling.GroupCallPanel.create(activity, reader, callAuth, callTemplate,
                            () -> window == this && installed() && period.equals(session.period().orElse(null)), callTitle)
                        : null;
                screen.bindCalls(port != null ? port : calls.bind(activity, null));
                members = new ChatMembers(screen,group.toString(),selfName.get(),
                        () -> current() && period.equals(session.period().orElse(null)), () -> {
                            if (!current() || !period.equals(session.period().orElse(null))) return;
                            dismiss();
                            if (!installed()) return;
                            if (!(activity instanceof GroupsActivity))
                                activity.startActivity(new android.content.Intent(activity, GroupsActivity.class)
                                        .putExtra("manageGroup", group.toString())
                                        .putExtra("manageEpoch", scope.epoch().toString()));
                        });
                members.start();
            }
            if (members != null) members.newRows();
            screen.beginRows();
            content.reset();
            StringBuilder text = new StringBuilder();
            if (!historyAvailable) text.append(activity.getString(R.string.group_host_no_history));
            else if (rows.isEmpty()) text.append(activity.getString(R.string.group_host_empty));
            else for (int i=0; i<rows.size(); i++) {
                var row = rows.get(i);
                var typed = reader!=null && period!=null && period.equals(expectedPeriod)
                        ? reader.mediaRows(activity,screen) : null;
                boolean placeholder = (reader==null || reader.tools()==null)
                        && com.nexa.chat.feature.messaging.inbox.TypedRows.fallback(row.body);
                if (!placeholder) screen.record(row.body);
                boolean start = i == 0 || !com.nexa.chat.ui.MessageRun.adjacent(rows.get(i-1).senderUserId,
                        rows.get(i-1).createdAt,row.senderUserId,row.createdAt);
                boolean end = i+1 == rows.size() || !com.nexa.chat.ui.MessageRun.adjacent(row.senderUserId,
                        row.createdAt,rows.get(i+1).senderUserId,rows.get(i+1).createdAt);
                var bubble = content.message(placeholder ? activity.getString(typed==null
                        ? R.string.media_unavailable : R.string.chat_loading) : row.body,
                        scope.userId().equals(row.senderUserId), row.createdAt, placeholder ? null : row.body,
                        () -> current() && period != null && period.equals(session.period().orElse(null)));
                if (extras != null && period != null && period.equals(expectedPeriod))
                    extras.bind(bubble, row.messageId, row.replyToMessageId,
                            scope.userId().equals(row.senderUserId) ? row.clientMessageId : null);
                if (reader != null && reader.tools() != null && period != null && period.equals(expectedPeriod))
                    reader.tools().row(row.messageId, scope.userId().equals(row.senderUserId));
                boolean own = scope.userId().equals(row.senderUserId);
                var directory = members;
                String sender = row.senderUserId.toString();
                var label = content.decorate(bubble,own,start,end,
                        own || directory == null ? null : () -> directory.profile(sender));
                if (label != null) directory.label(label,sender);
                if (reader != null && reader.active()) {
                    Runnable observed = () -> {
                        if (current() && period != null && period.equals(session.period().orElse(null)))
                            { reader.visible(row.messageId); reader.reactionsFor(row.messageId); }
                    };
                    if (reader.tools() != null && period != null && period.equals(expectedPeriod))
                        reader.tools().groupBubble(row.messageId, bubble, observed);
                    else if (typed != null) typed.bind(content,bubble,row.messageId,Long.parseLong(row.serverSequence),
                            row.senderUserId,row.body,own,observed,null);
                    else if(!placeholder) content.observeBubble(bubble, observed);
                }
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
            if (reader != null) reader.resumeComposer();
            content.note(text.toString());
            if (follow) screen.bottom();
        }
    }
}
