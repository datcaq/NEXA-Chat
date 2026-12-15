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
        if (host.isDestroyed() || !model.current()) return;
        var content = new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * host.getResources().getDisplayMetrics().density);
        content.setPadding(pad, pad, pad, pad);
        var status = new TextView(host);
        var timeline = new TextView(host);
        var scroll = new ScrollView(host);
        scroll.addView(timeline);
        var input = new EditText(host);
        input.setHint(R.string.messaging_realtime_write);
        var send = new Button(host);
        send.setText(R.string.messaging_realtime_send);
        var retry = new Button(host);
        retry.setText(R.string.messaging_realtime_retry);
        content.addView(status);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, pad * 12));
        content.addView(input);
        content.addView(send);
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
                timeline.setText("");
                input.setText("");
                dialog.dismiss();
                return;
            }
            StringBuilder text = new StringBuilder();
            for (var row : snapshot.messages) {
                text.append(host.getString(row.own ? R.string.messaging_realtime_you
                        : R.string.messaging_realtime_friend, row.text)).append('\n');
            }
            if (snapshot.pending != null) text.append(snapshot.pending);
            timeline.setText(text);
            scroll.post(() -> {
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
        };
        class Binding implements DefaultLifecycleObserver, Runnable, TextWatcher {
            boolean active() {
                return model.acceptsPresentation(this) && dialog.isShowing()
                        && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
            }

            @Override public void run() {
                model.releasePresentation(this);
                if (media != null) media.close(); else attachments.close();
                host.getLifecycle().removeObserver(this);
                model.changes().removeObserver(observer);
                dialog.setOnDismissListener(null);
                input.removeTextChangedListener(this);
                send.setOnClickListener(null);
                retry.setOnClickListener(null);
                input.setText("");
                timeline.setText("");
                dialog.dismiss();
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
            model.sendDraft();
            if (binding.active() && !input.getText().toString().equals(model.draft())) {
                input.setText(model.draft());
            }
        });
        retry.setOnClickListener(ignored -> { if (binding.active()) model.retry(); });
        host.getLifecycle().addObserver(binding);
        dialog.show();
        model.changes().observe(host, observer);
        model.startIfNeeded();
    }
}
