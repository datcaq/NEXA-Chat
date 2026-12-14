package com.nexa.chat.feature.messaging.realtime;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionRepository;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONException;
import org.json.JSONObject;

/** Foreground DIRECT chat state. Auth owns the credential and publishes epoch invalidation. */
public final class DirectChatViewModel extends ViewModel implements AutoCloseable {
    private static final MediaType JSON = MediaType.get("application/json");
    private final Handler owner = new Handler(Looper.getMainLooper());
    private final ForegroundAuthSession auth;
    private final UUID user;
    private final UUID epoch;
    private final UUID peer;
    private final UUID expectedConversation;
    private final HttpUrl base;
    private final OkHttpClient template = new OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .build();
    private final SessionRepository.Subscription scope;
    private final MutableLiveData<Snapshot> changes = new MutableLiveData<>();
    private final TreeMap<Long, Row> rows = new TreeMap<>();
    private final Runnable reconnect = this::connect;
    private Call opening;
    private DirectRealtimeClient transport;
    private UUID grant;
    private final DirectChatPresentationState presentation = new DirectChatPresentationState(this::current);
    private final PendingDirectSend pending = new PendingDirectSend();
    private DirectRealtimeClient.State state = DirectRealtimeClient.State.CONNECTING;
    private boolean closed;
    private int attempts;

    public static final class Row {
        public final UUID id;
        public final boolean own;
        public final String text;
        Row(UUID id, boolean own, String text) {
            this.id = id;
            this.own = own;
            this.text = text;
        }
    }

    public static final class Snapshot {
        public final List<Row> messages;
        public final DirectRealtimeClient.State state;
        public final DirectRealtimeClient.Settlement settlement;
        public final String pending;
        Snapshot(List<Row> messages, DirectRealtimeClient.State state,
                DirectRealtimeClient.Settlement settlement, String pending) {
            this.messages = messages;
            this.state = state;
            this.settlement = settlement;
            this.pending = pending;
        }
    }

    public DirectChatViewModel(ForegroundAuthSession auth, String origin, UUID user, UUID epoch, UUID peer) {
        this(auth, origin, user, epoch, peer, null);
    }

    public DirectChatViewModel(ForegroundAuthSession auth, String origin, UUID user, UUID epoch,
            UUID peer, UUID expectedConversation) {
        this.auth = auth;
        this.expectedConversation = expectedConversation;
        this.user = user;
        this.epoch = epoch;
        this.peer = peer;
        base = HttpUrl.get(origin);
        if (!base.isHttps() || base.query() != null || base.fragment() != null
                || !base.username().isEmpty() || !base.password().isEmpty()) {
            throw new IllegalArgumentException("Trusted HTTPS origin required");
        }
        scope = auth.sessions().observe(owner::post, ignored -> {
            if (!current()) close();
        });
    }

    public LiveData<Snapshot> changes() { return changes; }

    /** Verify the same Auth owner, canonical user and epoch before host reattachment. */
    public boolean canReattach(ForegroundAuthSession owner, SessionSnapshot admitted) {
        return auth == owner && admitted != null && admitted.isAuthenticatedIn(epoch)
                && user.equals(admitted.getCurrentUserId()) && current();
    }

    /** Detach all Activity-owned references while keeping the valid chat transport in memory. */
    public void detachForRecreation() { presentation.detach(); }

    boolean attachPresentation(Runnable detach) { return presentation.attach(detach); }
    void releasePresentation(Runnable detach) { presentation.release(detach); }
    boolean acceptsPresentation(Runnable detach) { return presentation.accepts(detach); }

    String draft() { return presentation.draft(); }
    void editDraft(String value) { presentation.edit(value); }

    void sendDraft() {
        if (send(presentation.draft())) presentation.edit("");
    }

    void startIfNeeded() { presentation.startOnce(this::connect); }

