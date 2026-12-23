package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.auth.session.SessionRepository;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import org.json.JSONException;
import org.json.JSONObject;

/** One foreground DIRECT conversation. All public methods and callbacks run on the host serial executor. */
public final class DirectRealtimeClient implements AutoCloseable {
    private static final MediaType JSON = MediaType.get("application/json");
    private static final int MAX_CATCH_UP = 64;
    private static final int MAX_HISTORY_MESSAGES = 5000;
    private static final int MAX_PAGES = 50;

    public enum State { CONNECTING, RECOVERING, READY, RECOVERY_REQUIRED, CLOSED }
    public enum Settlement { PENDING, AMBIGUOUS, SENT }

    public interface Observer {
        default void onRetired() {}
        default void onPremiumEvent(String text) {}
        default void onHistoryComplete(java.util.List<JSONObject> persisted) {}
        void onState(State state);
        void onMessage(JSONObject message);
        void onSettlement(UUID clientMessageId, Settlement state);
    }

    public static final class Operation {
        private final UUID clientMessageId;
        private final UUID directAuthorityId;
        private final String body;

        public Operation(UUID clientMessageId, UUID directAuthorityId, String body) {
            this.clientMessageId = Objects.requireNonNull(clientMessageId);
            this.directAuthorityId = Objects.requireNonNull(directAuthorityId);
            this.body = Objects.requireNonNull(body);
        }

