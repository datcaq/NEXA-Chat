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
import com.nexa.chat.ui.ConversationScreen;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.media.LocalAttachmentPanel;

/** Screen bound to one foreground chat model. */
public final class DirectChatDialog {
    private DirectChatDialog() {}

    public static void show(AppCompatActivity host, DirectChatViewModel model, Runnable onDismiss) {
        show(host, model, null, onDismiss);
    }

    public static void show(AppCompatActivity host, DirectChatViewModel model, String title, Runnable onDismiss) {
        var tools = model.tools();
        showScoped(host,model,onDismiss,tools == null ? model.servingActions() : tools.actions(),null,title);
    }

    /** Ports are supplied only after contract negotiation. Legacy callers never advertise support. */
    static void show(AppCompatActivity host, DirectChatViewModel model, Runnable onDismiss,
            com.nexa.chat.feature.messaging.advanced.MessageActions actions,
            com.nexa.chat.feature.messaging.inbox.DirectReceiptClient receipts) {
        showScoped(host,model,onDismiss,actions,receipts,null);
    }

    private static void showScoped(AppCompatActivity host, DirectChatViewModel model, Runnable onDismiss,
            com.nexa.chat.feature.messaging.advanced.MessageActions actions,
            com.nexa.chat.feature.messaging.inbox.DirectReceiptClient receipts, String title) {
        if (host.isDestroyed() || !model.current()) return;
        if (actions != null && !model.authorizes(actions)) return;
        var content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * host.getResources().getDisplayMetrics().density);

