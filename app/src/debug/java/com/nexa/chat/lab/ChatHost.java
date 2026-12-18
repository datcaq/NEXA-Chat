package com.nexa.chat.lab;

import android.os.Handler;
import android.os.Looper;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.Lifecycle;
import com.nexa.chat.BuildConfig;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.advanced.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import com.nexa.chat.feature.messaging.inbox.ReadCursorClient;
import com.nexa.chat.ui.MessageDecorations;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import okhttp3.HttpUrl;

/** One foreground conversation. Never owns a second socket or a bearer. */
public final class ChatHost implements ChatTools {
    final AppCompatActivity activity;
    final LabTransport lab;
    ForegroundAuthSession auth;
    final LabMessages messages;
    final LabSocket replay;
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newSingleThreadExecutor();
    final Set<UUID> incoming = new HashSet<>();
    final Set<UUID> outgoing = new HashSet<>();
    final Set<UUID> groupRows = new LinkedHashSet<>();
    private BooleanSupplier ready = () -> false;
    private MessageDecorations decorations;
    private LabControls controls;
    private volatile boolean closed;
    private boolean negotiated;

    public static ReadCursorClient attach(AppCompatActivity host, ForegroundAuthSession auth,
            ReadCursorClient reader) {
        if (!BuildConfig.STAGE_DISPOSABLE_LAB || reader == null || !reader.active()
                || host.getLifecycle().getCurrentState() != Lifecycle.State.RESUMED) return reader;
        ChatAdmission scope = reader.admission();
        if (scope == null || (scope.type == Type.GROUP && !BuildConfig.STAGE_GROUP)) return reader;
        try {
            LabTransport lab = LabTransport.disposable(true, HttpUrl.get(BuildConfig.AUTH_BASE_URL),
                    auth, scope, reader::currentAdmission);
            ChatHost owner = new ChatHost(host, lab, reader::refreshSummary);
            owner.auth = auth;
            reader.bindTools(owner);
        } catch (IllegalArgumentException unavailable) {
            // Non-lab endpoint or expired admission. Keep legacy messaging.
        }
        return reader;
    }

    ChatHost(AppCompatActivity host, LabTransport lab, Runnable refresh) {
        this.activity = host;
        this.lab = lab;
        messages = new LabMessages(lab, main::post, code -> {
            if (code != 404 && active()) status("Lab · " + (code == 0 ? "Không thể kết nối" : code));
        });
        messages.onReply = () -> {
            if (active()) status("Đã gửi trả lời · mở lại nếu chưa thấy tin");
        };
        replay = lab.realtime(() -> main.post(() -> {
            if (active()) refresh.run();
        }));
        lab.onClose(() -> main.post(this::close));
    }

    boolean active() {
        return !closed && lab.current() && activity.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED
                && ready.getAsBoolean() && messages.actions.current();
    }

    @Override public MessageActions actions() { return messages.actions; }
    @Override public String protocol() { return LabSocket.PROTOCOL; }

    @Override public void subscribed(Predicate<String> send) {
        if (closed || !lab.current()) return;
        try {
            replay.bindSubscribed(send);
            negotiated = true;
        } catch (RuntimeException unavailable) { negotiated = false; }
    }

    @Override public void event(String text) {
        if (!closed && negotiated && lab.current()) {
            try { replay.replay(text); }
            catch (RuntimeException invalid) { negotiated = false; }
        }
    }

    @Override public void mount(LinearLayout parent, EditText input, MessageDecorations decorations,
            BooleanSupplier ready) {
        this.ready = ready;
        this.decorations = decorations;
        controls = new LabControls(this, input);
        parent.addView(controls);
    }

    @Override public void row(UUID message, boolean own) {
        if (closed || !lab.current()) return;
        if (lab.scope.type == Type.GROUP) {
            groupRows.add(message);
            return;
        }
        // Wait until the authorized row batch has been published.
        main.post(() -> {
            if (!active() || !actions().contains(message)) return;
            if (own) {
                outgoing.add(message);
                evidence(message);
            } else if (incoming.add(message)) {
                run(() -> lab.acknowledgeReceived(message), () -> {}, () -> incoming.remove(message));
            }
        });
    }

    private void evidence(UUID message) {
        io.execute(() -> {
            try {
                var facts = lab.senderReceipt(message);
                main.post(() -> {
                    if (active()) decorations.receipt(message, facts.deliveredAt != null, facts.readAt != null);
                });
            } catch (Exception unavailable) {
                main.post(() -> { if (active()) decorations.receipt(message, false, false); });
            }
        });
    }

    void refresh() {
        if (!active()) return;
        if (negotiated) {
            try { replay.sync(); } catch (RuntimeException disconnected) { negotiated = false; }
        }
        for (UUID message : outgoing) if (actions().contains(message)) evidence(message);
        messages.reload();
    }

    interface Work { void execute() throws Exception; }

    void run(Work work, Runnable success, Runnable failure) {
        if (!active()) return;
        io.execute(() -> {
            try {
                lab.check();
                work.execute();
                lab.check();
                main.post(() -> { if (active()) success.run(); });
            } catch (Exception rejected) {
                main.post(() -> { if (active()) failure.run(); });
            }
        });
    }

    void status(String text) {
        if (controls != null && !closed) controls.feedback.setText(text);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        io.shutdownNow();
        if (controls != null) controls.dispose();
        messages.close();
        incoming.clear();
        outgoing.clear();
        groupRows.clear();
    }
}
