package com.nexa.chat.lab;

import android.os.Handler;
import android.os.Looper;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.Lifecycle;
import com.nexa.chat.feature.messaging.inbox.DirectReceiptClient.State;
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
    private final WireTrial trial;
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newSingleThreadExecutor();
    final Set<UUID> incoming = new HashSet<>();
    final Set<UUID> outgoing = new HashSet<>();
    private BooleanSupplier ready = () -> false;
    private MessageDecorations decorations;
    private LabControls controls;
    private volatile boolean closed;
    private volatile boolean negotiated;
    private volatile long generation;
    private final Map<UUID, Object> lookups = new HashMap<>();

    public static ReadCursorClient attach(AppCompatActivity host, ForegroundAuthSession auth,
            ReadCursorClient reader) {
        if (!BuildConfig.STAGE_DISPOSABLE_LAB || reader == null || !reader.active()
                || host.getLifecycle().getCurrentState() != Lifecycle.State.RESUMED) return reader;
        ChatAdmission scope = reader.admission();
        if (scope == null || (scope.type == Type.GROUP && !BuildConfig.STAGE_GROUP)) return reader;
        try {
            HttpUrl origin = HttpUrl.get(BuildConfig.AUTH_BASE_URL);
            // Serving uses the existing public capability-driven reader and legacy socket.
            if (LabTransport.environment(origin) != LabTransport.Environment.ISOLATED) return reader;
            if (BuildConfig.PREMIUM_WIRE_TRIAL && !WireTrial.allowed(origin)) return reader;
            LabTransport lab = LabTransport.disposable(true, origin,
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
        Runnable invalidate = () -> {
            long ticket = generation;
            main.post(() -> {
                if (generation == ticket && active()) refresh.run();
            });
        };
        trial = lab.trial
                ? new WireTrial(lab, invalidate) : null;
        replay = lab.realtime(invalidate);
        lab.onClose(() -> main.post(this::close));
    }

    boolean active() {
        return !closed && lab.current() && activity.getLifecycle().getCurrentState() == Lifecycle.State.RESUMED
                && ready.getAsBoolean() && messages.actions.current();
    }

    @Override public MessageActions actions() { return messages.actions; }
    @Override public String protocol() { return trial == null ? LabSocket.PROTOCOL : WireTrial.PROTOCOL; }
    @Override public void historyIdentity(UUID message, long sequence) {
        if (trial != null && negotiated && !closed) trial.history(message, sequence);
    }
    @Override public boolean acceptsTimelinePage() { return trial != null; }

    @Override public void subscribed(Predicate<String> send) {
        if (trial == null) subscribed(null, null, send);
    }

    @Override public void subscribed(UUID connection, UUID subscription, Predicate<String> send) {
        if (closed || !lab.current()) return;
        generation++;
        lookups.clear();
        incoming.clear();
        for (UUID id : outgoing) decorations.receipt(id, State.UNKNOWN);
        try {
            if (trial != null) trial.bind(connection, subscription, send);
            replay.bindSubscribed(send);
            negotiated = true;
        } catch (RuntimeException unavailable) { negotiated = false; }
    }

    @Override public void event(String text) {
        if (!closed && negotiated && lab.current()) {
            try { if (trial == null || !trial.consume(text)) replay.replay(text); }
            catch (RuntimeException invalid) { negotiated = false; }
        }
    }

    @Override public void mount(LinearLayout parent, EditText input, MessageDecorations decorations,
            BooleanSupplier ready) {
        this.ready = ready;
        this.decorations = decorations;
        // MessageColumn owns translation and model lifetime in the integrated host.
        controls = new LabControls(this, input);
        parent.addView(controls);
    }

    @Override public void groupScreen(com.nexa.chat.ui.ConversationScreen screen, LinearLayout composer) {
        if (!closed && controls.files != null) controls.files.mount(screen, composer);
    }

    @Override public void groupBubble(UUID message, TextView bubble, Runnable observed) {
        if (!closed && actions().current() && controls.files != null)
            controls.files.bind(message, bubble, observed);
        else ChatTools.super.groupBubble(message, bubble, observed);
    }

    @Override public void row(UUID message, boolean own) {
        if (closed || !lab.current()) return;
        if (lab.scope.type == Type.GROUP) return;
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
        long connection = generation;
        Object ticket = new Object();
        lookups.put(message, ticket);
        io.execute(() -> {
            State state = lab.receiptState(message);
            main.post(() -> {
                if (active() && generation == connection && lookups.remove(message, ticket)
                        && actions().contains(message)) decorations.receipt(message, state);
            });
        });
    }

    void refresh() {
        if (!active()) return;
        if (negotiated) {
            try {
                replay.sync();
                if (trial != null) trial.sync();
            } catch (RuntimeException disconnected) { negotiated = false; }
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
        negotiated = false;
        generation++;
        lookups.clear();
        lab.close();
        io.shutdownNow();
        if (controls != null) controls.dispose();
        messages.close();
        incoming.clear();
        outgoing.clear();
    }
}
