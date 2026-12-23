package com.nexa.chat.feature.messaging.media;

import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.nexa.chat.R;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** Optional GROUP control. No picker, transfer or automatic retry without an approved port. */
public final class GroupAttachmentPanel extends LinearLayout implements AutoCloseable {
    private final GroupMediaTransfer transfer;
    private final BooleanSupplier admitted;
    private final LocalAttachmentPanel picker;
    private final Button submit, cancel;
    private final TextView status;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private long generation;
    private boolean closed;

    public GroupAttachmentPanel(AppCompatActivity host, GroupMediaTransfer transfer,
            BooleanSupplier session, BooleanSupplier admitted) {
        super(host);
        this.transfer = transfer;
        this.admitted = admitted;
        setOrientation(VERTICAL);
        setSaveFromParentEnabled(false);
        picker = new LocalAttachmentPanel(host, session);
        addView(picker);
        status = new TextView(host);
        status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(status);
        submit = new Button(host);
        submit.setText(R.string.messaging_attachment_send);
        submit.setOnClickListener(v -> send());
        addView(submit);
        cancel = new Button(host);
        cancel.setText(android.R.string.cancel);
        cancel.setOnClickListener(v -> reset());
        addView(cancel);
        setVisibility(GONE);
    }

    private void send() {
        if (closed || !admitted.getAsBoolean() || !submit.isEnabled()) return;
        var selection = transfer.state() == GroupMediaTransfer.State.EMPTY ? picker.freezeGroupSelection(transfer.generation()) : null;
        if (selection == null && transfer.state() == GroupMediaTransfer.State.EMPTY) {
            status.setText(R.string.messaging_media_error);
            return;
        }
        long request = ++generation;
        submit.setEnabled(false);
        status.setText(R.string.messaging_attachment_sending);
        worker.execute(() -> {
            try {
                if (selection != null) selection.prepare(transfer);
                if (transfer.state() != GroupMediaTransfer.State.UPLOADED) transfer.upload();
                transfer.commit();
            } catch (IOException | RuntimeException unavailable) {
                // Only LINKED is success. Retry a frozen upload or an ambiguous commit explicitly.
            }
            post(() -> {
                if (closed || generation != request || !admitted.getAsBoolean()) return;
                submit.setEnabled(true);
                switch (transfer.state()) {
                    case LINKED:
                        reset();
                        status.setText(R.string.group_send_saved);
                        break;
                    case UPLOADED:
                    case RETRY:
                        submit.setText(R.string.messaging_realtime_retry);
                        status.setText(R.string.group_send_unknown);
                        break;
                    default:
                        reset();
                        status.setText(R.string.messaging_media_error);
                }
            });
        });
    }

    public void reset() {
        generation++;
        transfer.cancel();
        picker.releaseSelection(true);
        status.setText("");
        submit.setEnabled(true);
        submit.setText(R.string.messaging_attachment_send);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        generation++;
        setVisibility(GONE);
        status.setText("");
        picker.close();
        transfer.close();
        worker.shutdownNow();
    }
}