        public UUID clientMessageId() { return clientMessageId; }
        public UUID directAuthorityId() { return directAuthorityId; }
        public String body() { return body; }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Operation)) return false;
            Operation operation = (Operation) other;
            return clientMessageId.equals(operation.clientMessageId)
                    && directAuthorityId.equals(operation.directAuthorityId) && body.equals(operation.body);
        }

        @Override public int hashCode() {
            return Objects.hash(clientMessageId, directAuthorityId, body);
        }
    }

    /** Host adapter for ForegroundAuthSession.scopedHttpClient(template, user, epoch). */
    @FunctionalInterface
    public interface ScopedClient {
        OkHttpClient forScope(UUID user, UUID epoch);
    }

    private final DirectChatScope.Admission admission;
    private final ScopedClient clients;
    private OkHttpClient http;
    private final HttpUrl base;
    private final SessionRepository sessions;
    private final Executor serial;
    private final Observer observer;
    private final UUID user;
    private final UUID epoch;
    private final UUID conversation;
    private SessionRepository.Subscription scope;
    private final ArrayDeque<JSONObject> buffered = new ArrayDeque<>();
    private final ArrayDeque<String> trialFrames = new ArrayDeque<>();
    private final LinkedHashMap<UUID, JSONObject> history = new LinkedHashMap<>();
    private final java.util.HashSet<UUID> seen = new java.util.HashSet<>();
    private final java.util.Map<UUID, UUID> acknowledged = new java.util.HashMap<>();
    private WebSocket socket;
    com.nexa.chat.feature.messaging.advanced.ChatTools tools;
    boolean servingPremium;
    private long timelineHint;
    private boolean syncingTimeline, syncAgain;
    java.util.function.BiPredicate<UUID,String> currentTimeline = (lineage, visibility) -> false;

    void committedHint() {
        if (!servingPremium || !active(attempt) || state != State.READY) return;
        if (syncingTimeline) { syncAgain = true; return; }
        syncingTimeline = true;
        page(attempt,null,0);
    }

    private void reconcileTimeline(long current, JSONObject frame) throws JSONException {
        if (!Objects.equals(generation, id(frame,"connectionGeneration"))
                || !Objects.equals(subscription, id(frame,"subscriptionId"))
                || !conversation.equals(id(frame,"conversationId"))
                || !(roomCalls == null ? currentTimeline.test(id(frame,"lineage"),frame.getString("visibilityRevision"))
                    : callScope.lineage.equals(id(frame,"lineage")) && Long.toString(callScope.visibility).equals(frame.getString("visibilityRevision")))) return;
        JSONObject payload = frame.getJSONObject("payload");
        long sequence = Long.parseLong(payload.getString("serverSequence"));
        if (sequence <= timelineHint || seen.contains(id(payload,"messageId"))) return;
        GroupIntegration.traceDelivery("direct.timeline.live",id(payload,"messageId"));
        timelineHint = sequence;
        if (state == State.RECOVERING || syncingTimeline) {
            syncAgain = true;
        } else if (state == State.READY) {
            syncingTimeline = true;
            page(current, null, 0);
        }
    }
    private boolean labEcho;
    private String echoedProtocol;
    com.nexa.chat.feature.calling.ConversationCalls roomCalls;
    com.nexa.chat.feature.messaging.advanced.ChatAdmission callScope;
    private boolean callsBound, callReady;
    private final ArrayDeque<String> pendingNotices = new ArrayDeque<>();
    private java.util.function.LongSupplier serverTimeUpperBound;

    private void bindRoom(long ticket) {
        if (roomCalls == null || !"nexa.premium.v1".equals(echoedProtocol)
                || admission == null || !admission.permitsCall(callScope)) return;
        var source = socket;
        callsBound = true;
        roomCalls.connected(callScope, generation, subscription, http, base,
                () -> ticket == attempt && socket == source && state == State.READY
                        && currentScope() && admission.permitsCall(callScope), source::send, serverTimeUpperBound);
    }

    // Premium live frames are metadata only. Resolve content via the scoped history endpoint.
    java.util.function.Consumer<Request.Builder> scopeHistory = ignored -> {};
    private Call request;
    private UUID generation;
    private UUID subscription;
    private DirectRetirementBinding retirement;
    private Operation pending;
    private boolean inFlight;
    private long attempt;
    private State state = State.RECOVERY_REQUIRED;

    public DirectRealtimeClient(ScopedClient clients, HttpUrl base, SessionRepository sessions,
            Executor serial, Observer observer, UUID conversation) {
        this(clients, base, sessions, serial, observer, conversation, null, null);
    }

    DirectRealtimeClient(ScopedClient clients, HttpUrl base, SessionRepository sessions,
            Executor serial, Observer observer, UUID conversation,
            DirectChatScope.Admission admission, Operation unresolved) {
        this.admission = admission;
        pending = unresolved;
        this.clients = Objects.requireNonNull(clients);
        this.base = Objects.requireNonNull(base);
        if (!base.isHttps() || base.query() != null || base.fragment() != null
                || !base.username().isEmpty() || !base.password().isEmpty()) {
            throw new IllegalArgumentException("HTTPS messaging origin required");
        }
        this.sessions = Objects.requireNonNull(sessions);
        this.serial = Objects.requireNonNull(serial);
        this.observer = Objects.requireNonNull(observer);
        this.conversation = Objects.requireNonNull(conversation);
        var snapshot = sessions.currentSnapshot();
        epoch = Objects.requireNonNull(snapshot.getSessionEpoch());
        user = Objects.requireNonNull(snapshot.getCurrentUserId());
        if (!currentScope()) throw new IllegalStateException("Authenticated account required");
        scope = sessions.observe(serial, ignored -> {
            if (!currentScope()) closeScope();
        });
        if (state == State.CLOSED) scope.close();
    }

    public void connect() {
        if (state == State.CLOSED) return;
        if (!currentScope()) {
            closeScope();
            return;
        }
        stopTransport();
        seen.clear();
        long current = attempt;
        change(State.CONNECTING);
        if (!active(current)) return;
        http = Objects.requireNonNull(clients.forScope(user, epoch)).newBuilder()
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE)
                .build();
        if (!active(current)) return;
        var upgrade = request(url("realtime"));
        labEcho = false;
        if (tools != null) upgrade.header("Sec-WebSocket-Protocol", tools.protocol());
        else if (servingPremium || roomCalls != null) upgrade.header("Sec-WebSocket-Protocol", "nexa.premium.v1");
        socket = ForegroundSocket.acquire(user, epoch, conversation, http, upgrade.build(), new Frames(current));
    }

    public boolean send(Operation operation) {
        if (state != State.READY || !currentScope() || inFlight
                || admission != null && !admission.permits(operation)
                || pending != null && !pending.equals(operation)) return false;
        pending = Objects.requireNonNull(operation);
        inFlight = true;
        long current = attempt;
        observer.onSettlement(operation.clientMessageId(), Settlement.PENDING);
        if (!active(current) || !inFlight) return false;
        var payload = object("directAuthorityId", operation.directAuthorityId().toString(),
                "clientMessageId", operation.clientMessageId().toString(), "body", operation.body());
        if (!socket.send(object("type", "message.send", "schemaVersion", 1,
                "conversationId", conversation.toString(), "payload", payload).toString())) {
            recover();
            return false;
        }
        return true;
    }

    private final class Frames extends WebSocketListener {
        private final long current;
        private final java.util.concurrent.atomic.AtomicInteger queued = new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicBoolean overloaded = new java.util.concurrent.atomic.AtomicBoolean();
        private Frames(long current) { this.current = current; }
        private boolean negotiated;

        @Override public void onOpen(WebSocket source, Response response) {
            negotiated = com.nexa.chat.feature.messaging.inbox.PremiumEvents.negotiated(response);
            boolean echo = tools != null && (!tools.acceptsTimelinePage() || negotiated)
                    && response.request().headers("Sec-WebSocket-Protocol")
                            .equals(java.util.Collections.singletonList(tools.protocol()))
                    && response.headers("Sec-WebSocket-Protocol").equals(java.util.Collections.singletonList(tools.protocol()));
            String protocol = echo || negotiated ? response.header("Sec-WebSocket-Protocol") : null;
            serial.execute(() -> {
                if (active(current) && source == socket) {
                    if (servingPremium && !negotiated) { source.cancel(); recover(); return; }
                    if (servingPremium && negotiated) GroupIntegration.traceDelivery("direct.nexa.premium.v1",null);
                    labEcho = echo;
                    echoedProtocol = protocol;
                }
            });
        }

        @Override public void onMessage(WebSocket source, String text) {
            if (overloaded.get()) return;
            if (queued.incrementAndGet() > MAX_CATCH_UP) {
                queued.decrementAndGet();
                if (overloaded.compareAndSet(false, true)) {
                    source.cancel();
                    serial.execute(() -> { if (active(current)) recover(); });
                }
                return;
            }
            serial.execute(() -> {
                try {
                    if (active(current) && socket == source && !overloaded.get()) {
                        var frame = new JSONObject(text);
                        String type = frame.optString("type");
                        if ("message.incoming".equals(type)) {
                            if (negotiated && servingPremium && conversation.equals(
                                    com.nexa.chat.feature.messaging.inbox.IncomingMessages.hint(
                                            com.google.gson.JsonParser.parseString(text).getAsJsonObject(), generation, user))) {
                                if (state == State.RECOVERING) syncAgain = true;
                                else committedHint();
                            }
                            return;
                        }
                        if (negotiated && roomCalls != null && type.startsWith("call.")) {
                            if ("call.incoming".equals(type) && generation != null && callScope != null
                                    && generation.toString().equals(frame.optString("connectionGeneration"))
                                    && callScope.conversation.toString().equals(frame.optString("conversationId"))
                                    && callScope.lineage.toString().equals(frame.optString("authorityId"))) {
                                if (text.length() <= 4096 && pendingNotices.size() < 16) pendingNotices.add(text);
                                else { recover(); return; }
                            }
                            if (callsBound) {
                                if ("call.ready".equals(type)) {
                                    roomCalls.frame(text);
                                    callReady = true;
                                    while (!pendingNotices.isEmpty() && active(current))
                                        roomCalls.frame(pendingNotices.removeFirst());
                                } else if (!"call.incoming".equals(type)) roomCalls.frame(text);
                                else if (callReady && !pendingNotices.isEmpty()) roomCalls.frame(pendingNotices.removeLast());
                            }
                            return;
                        }
                        if (labEcho && tools.acceptsTimelinePage() && ("timeline.page".equals(frame.optString("type"))
                                || "timeline.live".equals(frame.optString("type")))) {
                            if (state == State.READY) tools.event(text);
                            else if (state == State.RECOVERING) {
                                if (text.length() > 65536 || trialFrames.size() >= MAX_CATCH_UP) recover();
                                else trialFrames.addLast(text);
                            }
                        } else if ((servingPremium || roomCalls != null) && negotiated && "timeline.live".equals(frame.optString("type"))) {
                            // Metadata is not message content. Fetch only through the authorized history path.
                            reconcileTimeline(current, frame);
                            return;
                        } else if (!frame.has("type") && frame.has("kind")) {
                            if (labEcho && state == State.READY) tools.event(text);
                            else if (negotiated && state == State.READY) observer.onPremiumEvent(text);
                        } else receive(current, frame);
                    }
                } catch (JSONException | IllegalArgumentException invalid) {
                    recover();
                } finally {
                    queued.decrementAndGet();
                }
            });
        }

        @Override public void onClosing(WebSocket source, int code, String reason) {
            serial.execute(() -> { if (active(current)) { if (code == 1008) closeScope(); else recover(); } });
        }

        @Override public void onFailure(WebSocket source, Throwable failure, Response response) {
            serial.execute(() -> { if (active(current)) recover(); });
        }
    }

    private void receive(long current, JSONObject frame) throws JSONException {
        String type = frame.getString("type");
        if (frame.getInt("schemaVersion") != 1) throw new JSONException("Unsupported frame version");
        if ("connection.ready".equals(type)) {
            if (state != State.CONNECTING || !user.equals(id(frame, "authenticatedUserId"))) {
                throw new JSONException("Unexpected READY");
            }
            generation = id(frame, "connectionGeneration");
            change(State.RECOVERING);
            if (active(current)) subscribe(current);
        } else if ("subscription.retired".equals(type) && (MessagingFeatures.DIRECT_RETIREMENT || tools != null || roomCalls != null) && admission != null) {
            var event = com.google.gson.JsonParser.parseString(frame.toString()).getAsJsonObject();
            if (retirement != null) retirement.receive(event);
        } else if ("message.live".equals(type)) {
            if (!conversation.equals(id(frame, "conversationId"))
                    || !Objects.equals(generation, id(frame, "connectionGeneration"))) return;
            if (state == State.RECOVERING) {
                if (buffered.size() >= MAX_CATCH_UP) recover();
                else buffered.addLast(frame);
            } else if (state == State.READY) {
                deliverLive(frame);
            }
        } else if ("message.ack".equals(type)) {
            var ack = frame.getJSONObject("payload");
            UUID key = id(ack, "clientMessageId");
            UUID messageId = id(ack, "messageId");
            if (!ack.getBoolean("persisted") || !conversation.equals(id(ack, "conversationId"))
                    || !user.equals(id(ack, "senderId"))
                    || Long.parseLong(ack.getString("serverSequence")) <= 0) {
                throw new JSONException("Unexpected acknowledgement");
            }
            GroupIntegration.traceDelivery("direct.persisted.ack",messageId);
            UUID previous = acknowledged.get(key);
            if (messageId.equals(previous)) return;
            if (previous != null || !inFlight || pending == null
                    || !pending.clientMessageId().equals(key)) {
                throw new JSONException("Unexpected acknowledgement");
            }
            if ((!seen.contains(messageId) && seen.size() >= MAX_HISTORY_MESSAGES)
                    || acknowledged.size() >= MAX_HISTORY_MESSAGES) {
                recover();
                return;
            }
            acknowledged.put(key, messageId);
            var message = new JSONObject(ack.toString());
            message.put("body", pending.body());
            pending = null;
            inFlight = false;
            emit(message);
            if (active(current)) observer.onSettlement(key, Settlement.SENT);
        } else if ("sync.error".equals(type)) {
            if (inFlight && pending != null) {
                inFlight = false;
                observer.onSettlement(pending.clientMessageId(), Settlement.AMBIGUOUS);
            }
        } else {
            throw new JSONException("Unexpected frame type");
        }
    }

    private void subscribe(long current) {
        var body = RequestBody.create(object("conversationId", conversation.toString()).toString(), JSON);
        var subscribe = request(url("realtime", "subscriptions"))
                .header("X-Realtime-Connection", generation.toString());
        if ((MessagingFeatures.DIRECT_RETIREMENT || tools != null || roomCalls != null) && admission != null) {
            retirement = new DirectRetirementBinding(admission, generation, conversation, observer::onRetired);
            subscribe.header("X-Nexa-Retirement", "1");
        }
        long started = roomCalls == null ? 0 : android.os.SystemClock.elapsedRealtime();
        execute(current, subscribe.post(body).build(), (response, headers) -> {
            if (!generation.equals(id(response, "connectionGeneration"))) throw new JSONException("Stale subscribe");
            subscription = id(response, "subscriptionId");
            // Bound server time using this authenticated response, including the whole round trip
            // and HTTP Date truncation. A missing Date disables ringing, never messaging.
            var date = headers.getDate("Date");
            serverTimeUpperBound = () -> date == null ? Long.MAX_VALUE
                    : date.getTime() + 1000 + (android.os.SystemClock.elapsedRealtime() - started);
            timelineHint = 0;
            syncingTimeline = syncAgain = false;
            if (retirement != null && !retirement.bind(subscription)) return;
            page(current, null, 0);
        });
    }

    private void page(long current, String cursor, int pages) {
        page(current,cursor,pages,false);
    }

    private void page(long current, String cursor, int pages, boolean beforeSequence) {
        if (pages >= MAX_PAGES) {
            recover();
            return;
        }
        var link = url("api", "v1", "conversations", conversation.toString(), "messages").newBuilder()
                .addQueryParameter("limit", "100");
        if (cursor != null) link.addQueryParameter(beforeSequence ? "beforeSequence" : "cursor", cursor);
        GroupIntegration.traceDelivery("direct.history", null);
        var pageRequest = request(link.build());
        scopeHistory.accept(pageRequest);
        execute(current, pageRequest.build(), (response, headers) -> {
            var items = response.getJSONArray("items");
            for (int index = 0; index < items.length(); index++) {
                var message = items.getJSONObject(index);
                if (!conversation.equals(id(message, "conversationId"))) throw new JSONException("Wrong conversation");
                history.put(id(message, "messageId"), message);
            }
            boolean canonical = response.has("nextBeforeSequence");
            String nextField = canonical ? "nextBeforeSequence" : "nextCursor";
            if (response.isNull(nextField)) {
                var messages = new java.util.ArrayList<>(history.values());
                messages.sort(java.util.Comparator.comparingLong(
                        message -> Long.parseLong(message.optString("serverSequence"))));
                for (var message : messages) {
                    if (!active(current)) return;
                    emit(message);
                    if (!active(current)) return;
                    if (pending != null && !inFlight
                            && pending.clientMessageId().toString().equals(message.optString("clientMessageId"))
                            && user.toString().equals(message.optString("senderId"))
                            && pending.body().equals(message.optString("body"))) {
                        UUID key = pending.clientMessageId();
                        pending = null;
                        observer.onSettlement(key, Settlement.SENT);
                    }
                }
                if (active(current)) observer.onHistoryComplete(java.util.Collections.unmodifiableList(messages));
                history.clear();
                syncingTimeline = false;
                while (!buffered.isEmpty() && active(current) && state == State.RECOVERING) {
                    deliverLive(buffered.removeFirst());
                }
                if (active(current) && state == State.RECOVERING) {
                    if (tools != null && !labEcho) tools.close();
                    change(State.READY);
                    if (active(current)) bindRoom(current);
                    if (labEcho && active(current)) {
                        tools.subscribed(generation, subscription, text -> active(current)
                                && state == State.READY && socket.send(text));
                        if (tools.acceptsTimelinePage()) {
                            for (var row : messages)
                                tools.historyIdentity(id(row,"messageId"), Long.parseLong(row.getString("serverSequence")));
                            while (active(current) && state == State.READY && !trialFrames.isEmpty())
                                tools.event(trialFrames.removeFirst());
                        }
                    }
                }
                if (syncAgain && active(current) && state == State.READY) {
                    syncAgain = false;
                    syncingTimeline = true;
                    page(current, null, 0);
                }
            } else {
                String next = response.getString(nextField);
                if (canonical && (items.length() == 0 || !next.matches("[1-9][0-9]{0,18}")
                        || !next.equals(items.getJSONObject(items.length()-1).getString("serverSequence"))
                        || (cursor != null && Long.parseLong(next) >= Long.parseLong(cursor))))
                    throw new JSONException("Invalid history boundary");
                page(current, next, pages + 1, canonical);
            }
        });
    }

    private void deliverLive(JSONObject frame) throws JSONException {
        if (Objects.equals(subscription, id(frame, "subscriptionId"))) {
            var message = frame.getJSONObject("payload");
            GroupIntegration.traceDelivery("direct.message.live", id(message,"messageId"));
            message.put("conversationId", conversation.toString());
            emit(message);
        }
    }

    private void emit(JSONObject message) throws JSONException {
        UUID id = id(message, "messageId");
        if (seen.contains(id)) return;
        if (seen.size() >= MAX_HISTORY_MESSAGES) {
            recover();
            return;
        }
        seen.add(id);
        observer.onMessage(message);
    }

    @FunctionalInterface
    private interface JsonResult { void accept(JSONObject object, okhttp3.Headers headers) throws JSONException; }

    private void execute(long current, Request httpRequest, JsonResult result) {
        request = http.newCall(httpRequest);
        request.enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException failure) {
                serial.execute(() -> { if (active(current)) recover(); });
            }

            @Override public void onResponse(Call call, Response response) {
                try (response) {
                    if (!response.isSuccessful() || (httpRequest.method().equals("POST") && response.code() != 201)
                            || response.body() == null) {
                        onFailure(call, new IOException("Realtime request rejected"));
                        return;
                    }
                    var body = new JSONObject(response.body().string());
                    var headers = response.headers();
                    serial.execute(() -> {
                        if (!active(current)) return;
                        try {
                            result.accept(body, headers);
                        } catch (JSONException | IllegalArgumentException malformed) {
                            recover();
                        }
                    });
                } catch (IOException | JSONException failed) {
                    onFailure(call, new IOException("Realtime response unavailable", failed));
                }
            }
        });
    }

    private Request.Builder request(HttpUrl url) {
        return new Request.Builder().url(url);
    }

    private HttpUrl url(String... parts) {
        var builder = base.newBuilder().encodedPath("/");
        for (String part : parts) builder.addPathSegment(part);
        return builder.build();
    }

    private boolean currentScope() {
        var current = sessions.currentSnapshot();
        return (admission == null || admission.accepts()) && current.isAuthenticatedIn(epoch)
                && user.equals(current.getCurrentUserId());
    }

    private boolean active(long current) {
        if (state == State.CLOSED || current != attempt) return false;
        if (currentScope()) return true;
        closeScope();
        return false;
    }

    private void recover() {
        if (callsBound) {
            callsBound = false;
            roomCalls.disconnected(true);
        }
        stopTransport();
        change(State.RECOVERY_REQUIRED);
    }

    private void stopTransport() {
        pendingNotices.clear();
        callReady = false;
        attempt++;
        echoedProtocol = null;
        serverTimeUpperBound = null;
        if (callsBound) roomCalls.disconnected(false);
        callsBound = false;
        if (request != null) request.cancel();
        if (socket != null) ForegroundSocket.release(socket);
        http = null;
        request = null;
        socket = null;
        generation = null;
        acknowledged.clear();
        subscription = null;
        retirement = null;
        buffered.clear();
        trialFrames.clear();
        history.clear();
        if (inFlight && pending != null) observer.onSettlement(pending.clientMessageId(), Settlement.AMBIGUOUS);
        inFlight = false;
    }

    private void change(State state) {
        if (this.state == State.CLOSED) return;
        this.state = state;
        observer.onState(state);
    }

    private void closeScope() {
        if (state == State.CLOSED) return;
        pending = null;
        stopTransport();
        seen.clear();
        change(State.CLOSED);
        if (scope != null) scope.close();
    }

    @Override public void close() {
        closeScope();
    }

    private static UUID id(JSONObject object, String name) throws JSONException {
        String value = object.getString(name);
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new JSONException("Invalid UUID");
        return id;
    }

    private static JSONObject object(Object... pairs) {
        try {
            var result = new JSONObject();
            for (int index = 0; index < pairs.length; index += 2) result.put((String) pairs[index], pairs[index + 1]);
            return result;
        } catch (JSONException invalid) {
            throw new IllegalArgumentException("Invalid frame", invalid);
        }
    }
}
