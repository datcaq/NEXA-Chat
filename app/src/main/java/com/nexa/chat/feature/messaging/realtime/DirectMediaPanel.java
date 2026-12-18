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
    private final Button files;
    private androidx.appcompat.app.AlertDialog chooser;
    private java.util.List<AttachmentMetadata> visible = java.util.Collections.emptyList();
    private DirectMediaComposer composer;
    private LocalAttachmentPanel picker;
    private ActivityResultLauncher<String> save;
    private AttachmentMetadata target;
    private boolean closed;

    DirectMediaPanel(AppCompatActivity host, DirectChatViewModel model) {
        super(host);
        this.host = host;
        this.model = model;
        setOrientation(VERTICAL);
        status = new TextView(host);
        send = new Button(host);
        com.nexa.chat.ui.ChatStyle.action(send, R.drawable.nx_send, true);
        send.setText(R.string.messaging_attachment_send);
        send.setOnClickListener(view -> send());
        files = new Button(host);
        com.nexa.chat.ui.ChatStyle.action(files, R.drawable.nx_clip, false);
        files.setText(R.string.messaging_attachment_browse);
        files.setOnClickListener(view -> choose());
        int pad = getResources().getDimensionPixelSize(R.dimen.nx_8);
        setPadding(0, pad, 0, pad);
        status.setTextAppearance(R.style.NexaCaption);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        files.setAllCaps(false);
        send.setAllCaps(false);
        addView(send);
        addView(status);
        addView(files);
        setVisibility(GONE);
    }

    void update(DirectChatViewModel.Snapshot snapshot) {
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
            picker = new LocalAttachmentPanel(host, bound::current);
            addView(picker, 0);
            send.setEnabled(true);
            send.setText(R.string.messaging_attachment_send);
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
        visible = items;
        files.setVisibility(items.isEmpty() ? GONE : VISIBLE);
    }

    private void choose() {
        if (target != null || composer == null || !composer.current()) return;
        var owner = composer;
        var items = visible;
        String[] labels = new String[items.size()];
        for (int i = 0; i < items.size(); i++)
            labels[i] = host.getString(R.string.messaging_attachment_save, items.get(i).originalFileName);
        chooser = new com.google.android.material.dialog.MaterialAlertDialogBuilder(host)
                .setItems(labels, (dialog, index) -> {
                    var file = items.get(index);
                    if (composer != owner || !owner.current() || !visible.contains(file)) return;
                    target = file;
                    try { save.launch(file.originalFileName); }
                    catch (android.content.ActivityNotFoundException unavailable) {
                        target = null;
                        report(composer, R.string.messaging_media_error);
                    }
                }).create();
        chooser.setOnDismissListener(ignored -> chooser = null);
        chooser.show();
    }

    private void send() {
        var bound = composer;
        if (bound == null || !bound.current()) return;
        var source = bound.canRetry() ? null : picker.freezeSelection();
        if (source == null && !bound.canRetry()) { report(bound, R.string.messaging_media_error); return; }
        send.setEnabled(false);
        status.setText(R.string.messaging_attachment_sending);
        if (!bound.submit(source, outcome -> {
            if (!bound.current()) return;
            send.setEnabled(true);
            boolean sent = outcome == DirectMediaRest.Outcome.PERSISTED;
            if (!bound.canRetry()) picker.releaseSelection(sent);
            send.setText(bound.canRetry() ? R.string.messaging_realtime_retry : R.string.messaging_attachment_send);
            report(bound, sent ? R.string.messaging_realtime_sent : bound.canRetry()
                    ? R.string.messaging_realtime_ambiguous : R.string.messaging_media_error);
        })) {
            picker.releaseSelection(false);
            send.setEnabled(true);
            report(bound, R.string.messaging_media_error);
        }
    }

    private void report(DirectMediaComposer bound, int message) {
        if (bound.current()) status.setText(message);
    }

    private void detachAdmission() {
        if (composer != null) composer.close();
        composer = null;
        target = null;
        if (save != null) save.unregister();
        save = null;
        if (picker != null) { picker.close(); removeView(picker); }
        picker = null;
        if (chooser != null) chooser.dismiss();
        visible = java.util.Collections.emptyList();
        status.setText("");
        setVisibility(GONE);
    }

    @Override public void close() {
        closed = true;
        detachAdmission();
        worker.shutdown();
    }
}
