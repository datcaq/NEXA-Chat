package com.nexa.chat.feature.messaging.realtime;

import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.media.AttachmentMetadata;
import com.nexa.chat.feature.messaging.media.LocalAttachmentPanel;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.Executors;

/** Installed only when the MEDIA gate is approved. One picker lifetime per READY admission. */
final class DirectMediaPanel extends LinearLayout implements AutoCloseable {
    private final AppCompatActivity host;
    private final DirectChatViewModel model;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private final TextView status;
    private final Button send;
    private final LinearLayout strip;
    private final android.view.View plus, photo;

    private java.util.List<AttachmentMetadata> visible = java.util.Collections.emptyList();
    private DirectMediaComposer composer;
    private ConversationImages images;

    void showDetails(com.nexa.chat.ui.ConversationScreen screen, LinearLayout list) {
        var current = images;
        if (current != null && !visible.isEmpty()) {
            screen.line(list,host.getText(R.string.chat_media),() -> {
                if (images == current) current.gallery(visible);
            });
        }
    }

    boolean image(com.nexa.chat.ui.MessageColumn timeline, TextView stub, AttachmentMetadata file,
                  Runnable visibleRow) {
        if (file.mediaType != AttachmentMetadata.Kind.IMAGE) return false;
        if (images != null) images.inline(timeline,stub,file,visibleRow);
        else stub.setText(R.string.chat_loading);
        return true;
    }
    private LocalAttachmentPanel picker;
    private ActivityResultLauncher<String> save;
    private AttachmentMetadata target;
    private boolean closed;

    DirectMediaPanel(AppCompatActivity host, DirectChatViewModel model, android.view.View plus, android.view.View photo) {
        super(host);
        this.host = host;
        this.model = model;
        setOrientation(VERTICAL);
        status = new TextView(host);
        send = new Button(host);
        com.nexa.chat.ui.ChatStyle.action(send, R.drawable.nx_send, true);
        com.nexa.chat.ui.ConversationScreen.sendIcon(host, send, R.string.messaging_attachment_send);
        send.setOnClickListener(view -> send());
        this.plus = plus;
        this.photo = photo;
        plus.setOnClickListener(v -> { if (picker != null) picker.choose(); });
        photo.setOnClickListener(v -> { if (picker != null) picker.photo(); });
        plus.setEnabled(false);
        photo.setEnabled(false);
        send.setVisibility(GONE);
        int pad = getResources().getDimensionPixelSize(R.dimen.nx_8);
        setPadding(pad, 0, pad, 0);
        status.setTextAppearance(R.style.NexaCaption);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);

        send.setAllCaps(false);
        strip = new LinearLayout(host);
        strip.setGravity(android.view.Gravity.CENTER_VERTICAL);
        strip.addView(send);
        addView(strip);
        status.setVisibility(GONE);
        addView(status);

        setVisibility(GONE);
    }

    void update(DirectChatViewModel.Snapshot snapshot, com.nexa.chat.ui.ConversationScreen screen) {
        if (closed) return;
        if (snapshot.state != DirectRealtimeClient.State.READY) {
            detachAdmission();
            return;
        }
        if (composer == null || !composer.current()) {
            detachAdmission();
            var bound = model.composer(host.getCacheDir().toPath(), worker);
            if (bound == null) return;
            composer = bound;
            images = new ConversationImages(host,model,bound,worker,screen,scopedSave());
            picker = new LocalAttachmentPanel(host, bound::current);
            strip.addView(picker, 0, new LayoutParams(0, -2, 1));
            plus.setEnabled(true);
            photo.setEnabled(true);
            picker.inline(() -> send.setVisibility(picker.hasSelection() ? VISIBLE : GONE));
            send.setEnabled(true);
            send.setContentDescription(host.getString(R.string.messaging_attachment_send));
            save = host.getActivityResultRegistry().register("direct-save-" + UUID.randomUUID(),
                    new ActivityResultContracts.CreateDocument("*/*"), uri -> {
                        if (!bound.current()) return;
                        var file = target;
                        target = null;
                        if (uri == null || file == null || !"content".equals(uri.getScheme())) return;
                        if (!model.downloadMedia(bound.client, file, worker, bytes -> {
                            if (!bound.current()) { bytes.close(); return; }
                            worker.execute(() -> {
                                try (bytes; var stream = host.getContentResolver().openOutputStream(uri, "wt")) {
                                    if (stream == null) throw new IOException("No destination");
                                    try (var sink = okio.Okio.buffer(okio.Okio.sink(stream))) { bytes.writeTo(sink); }
                                    host.runOnUiThread(() -> report(bound, R.string.messaging_attachment_saved));
                                } catch (IOException | RuntimeException failed) {
                                    host.runOnUiThread(() -> report(bound, R.string.messaging_media_error));
                                }
                            });
                        }, failure -> report(bound, R.string.messaging_media_error)))
                            report(bound, R.string.messaging_media_error);
                    });
            setVisibility(VISIBLE);
        }
        var items = new java.util.ArrayList<AttachmentMetadata>();
        for (var row : snapshot.messages) items.addAll(row.attachments);
        if (images != null && !items.containsAll(visible)) {
            images.close();
            images = new ConversationImages(host,model,composer,worker,screen,scopedSave());
        }
        visible = items;

    }

    java.util.function.Consumer<AttachmentMetadata> scopedSave() {
        var owner = composer;
        return file -> {
            if (owner != null && composer == owner) save(file);
        };
    }

    private void save(AttachmentMetadata file) {
        if (target != null || composer == null || !composer.current() || !visible.contains(file)) return;
        target = file;
        try { save.launch(file.originalFileName); }
        catch (android.content.ActivityNotFoundException unavailable) {
            target = null;
            report(composer, R.string.messaging_media_error);
        }
    }

    private void send() {
        var bound = composer;
        if (bound == null || !bound.current()) return;
        var source = bound.canRetry() ? null : picker.freezeSelection();
        if (source == null && !bound.canRetry()) { report(bound, R.string.messaging_media_error); return; }
        send.setEnabled(false);
        report(bound, R.string.messaging_attachment_sending);
        if (!bound.submit(source, outcome -> {
            if (!bound.current()) return;
            send.setEnabled(true);
            boolean sent = outcome == DirectMediaRest.Outcome.PERSISTED;
            if (!bound.canRetry()) picker.releaseSelection(sent);
            send.setContentDescription(host.getString(bound.canRetry()
                    ? R.string.messaging_realtime_retry : R.string.messaging_attachment_send));
            report(bound, sent ? R.string.messaging_realtime_sent : bound.canRetry()
                    ? R.string.messaging_realtime_ambiguous : R.string.messaging_media_error);
        })) {
            picker.releaseSelection(false);
            send.setEnabled(true);
            report(bound, R.string.messaging_media_error);
        }
    }

    private void report(DirectMediaComposer bound, int message) {
        if (bound.current()) {
            status.setVisibility(VISIBLE);
            status.setText(message);
        }
    }

    private void detachAdmission() {
        if (images != null) images.close();
        images = null;
        if (composer != null) composer.close();
        composer = null;
        target = null;
        if (save != null) save.unregister();
        save = null;
        if (picker != null) { picker.close(); strip.removeView(picker); }
        picker = null;
        plus.setEnabled(false);
        photo.setEnabled(false);
        send.setVisibility(GONE);
        visible = java.util.Collections.emptyList();
        status.setText("");
        status.setVisibility(GONE);
        setVisibility(GONE);
    }

    @Override public void close() {
        closed = true;
        detachAdmission();
        worker.shutdown();
    }
}