        var status = new TextView(host);
        var timeline = new com.nexa.chat.ui.MessageColumn(host);
        timeline.setPadding(pad, pad / 2, pad, pad / 2);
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

        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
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
        composer.setPadding(pad / 4, pad / 2, pad / 2, pad / 2);
        var plus = ConversationScreen.icon(host, R.drawable.nx_plus, R.string.messaging_media_add);
        composer.addView(plus);
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        ConversationScreen.sendIcon(host, send, R.string.messaging_realtime_send);
        composer.addView(send);
        var extras = actions == null ? null : new com.nexa.chat.ui.MessageDecorations(timeline, actions, receipts);
        if (extras != null) content.addView(extras.draft());
        var tools = model.tools();
        if (tools != null) tools.mount(content, input, extras, () -> model.reader() != null && model.reader().active());
        var controls = new com.nexa.chat.ui.ComposerActions(host, composer, input, plus);
        content.addView(retry);
        var attachments = MessagingFeatures.MEDIA ? null : new LocalAttachmentPanel(host, model::current);
        var media = MessagingFeatures.MEDIA ? new DirectMediaPanel(host, model, plus, controls) : null;
        if (attachments != null) {
            attachments.inline(() -> {});
            controls.media(attachments::file, attachments::video, attachments::photo, attachments::cameraResult);
        }
        var tray = new ScrollView(host) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.min(MeasureSpec.getSize(height), Math.max(0, content.getHeight() / 3));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        tray.addView(media == null ? attachments : media);
        content.addView(tray);
        if (tools == null) model.mountPremium(content, controls, send);
        content.addView(composer);
        controls.attach(content);
        var screen = new ConversationScreen(host, false, title, scroll, content, status);
        screen.translationTools(timeline, input, model::presentationReady);
        screen.addEmoji(composer, input);
        screen.bind(model::presentationReady, list -> { if (media != null) media.showDetails(screen,list); });
        Observer<DirectChatViewModel.Snapshot> observer = snapshot -> {
            if (!model.presentationReady()) screen.resetPages();
            if (media != null) media.update(snapshot,screen);
            if (snapshot.state == DirectRealtimeClient.State.CLOSED) {
                timeline.reset();
                input.setText("");
                screen.dismiss();
                return;
            }
            boolean atEnd = !scroll.canScrollVertically(1);
            timeline.reset();
            if (extras != null && (snapshot.state == DirectRealtimeClient.State.RECOVERY_REQUIRED
                    || !model.authorizes(actions))) extras.close();
            screen.beginRows();
            for (int i=0;i<snapshot.messages.size();i++) {
                var row=snapshot.messages.get(i);
                // A persisted row can be attachment-only. Observe every rendered part
                // before handing one message ID to the owner's contiguous-prefix reader.
                var reader = model.reader();
                boolean typed = row.attachments.isEmpty() && (row.text == null
                        || (tools == null && com.nexa.chat.feature.messaging.inbox.TypedRows.fallback(row.text)));
                boolean text = !typed && row.text != null && !row.text.isEmpty();
                if(text) screen.record(row.text);
                int[] remaining = { (row.attachments.isEmpty()?0:1) + (text || typed ? 1 : 0) };
                Runnable visible = () -> {
                    if (reader != null && model.reader() == reader && screen.isShowing()
                            && host.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED
                            && --remaining[0] == 0) {
                        reader.visible(row.id);
                        reader.reactionsFor(row.id);
                    }
                };
                if (typed) {
                    var rows = reader == null ? null : reader.mediaRows(host,screen);
                    var anchor = timeline.message(host.getString(rows == null ? R.string.media_unavailable : R.string.chat_loading),
                            row.own,row.displayedAt,null,null);
                    if (rows != null) {
                        if(extras!=null)extras.bind(anchor,row.id,row.replyToMessageId,row.clientMessageId);
                        rows.bind(timeline,anchor,row.id,row.sequence,row.sender,row.text,row.own,()->{
                            var admission=reader.currentAdmission();
                            if(reader==model.reader() && admission!=null)
                                reader.received(admission.conversation,admission.lineage,row.id,row.sender);
                            visible.run();
                        },
                                dto->model.restoreMedia(row,dto));
                    }
                }
                if (!row.attachments.isEmpty()) {
                    var file = row.attachments.get(0);
                    String label=host.getString(file.mediaType == com.nexa.chat.feature.messaging.media.AttachmentMetadata.Kind.IMAGE
                            ? R.string.chat_image : file.mediaType == com.nexa.chat.feature.messaging.media.AttachmentMetadata.Kind.VIDEO
                            ? R.string.inbox_video : R.string.projection_file);
                    if(row.attachments.size()>1)label+=" · "+row.attachments.size();
                    var anchor=timeline.message(text ? row.text : label,row.own,row.displayedAt,null,null);
                    timeline.actionMenu(anchor,()->model.presentationReady() && screen.isShowing());
                    if(extras!=null && snapshot.state==DirectRealtimeClient.State.READY)
                        extras.bind(anchor,row.id,row.replyToMessageId,row.clientMessageId);
                    if(text)timeline.observeBubble(anchor,visible);
                    if(media!=null)media.parts(timeline,anchor,row.attachments,visible);
                    else anchor.setText(R.string.media_unavailable);
                }
                if (text && row.attachments.isEmpty()) {
                    var bubble = timeline.message(row.text, row.own, row.displayedAt, row.text,
                            () -> model.current() && screen.isShowing()
                                    && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED));
                    if (extras != null && snapshot.state == DirectRealtimeClient.State.READY)
                        extras.bind(bubble, row.id, row.replyToMessageId, row.clientMessageId);
                    if (tools != null && snapshot.state == DirectRealtimeClient.State.READY)
                        tools.row(row.id, row.own);
                    var previous = i == 0 ? null : snapshot.messages.get(i-1);
                    var next = i+1 == snapshot.messages.size() ? null : snapshot.messages.get(i+1);
                    timeline.decorate(bubble,row.own,
                            previous == null || !com.nexa.chat.ui.MessageRun.adjacent(
                                    previous.own,previous.displayedAt,row.own,row.displayedAt),
                            next == null || !com.nexa.chat.ui.MessageRun.adjacent(
                                    row.own,row.displayedAt,next.own,next.displayedAt),null);
                    if (reader != null && reader.active()) {
                        timeline.observeBubble(bubble, visible);
                    }
                }
                if (row.own && reader != null && reader.active()) {
                    var evidence = reader.receipt(row.id);
                    if (evidence == com.nexa.chat.feature.messaging.inbox.DirectReceiptClient.State.SEEN)
                        timeline.receipt(R.string.messaging_receipt_read);
                    else if (evidence == com.nexa.chat.feature.messaging.inbox.DirectReceiptClient.State.DELIVERED)
                        timeline.receipt(R.string.messaging_receipt_delivered);
                }
            }
            if (extras != null && snapshot.state == DirectRealtimeClient.State.READY) extras.publish();
            if (snapshot.pending != null) timeline.note(snapshot.pending);
            if (atEnd) screen.bottom();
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
                return model.acceptsPresentation(this) && screen.isShowing()
                        && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
            }

            @Override public void run() {
                if (extras != null) extras.close();
                if (tools != null) tools.close();
                model.photoScreen(null);
                model.releasePresentation(this);
                if (media != null) media.close(); else attachments.close();
                host.getLifecycle().removeObserver(this);
                model.changes().removeObserver(observer);
                screen.setExit(null);
                input.removeTextChangedListener(this);
                send.setOnClickListener(null);
                retry.setOnClickListener(null);
                input.setText("");
                timeline.reset();
                screen.dismiss();
            }

            @Override public void onPause(LifecycleOwner owner) { model.photoScreen(null); }
            @Override public void onResume(LifecycleOwner owner) {
                if(active()) model.photoScreen(screen);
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
        screen.setExit(() -> {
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
        screen.show();
        if(host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) model.photoScreen(screen);
        screen.bindCalls(model.callPanel(host, title));
        model.changes().observe(host, observer);
        model.startIfNeeded();
    }
}