    public void connect() {
        owner.removeCallbacks(reconnect);
        if (!current()) return;
        if (transport != null) {
            transport.connect();
            return;
        }
        if (opening != null) return;
        state = DirectRealtimeClient.State.CONNECTING;
        publish();
        var url = base.newBuilder().addPathSegments("api/v1/conversations/direct").build();
        var request = new Request.Builder().url(url).post(RequestBody.create(
                "{\"peerUserId\":\"" + peer + "\"}", JSON)).build();
        opening = auth.scopedHttpClient(template, user, epoch).newCall(request);
        opening.enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException error) {
                owner.post(() -> finishOpen(call, null));
            }

            @Override public void onResponse(Call call, Response response) {
                try (Response owned = response) {
                    String body = owned.isSuccessful() && owned.body() != null ? owned.body().string() : null;
                    owner.post(() -> finishOpen(call, body));
                } catch (IOException failed) {
                    onFailure(call, failed);
                }
            }
        });
    }

    private void finishOpen(Call call, String body) {
        if (!current() || opening != call) return;
        opening = null;
        if (body == null) {
            state = DirectRealtimeClient.State.RECOVERY_REQUIRED;
            publish();
            return;
        }
        try {
            var opened = new JSONObject(body);
            UUID conversation = UUID.fromString(opened.getString("id"));
            if (expectedConversation != null && !expectedConversation.equals(conversation)) {
                throw new JSONException("Unexpected DIRECT conversation");
            }
            grant = UUID.fromString(opened.getString("directAuthorityId"));
            transport = new DirectRealtimeClient(
                    (account, scopeId) -> auth.scopedHttpClient(template, account, scopeId),
                    base, auth.sessions(), owner::post, new DirectRealtimeClient.Observer() {
                @Override public void onState(DirectRealtimeClient.State updated) {
                    if (!current()) return;
                    state = updated;
                    if (updated == DirectRealtimeClient.State.CONNECTING) rows.clear();
                    if (updated == DirectRealtimeClient.State.READY) attempts = 0;
                    if (updated == DirectRealtimeClient.State.RECOVERY_REQUIRED && attempts < 3) {
                        owner.postDelayed(reconnect, 1000L << attempts++);
                    }
                    publish();
                }

                @Override public void onMessage(JSONObject message) {
                    if (!current()) return;
                    long sequence = Long.parseLong(message.optString("serverSequence"));
                    rows.put(sequence, new Row(UUID.fromString(message.optString("messageId")),
                            user.toString().equals(message.optString("senderId")), message.optString("body")));
                    publish();
                }

                @Override public void onSettlement(UUID key, DirectRealtimeClient.Settlement updated) {
                    if (current() && pending.settle(key, updated)) publish();
                }
            }, conversation);
            transport.connect();
        } catch (JSONException | IllegalArgumentException malformed) {
            state = DirectRealtimeClient.State.RECOVERY_REQUIRED;
            publish();
        }
    }

    public boolean send(String body) {
        if (!current() || transport == null || pending.operation() != null || state != DirectRealtimeClient.State.READY
                || body.trim().isEmpty() || body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 16000) {
            return false;
        }
        var operation = pending.begin(grant, body);
        if (!transport.send(operation)) {
            pending.settle(operation.clientMessageId(), DirectRealtimeClient.Settlement.AMBIGUOUS);
            publish();
        }
        return true;
    }

    public void retry() {
        if (!current()) return;
        if (state == DirectRealtimeClient.State.RECOVERY_REQUIRED) {
            attempts = 0;
            connect();
        } else if (pending.operation() != null
                && pending.settlement() == DirectRealtimeClient.Settlement.AMBIGUOUS) {
            transport.send(pending.operation());
        }
    }

    boolean current() {
        return !closed && auth.isCurrentScope(user, epoch);
    }

    private void publish() {
        if (current()) changes.setValue(new Snapshot(new ArrayList<>(rows.values()), state,
                pending.settlement(), pending.operation() == null ? null : pending.operation().body()));
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        scope.close();
        owner.removeCallbacks(reconnect);
        if (opening != null) opening.cancel();
        if (transport != null) transport.close();
        rows.clear();
        presentation.clear();
        pending.clear();
        changes.setValue(new Snapshot(java.util.Collections.emptyList(),
                DirectRealtimeClient.State.CLOSED, null, null));
        template.dispatcher().cancelAll();
        template.connectionPool().evictAll();
    }

    @Override protected void onCleared() { close(); }
}
