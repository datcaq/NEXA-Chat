package com.nexa.chat.feature.messaging.realtime;

import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.Observer;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.media.LocalAttachmentPanel;

/** Screen bound to one foreground chat model. */
public final class DirectChatDialog {
    private DirectChatDialog() {}

    public static void show(AppCompatActivity host, DirectChatViewModel model, Runnable onDismiss) {
        var tools = model.tools();
        show(host, model, onDismiss, tools == null ? null : tools.actions(), null);
    }

    /** Ports are supplied only after contract negotiation. Legacy callers never advertise support. */
    static void show(AppCompatActivity host, DirectChatViewModel model, Runnable onDismiss,
            com.nexa.chat.feature.messaging.advanced.MessageActions actions,
            com.nexa.chat.feature.messaging.inbox.DirectReceiptClient receipts) {
        if (host.isDestroyed() || !model.current()) return;
        if (actions != null && !model.authorizes(actions)) return;
        var content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * host.getResources().getDisplayMetrics().density);
        content.setPadding(pad, pad, pad, pad);
        var status = new TextView(host);
        var timeline = new com.nexa.chat.ui.MessageColumn(host);
        timeline.setPadding(pad / 2, pad / 2, pad / 2, pad / 2);
        status.setTextAppearance(R.style.NexaCaption);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0, 0, 0, pad / 2);
        var scroll = new ScrollView(host);
        scroll.addView(timeline);
        var input = new EditText(host);
        input.setHint(R.string.messaging_realtime_write);
        var send = new Button(host);
        com.nexa.chat.ui.ChatStyle.action(send, R.drawable.nx_send, true);
        send.setText(R.string.messaging_realtime_send);
        var retry = new Button(host);
        com.nexa.chat.ui.ChatStyle.action(retry, 0, false);
        retry.setText(R.string.messaging_realtime_retry);
        content.addView(status);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, Math.min(pad * 14, host.getResources().getDisplayMetrics().heightPixels / 3), 1));
        input.setMaxLines(4);
        input.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setMinHeight(3 * pad);
        input.setSaveEnabled(false);
        input.setBackgroundResource(R.drawable.nx_entry);
        input.setTextSize(16);
        input.setPadding(pad, pad / 2, pad, pad / 2);
        LinearLayout composer = new LinearLayout(host);
        composer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        composer.setPadding(0, pad / 2, 0, 0);
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        var action = new LinearLayout.LayoutParams(-2, -2);
        action.setMarginStart(pad / 2);
        composer.addView(send, action);
        var extras = actions == null ? null : new com.nexa.chat.ui.MessageDecorations(timeline, actions, receipts);
        if (extras != null) content.addView(extras.draft());
        var tools = model.tools();
        if (tools != null) tools.mount(content, input, extras, () -> model.reader() != null && model.reader().active());
        content.addView(composer);
        content.addView(retry);
        var attachments = MessagingFeatures.MEDIA ? null : new LocalAttachmentPanel(host, model::current);
        var media = MessagingFeatures.MEDIA ? new DirectMediaPanel(host, model) : null;
        content.addView(media == null ? attachments : media);
        var dialog = new MaterialAlertDialogBuilder(host)
                .setTitle(R.string.messaging_realtime_title)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        Observer<DirectChatViewModel.Snapshot> observer = snapshot -> {
            if (media != null) media.update(snapshot);
            if (snapshot.state == DirectRealtimeClient.State.CLOSED) {
                timeline.reset();
                input.setText("");
                dialog.dismiss();
                return;
            }
            boolean atEnd = !scroll.canScrollVertically(1);
            timeline.reset();
            if (extras != null && (snapshot.state == DirectRealtimeClient.State.RECOVERY_REQUIRED
                    || !model.authorizes(actions))) extras.close();
            for (var row : snapshot.messages) {
                if (row.text != null && !row.text.isEmpty()) {
                    var bubble = timeline.message(host.getString(row.own ? R.string.messaging_realtime_you
                            : R.string.messaging_realtime_friend, row.text), row.own, row.displayedAt, row.text,
                            () -> model.current() && dialog.isShowing()
                                    && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED));
                    if (extras != null && snapshot.state == DirectRealtimeClient.State.READY)
                        extras.bind(bubble, row.id, row.replyToMessageId, row.clientMessageId);
                    if (tools != null && snapshot.state == DirectRealtimeClient.State.READY)
                        tools.row(row.id, row.own);
                    var reader = model.reader();
                    if (reader != null && reader.active()) timeline.observeBubble(bubble, () -> {
                        if (model.reader() == reader && dialog.isShowing()
                                && host.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED)
                            reader.visible(row.id);
                    });
                }
            }
            if (extras != null && snapshot.state == DirectRealtimeClient.State.READY) extras.publish();
            if (snapshot.pending != null) timeline.note(snapshot.pending);
            if (atEnd) scroll.post(() -> {
                if (dialog.isShowing()) scroll.fullScroll(android.view.View.FOCUS_DOWN);
            });
            boolean ready = snapshot.state == DirectRealtimeClient.State.READY;
            int label = R.string.messaging_realtime_connecting;
            if (snapshot.state == DirectRealtimeClient.State.RECOVERY_REQUIRED) {
                label = R.string.messaging_realtime_unavailable;
            } else if (ready) {
                label = R.string.messaging_realtime_ready;
                if (snapshot.settlement == DirectRealtimeClient.Settlement.PENDING) {
                    label = R.string.messaging_realtime_pending;
                } else if (snapshot.settlement == DirectRealtimeClient.Settlement.AMBIGUOUS) {
                    label = R.string.messaging_realtime_ambiguous;
                } else if (snapshot.settlement == DirectRealtimeClient.Settlement.SENT) {
                    label = R.string.messaging_realtime_sent;
                }
            }
            status.setText(label);
            send.setEnabled(ready && snapshot.pending == null);
            retry.setEnabled(snapshot.state == DirectRealtimeClient.State.RECOVERY_REQUIRED
                    || ready && snapshot.settlement == DirectRealtimeClient.Settlement.AMBIGUOUS);
            retry.setVisibility(retry.isEnabled() ? android.view.View.VISIBLE : android.view.View.GONE);
        };
        class Binding implements DefaultLifecycleObserver, Runnable, TextWatcher {
            boolean active() {
                return model.acceptsPresentation(this) && dialog.isShowing()
                        && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
            }

            @Override public void run() {
                if (extras != null) extras.close();
                if (tools != null) tools.close();
                model.releasePresentation(this);
                if (media != null) media.close(); else attachments.close();
                host.getLifecycle().removeObserver(this);
                model.changes().removeObserver(observer);
                dialog.setOnDismissListener(null);
                input.removeTextChangedListener(this);
                send.setOnClickListener(null);
                retry.setOnClickListener(null);
                input.setText("");
                timeline.reset();
                dialog.dismiss();
            }

            @Override public void onResume(LifecycleOwner owner) {
                if (tools != null && !actions.current() && active()) model.refreshPresentation();
            }
            @Override public void onDestroy(LifecycleOwner owner) { run(); }
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (active()) model.editDraft(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        }
        var binding = new Binding();
        if (!model.attachPresentation(binding)) {
            if (extras != null) extras.close();
            if (media != null) media.close(); else attachments.close();
            return;
        }
        input.setText(model.draft());
        input.addTextChangedListener(binding);
        dialog.setOnDismissListener(ignored -> {
            if (!model.acceptsPresentation(binding)) return;
            binding.run();
            model.close();
            onDismiss.run();
        });
        send.setOnClickListener(ignored -> {
            if (!binding.active()) return;
            if (extras != null && extras.interceptReply(input.getText().toString(), () -> input.setText(""))) return;
            model.sendDraft();
            if (binding.active() && !input.getText().toString().equals(model.draft())) {
                input.setText(model.draft());
            }
        });
        retry.setOnClickListener(ignored -> { if (binding.active()) model.retry(); });
        host.getLifecycle().addObserver(binding);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        model.changes().observe(host, observer);
        model.startIfNeeded();
    }
}
