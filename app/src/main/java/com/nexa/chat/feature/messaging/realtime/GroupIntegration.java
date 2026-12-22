package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.messaging.realtime.GroupAuthorityResolver.HistoryFailure;
import static com.nexa.chat.feature.messaging.realtime.GroupChatWire.*;
import static com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendStatus.*;
import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendStatus;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.inbox.ReadCursorClient;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.*;
import okhttp3.*;

/** One foreground host, one exclusive socket lease. All reducer transitions run on UI. */
final class GroupIntegration implements GroupHostAdapter.Resolver {
    // Opt-in debug evidence. No message bodies, raw identifiers, credentials or user metadata.
    static void traceDelivery(String event, UUID messageId) {
        if (!com.nexa.chat.BuildConfig.DEBUG) return;
        try {
            if (!android.util.Log.isLoggable("NexaG14", android.util.Log.DEBUG)) return;
            if (messageId == null) {
                android.util.Log.d("NexaG14", event);
                return;
            }
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(
                    messageId.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            android.util.Log.d("NexaG14", event + " sha256=" + okio.ByteString.of(digest).hex());
        } catch (java.security.NoSuchAlgorithmException | RuntimeException ignored) {
            // Diagnostics must never interrupt ACK settlement or trigger a history retry.
        }
    }

    interface Socket {
        boolean send(String text);
        void close();
        default boolean labEcho() { return false; }
        default boolean premium() { return false; }
    }
    interface Dial { Socket open(Consumer<String> receive); }

    interface ScopedDial extends Dial {
        Socket open(Consumer<String> receive, String protocol);
        default Socket open(Consumer<String> receive) { return open(receive, null); }
    }

    // TV1 must supply the verified server session and exclusive socket lease.
    static GroupIntegration scoped(GroupsAccountScope owner, UUID session, ForegroundAuthSession auth,
                                   OkHttpClient template, HttpUrl origin, Executor ui) {
        var client = auth.scopedHttpClient(template, owner.userId(), owner.epoch()).newBuilder()
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build();
        return new GroupIntegration(owner, session, origin, GroupAuthorityResolver.scoped(client), ui, (ScopedDial) (receive, protocol) -> {
            var upgrade = new Request.Builder().url(origin.newBuilder().encodedPath("/realtime").build());
            if (protocol != null) upgrade.header("Sec-WebSocket-Protocol", protocol);
            var request = upgrade.build();
            var echo = new java.util.concurrent.atomic.AtomicBoolean();
            var negotiated = new java.util.concurrent.atomic.AtomicBoolean();
            WebSocket socket = ForegroundSocket.acquire(owner.userId(), owner.epoch(), null, client, request, new WebSocketListener() {
                @Override public void onOpen(WebSocket ws, Response response) {
                    echo.set(protocol != null && response.request().headers("Sec-WebSocket-Protocol")
                            .equals(Collections.singletonList(protocol))
                            && response.headers("Sec-WebSocket-Protocol")
                            .equals(Collections.singletonList(protocol)));
                    negotiated.set(com.nexa.chat.feature.messaging.inbox.PremiumEvents.negotiated(response));
                    if (negotiated.get()) traceDelivery("group.nexa.premium.v1",null);
                }
                @Override public void onMessage(WebSocket ws, String text) { receive.accept(text); }
                @Override public void onClosing(WebSocket ws, int code, String reason) { receive.accept(null); }
                @Override public void onFailure(WebSocket ws, Throwable failure, Response response) { receive.accept(null); }
            });
            return new Socket() {
                public boolean send(String text) { return socket.send(text); }
                public boolean labEcho() { return echo.get(); }
                public boolean premium() { return negotiated.get(); }
                public void close() { ForegroundSocket.release(socket); }
            };
        });
    }

    private final GroupsAccountScope owner;
    private final HttpUrl origin;
    private final GroupAuthorityResolver resolver;
    private final GroupAuthorityResolver.Transport http;
    private final Executor ui;
    private final Dial dial;
    private Run current;
    ReadCursorClient reader;

    GroupIntegration(GroupsAccountScope owner, UUID session, HttpUrl origin,
                     GroupAuthorityResolver.Transport http, Executor ui, Dial dial) {
        this.owner = owner;
        this.origin = origin;
        this.http = http;
        this.ui = ui;
        this.dial = dial;
        resolver = new GroupAuthorityResolver(owner, session, origin, http, ui, ignored -> {});
    }

    @Override public void resolve(GroupsAccountScope scope, UUID group, GroupHostAdapter.Reason reason,
                                  GroupHostAdapter.Request request) {
        stop();
        if (scope != owner || !owner.hasAccess()) { request.deny(); return; }
        var run = new Run(group, request, null, null);
        current = run;
        request.onCancel(run::end);
        run.begin();
    }

    @Override public void stop() { if (current != null) current.end(); }

    UUID period() {
        Run run = current;
        return run != null && run.admitted() ? run.authority.period : null;
    }

    boolean send(String text, UUID key, boolean rest, Consumer<SendStatus> notify) {
        Run run = current;
        if (run == null || !run.canSend(text)) return false;
        var operation = run.link.beginSend(key);
        if (operation == null || !run.admitted()) return false;
        run.outcomes.put(key, notify);
        try {
            if (rest) {
                var request = run.authority.rest(origin, key, text);
                run.rest.put(key, () -> {});
                Runnable cancel = http.execute(request, reply -> ui.execute(() -> {
                    if (!run.admitted() || run.rest.remove(key) == null) return;
                    if (reply == null || (reply.status != 200 && reply.status != 201)) {
                        run.fail(key, reply != null && reply.sendRejected ? SERVER_REJECTED : OUTCOME_UNKNOWN);
                        return;
                    }
                    try {
                        run.settle(key, operation, run.authority.receipt(key, reply.body));
                    } catch (RuntimeException invalid) { run.fail(key, OUTCOME_UNKNOWN); }
                }));
                if (run.rest.containsKey(key)) run.rest.put(key, cancel);
            } else {
                var frame = run.authority.v2(key, text, run.generation, run.id);
                run.pending.put(key, operation);
                if (!run.socket.send(frame.toString())) {
                    run.outcomes.remove(key);
                    run.end();
                    return false;
                }
            }
        } catch (RuntimeException unavailable) {
            run.outcomes.remove(key);
            run.end();
            return false;
        }
        if (run.admitted() && run.outcomes.containsKey(key)) notify.accept(DISPATCHED_UNCONFIRMED);
        return true;
    }

    private final class Run {
        final UUID group;
        long timelineHint;
        final Map<Long, UUID> persisted = new TreeMap<>();
        final GroupHostAdapter.Request request;
        final Delivery delivery;
        final Map<UUID,GroupMembership.Pending> pending = new HashMap<>();
        final Map<UUID,Consumer<SendStatus>> outcomes = new HashMap<>();
        final Map<UUID,Runnable> rest = new HashMap<>();
        final Queue<String> buffered = new ArrayDeque<>();
        GroupCandidateWire authority;
        GroupConversation.Link link;
        GroupMembership.Subscription ticket;
        GroupSubscriptionCycle.Binding binding;
        UUID generation, id;
        Socket socket;
        Runnable cancel;
        boolean loading = true, refreshing, refreshAgain;
        int bufferedBytes;

        // Non-null only on the single fresh attempt after a rejected continuation.
        final UUID previousGeneration, previousSubscription;
        private Object pageToken;

        Run(UUID group, GroupHostAdapter.Request request, UUID previousGeneration, UUID previousSubscription) {
            this.previousGeneration = previousGeneration;
            this.previousSubscription = previousSubscription;
            this.group = group;
            this.request = request;
            delivery = new Delivery(group, this::active);
        }

        void begin() {
            try { cancel = resolver.read(group, this::open); }
            catch (RuntimeException unavailable) { end(); }
        }

        boolean admitted() {
            return active() && !loading && ticket != null && binding.matches(authority, generation, id)
                    && link.current();
        }

        void settle(UUID key, GroupMembership.Pending operation, Ack ack) {
            if (!admitted()) return;
            if (!link.ack(operation, ack)) { fail(key, OUTCOME_UNKNOWN); return; }
            if (!admitted()) return;
            pending.remove(key);
            var listener = outcomes.remove(key);
            traceDelivery("persisted.ack", ack.messageId);
            if (listener != null) listener.accept(PERSISTED_ACK);
            refreshHistory();
        }

        // ACK has no authoritative body and the server need not echo LIVE to the sender.
        // Keep the admitted socket and pending sends. Coalesce bursts into one trailing read.
        void refreshHistory() {
            if (!admitted()) return;
            if (refreshing) { refreshAgain = true; return; }
            refreshing = true;
            var first = link.first(50, null);
            if (first == null) { end(); return; }
            page(first);
        }

        void fail(UUID key, SendStatus status) {
            if (current != this) return;
            release(RETIRED_OR_CANCELLED, key, status);
            request.deny();
        }

        boolean canSend(String text) {
            return admitted() && text != null && text.indexOf('\0') < 0
                    && !text.codePoints().allMatch(Character::isWhitespace);
        }

        boolean active() {
            if (current != this) return false;
            if (!owner.hasAccess()) { end(); return false; }
            return true;
        }

        void end() {
            if (current != this) return;
            release(RETIRED_OR_CANCELLED);
            request.deny();
        }

        private void release() { release(RETIRED_OR_CANCELLED); }

        private void release(SendStatus status) { release(status, null, null); }

        private void release(SendStatus status, UUID failed, SendStatus failure) {
            current = null;
            if (reader != null) reader.releaseGroupTransport();
            persisted.clear();
            pageToken = null;
            pending.clear();
            for (var abort : rest.values()) abort.run();
            rest.clear();
            buffered.clear();
            delivery.clear();
            if (socket != null) socket.close();
            if (cancel != null) cancel.run();
            if (link != null) link.suspend();
            for (var entry : outcomes.entrySet()) {
                if (current != null || !owner.hasAccess()) break;
                entry.getValue().accept(entry.getKey().equals(failed) ? failure : status);
            }
            outcomes.clear();
        }

        void open(GroupCandidateWire snapshot) {
            if (!active()) return;
            if (snapshot == null || snapshot.firstVisible == null) { end(); return; }
            authority = snapshot;
            if (reader != null && reader.active() && !reader.matchesGroup(group, authority.period,
                    Long.toString(authority.revision))) {
                reader.close();
                end();
                return;
            }
            try {
                Consumer<String> inbound = text -> ui.execute(() -> receive(text));
                var tools = reader == null ? null : reader.tools();
                if (tools != null && (!authority.period.equals(tools.actions().admission().lineage)
                        || authority.revision != tools.actions().admission().visibility)) {
                    reader.close();
                    tools = null;
                }
                String protocol = tools != null ? tools.protocol()
                        : reader != null && reader.premiumSocket() ? "nexa.premium.v1" : null;
                Socket opened = protocol != null && dial instanceof ScopedDial
                        ? ((ScopedDial) dial).open(inbound, protocol) : dial.open(inbound);
                if (opened == null) end();
                else if (!active()) opened.close();
                else socket = opened;
            } catch (RuntimeException failed) { end(); }
        }

        void interrupted() {
            release(OUTCOME_UNKNOWN);
            request.deny();
        }

        void receive(String text) {
            if (!active()) return;
            if (text == null || text.length() > 65536) { interrupted(); return; }
            try {
                var frame = JsonParser.parseString(text).getAsJsonObject();
                if (frame.has("type") && "message.incoming".equals(string(frame,"type"))) {
                    if (socket != null && socket.premium() && group.equals(
                            com.nexa.chat.feature.messaging.inbox.IncomingMessages.hint(frame,generation,owner.userId()))) {
                        if (binding == null || loading) { queue(text); return; }
                        if (admitted() && authority.history == GroupMembership.HistoryState.AVAILABLE) refreshHistory();
                    }
                    return;
                }
                if (frame.has("type") && ("timeline.page".equals(string(frame, "type"))
                        || "timeline.live".equals(string(frame, "type")))
                        && socket != null && socket.labEcho() && socket.premium()
                        && reader != null && reader.tools() != null && reader.tools().acceptsTimelinePage()) {
                    if (loading) queue(text);
                    else if (admitted()) reader.tools().event(text);
                    return;
                }
                if (socket != null && socket.premium() && frame.has("type") && "timeline.live".equals(string(frame,"type"))) {
                    // A hint never supplies content or advances the read cursor. Reuse the fenced
                    // history path, including its fresh authority check before redraw.
                    if (generation == null || !frame.has("lineage") || !generation.equals(uuid(frame,"connectionGeneration"))
                            || !group.equals(uuid(frame,"conversationId"))
                            || !authority.period.equals(uuid(frame,"lineage"))
                            || !Long.toString(authority.revision).equals(string(frame,"visibilityRevision"))) return;
                    if (binding == null || loading) { queue(text); return; }
                    if (!admitted() || !id.equals(uuid(frame,"subscriptionId")) || authority.history != GroupMembership.HistoryState.AVAILABLE) return;
                    var payload = frame.getAsJsonObject("payload");
                    uuid(payload,"messageId");
                    long sequence = Long.parseLong(string(payload,"serverSequence"));
                    if (sequence > timelineHint) {
                        traceDelivery("group.timeline.live",uuid(payload,"messageId"));
                        timelineHint = sequence;
                        refreshHistory();
                    }
                    return;
                }
                if (!frame.has("type") && frame.has("kind")) {
                    if (socket != null && socket.labEcho() && admitted() && reader != null && reader.tools() != null)
                        reader.tools().event(text);
                    else if (socket != null && socket.premium() && admitted() && reader != null)
                        reader.event(text, true);
                    return;
                }
                String type = string(frame, "type");
                if ("subscription.closed".equals(type)) {
                    if (delivery.subscriptionClosed(generation, text)) end();
                    return;
                }
                if (!"1".equals(frame.get("schemaVersion").toString())) { end(); return; }
                if ("connection.ready".equals(type)) {
                    if (generation != null || !authority.account.equals(uuid(frame,"authenticatedUserId"))) {
                        end(); return;
                    }
                    generation = uuid(frame,"connectionGeneration");
                    if (generation.equals(previousGeneration)) { end(); return; }
                    delivery.bindGeneration(generation);
                    var cycle = new GroupSubscriptionCycle(authority, generation, this::active, this::end);
                    var attempt = cycle.start(origin);
                    cancel = http.execute(attempt.request, reply -> ui.execute(() -> {
                        if (!active()) return;
                        if (reply == null) { end(); return; }
                        binding = attempt.complete(reply.status, reply.body);
                        if (binding == null) return;
                        id = uuid(reply.body,"subscriptionId");
                        if (id.equals(previousSubscription) || !delivery.bindSubscription(generation, id)) {
                            end();
                            return;
                        }
                        int count = buffered.size();
                        while (active() && count-- > 0) receive(dequeue());
                        if (active()) page(null);
                    }));
                } else if ("sync.error".equals(type)) {
                    // sync.error has no operation ID.
                    interrupted();
                } else if ("group.message.ack".equals(type)) {
                    UUID key = uuid(frame.getAsJsonObject("payload"), "clientMessageId");
                    var op = pending.get(key);
                    if (op == null || !admitted() || !group.equals(uuid(frame, "conversationId"))
                            || (frame.has("connectionGeneration") && !generation.equals(uuid(frame, "connectionGeneration")))
                            || (frame.has("subscriptionId") && !id.equals(uuid(frame, "subscriptionId")))) return;
                    settle(key, op, delivery.ack(generation, text, key));
                } else if ("subscription.retired".equals(type) || "group.message.live".equals(type)) {
                    if (generation == null || !generation.equals(uuid(frame,"connectionGeneration"))
                            || !group.equals(uuid(frame,"conversationId"))) return;
                    if (binding == null) { queue(text); return; }
                    if (!binding.matches(authority, generation, uuid(frame,"subscriptionId"))) return;
                    if ("subscription.retired".equals(type)) {
                        // Disconnect synchronously clears the old reader and all queued deliveries.
                        Runnable refresh = reader == null ? null : reader.retirementRefresh();
                        if (binding.retired(frame) && refresh != null) refresh.run();
                        return;
                    }
                    if (loading) { queue(text); return; }
                    var row = delivery.live(generation, text);
                    if (row != null && !link.live(ticket, row)) end();
                    else if (row != null && reader != null && admitted()) {
                        traceDelivery("group.message.live", row.messageId);
                        reader.unreadInvalidation().run();
                        if (reader.active()) refreshHistory();
                    }
                }
            } catch (IOException | RuntimeException malformed) { if (current == this) interrupted(); }
        }

        void queue(String text) {
            if (buffered.size() >= 128 || bufferedBytes + text.length() * 2 > 2097152) { end(); return; }
            buffered.add(text);
            bufferedBytes += text.length() * 2;
        }

        String dequeue() {
            String text = buffered.remove();
            bufferedBytes -= text.length() * 2;
            return text;
        }

        void page(GroupMembership.Page cursor) {
            traceDelivery("group.history", null);
            var get = historyRequest(origin, group, cursor == null ? null : cursor.cursor, 50);
            Object expected = new Object();
            pageToken = expected;
            try {
                cancel = http.execute(get, reply -> ui.execute(() -> pageResult(cursor, expected, reply)));
            } catch (RuntimeException unavailable) {
                if (active() && pageToken == expected) historyFailed(cursor, HistoryFailure.TRANSPORT);
            }
        }

        void pageResult(GroupMembership.Page cursor, Object expected, GroupAuthorityResolver.Reply reply) {
            if (!active() || pageToken != expected) return;
            pageToken = null;
            if (!binding.matches(authority, generation, id)) { end(); return; }
            if (reply == null || reply.status != 200) {
                historyFailed(cursor, reply == null ? HistoryFailure.TRANSPORT : reply.failure);
                return;
            }
            try {
                var history = History.parse(group, reply.body.toString());
                cancel = resolver.read(group, fresh -> reconcile(cursor, history, fresh));
            } catch (IOException | RuntimeException malformed) { end(); }
        }

        void historyFailed(GroupMembership.Page cursor, HistoryFailure failure) {
            switch (failure) {
                case INVALID_CURSOR:
                    if (loading && cursor != null && cursor.cursor != null && previousGeneration == null
                            && link.failed(cursor, GroupMembership.Failure.INVALID_CURSOR)) {
                        // Fence old callbacks before cancellation. Retain only the host request.
                        release();
                        var retry = new Run(group, request, generation, id);
                        if (!request.restart(retry::end)) { request.deny(); return; }
                        current = retry;
                        retry.begin();
                        return;
                    }
                    break;
                case NOT_FOUND:
                    // Concealed denial retires local access, without inferring why.
                    if (link != null) link.failed(cursor, GroupMembership.Failure.CONCEALED);
                    break;
                case HISTORY_UNAVAILABLE:
                    if (link != null) link.failed(cursor, GroupMembership.Failure.LEGACY_HISTORY);
                    // No approved live-only admission. Discard even previously staged pages.
                    break;
                case AUTHORITY_UNAVAILABLE:
                case TRANSPORT:
                case UNKNOWN:
                    // Suspend the local attempt. Never record membership loss or retry in a loop.
                    if (link != null) link.disconnected();
                    break;
            }
            end();
        }

        void reconcile(GroupMembership.Page cursor, History history, GroupCandidateWire fresh) {
            if (!active()) return;
            if (fresh == null || !authority.role.equals(fresh.role) || !authority.period.equals(fresh.period) || authority.revision != fresh.revision
                    || authority.eligibility != fresh.eligibility || !authority.firstVisible.equals(fresh.firstVisible)
                    || !binding.matches(authority, generation, id)) { end(); return; }
            if (cursor == null) {
                link = request.stage(authority.history, GroupMembership.Messaging.ALLOWED, authority.firstVisible, null);
                if (link == null || !active()) { end(); return; }
                cursor = link.first(50, null);
            }
            if (!link.stageHistory(cursor, history)) { end(); return; }
            if (!active()) return;
            if (reader != null && reader.active()) {
                for (var item : history.items) {
                    if (persisted.put(Long.parseLong(item.serverSequence), item.messageId) != null)
                        reader.close();
                }
            }
            var next = link.next();
            if (next != null) { page(next); return; }
            if (refreshing) {
                if (!admitted()) { end(); return; }
                if (reader != null && reader.active()) {
                    reader.refreshGroupHistory(group, authority.period, Long.toString(authority.revision), persisted);
                    var tools = reader.tools();
                    if (tools != null && tools.acceptsTimelinePage())
                        persisted.forEach((seq, mid) -> tools.historyIdentity(mid, seq));
                }
                persisted.clear();
                // Re-observe actual visible bubbles only after a complete, verified history.
                link.redrawHistory();
                refreshing = false;
                if (refreshAgain) {
                    refreshAgain = false;
                    refreshHistory();
                }
                return;
            }
            ticket = link.serverBinding(id);
            if (ticket == null) { end(); return; }
            loading = false;
            if (reader != null && admitted()) {
                if (reader.premiumSocket()) {
                    if (socket == null || !socket.premium()) { end(); return; }
                    reader.onTypedCommit(this::refreshHistory);
                    reader.negotiatedServing();
                }
                reader.unreadInvalidation().run();
                reader.history(group, authority.period, Long.toString(authority.revision), persisted);
                if (reader.tools() != null) {
                    if (socket.labEcho() && (!reader.tools().acceptsTimelinePage() || socket.premium())) {
                        var tools = reader.tools();
                        tools.subscribed(generation, id, text -> admitted() && socket.send(text));
                        if (tools.acceptsTimelinePage()) persisted.forEach((seq, mid) -> tools.historyIdentity(mid, seq));
                    } else reader.tools().close();
                }
                persisted.clear();
            }
            while (active() && !buffered.isEmpty()) receive(dequeue());
            if (active() && !request.publish()) end();
        }
    }
}
