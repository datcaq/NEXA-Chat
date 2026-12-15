package com.nexa.chat.feature.messaging.realtime;

import static com.nexa.chat.feature.messaging.realtime.GroupChatWire.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.*;
import okhttp3.*;

/** One foreground host, one exclusive socket lease. All reducer transitions run on UI. */
final class GroupIntegration implements GroupHostAdapter.Resolver {
    interface Socket {
        boolean send(String text);
        void close();
    }
    interface Dial { Socket open(Consumer<String> receive); }

    // TV1 must supply the verified server session and exclusive socket lease.
    static GroupIntegration scoped(GroupsAccountScope owner, UUID session, ForegroundAuthSession auth,
                                   OkHttpClient template, HttpUrl origin, Executor ui) {
        var client = auth.scopedHttpClient(template, owner.userId(), owner.epoch()).newBuilder()
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build();
        return new GroupIntegration(owner, session, origin, GroupAuthorityResolver.scoped(client), ui, receive -> {
            var request = new Request.Builder().url(origin.newBuilder().encodedPath("/realtime").build()).build();
            WebSocket socket = client.newWebSocket(request, new WebSocketListener() {
                @Override public void onMessage(WebSocket ws, String text) { receive.accept(text); }
                @Override public void onClosing(WebSocket ws, int code, String reason) { receive.accept(null); }
                @Override public void onFailure(WebSocket ws, Throwable failure, Response response) { receive.accept(null); }
            });
            return new Socket() {
                public boolean send(String text) { return socket.send(text); }
                public void close() { socket.cancel(); }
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
        var run = new Run(group, request);
        current = run;
        request.onCancel(run::end);
        run.cancel = resolver.read(group, run::open);
    }

    @Override public void stop() { if (current != null) current.end(); }

    boolean send(String text) {
        Run run = current;
        if (run == null || !run.active() || run.ticket == null || run.loading) return false;
        UUID key = UUID.randomUUID();
        var frame = run.authority.v2(key, text, run.generation, run.id);
        var op = run.link.beginSend(key);
        if (op == null || !run.active()) return false;
        run.pending.put(key, op);
        if (run.socket.send(frame.toString())) return true;
        run.end();
        return false;
    }

    boolean sendRest(String text) {
        Run run = current;
        if (run == null || !run.active() || run.ticket == null || run.loading) return false;
        UUID key = UUID.randomUUID();
        var request = run.authority.rest(origin, key, text);
        var operation = run.link.beginSend(key);
        if (operation == null || !run.active()) return false;
        run.rest.put(key, () -> {});
        var cancel = http.execute(request, reply -> ui.execute(() -> {
            if (!run.active() || run.rest.remove(key) == null) return;
            if (reply == null || (reply.status != 200 && reply.status != 201)) { run.end(); return; }
            try {
                if (!run.link.ack(operation, run.authority.receipt(key, reply.body))) run.end();
            } catch (RuntimeException invalid) { run.end(); }
        }));
        if (run.rest.containsKey(key)) run.rest.put(key, cancel);
        return true;
    }

    private final class Run {
        final UUID group;
        final GroupHostAdapter.Request request;
        final Delivery delivery;
        final Map<UUID,GroupMembership.Pending> pending = new HashMap<>();
        final Map<UUID,Runnable> rest = new HashMap<>();
        final Queue<String> buffered = new ArrayDeque<>();
        GroupCandidateWire authority;
        GroupConversation.Link link;
        GroupMembership.Subscription ticket;
        GroupSubscriptionCycle.Binding binding;
        UUID generation, id;
        Socket socket;
        Runnable cancel;
        boolean loading = true;
        int bufferedBytes;

        Run(UUID group, GroupHostAdapter.Request request) {
            this.group = group;
            this.request = request;
            delivery = new Delivery(group, this::active);
        }

        boolean active() {
            if (current != this) return false;
            if (!owner.hasAccess()) { end(); return false; }
            return true;
        }

        void end() {
            if (current != this) return;
            current = null;
            pending.clear();
            for (var abort : rest.values()) abort.run();
            rest.clear();
            buffered.clear();
            delivery.clear();
            if (socket != null) socket.close();
            if (cancel != null) cancel.run();
            if (link != null) link.suspend();
            request.deny();
        }

        void open(GroupCandidateWire snapshot) {
            if (!active()) return;
            if (snapshot == null || snapshot.firstVisible == null) { end(); return; }
            authority = snapshot;
            try {
                Socket opened = dial.open(text -> ui.execute(() -> receive(text)));
                if (opened == null) end();
                else if (!active()) opened.close();
                else socket = opened;
            } catch (RuntimeException failed) { end(); }
        }

        void receive(String text) {
            if (!active()) return;
            if (text == null || text.length() > 65536) { end(); return; }
            try {
                var frame = JsonParser.parseString(text).getAsJsonObject();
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
                    delivery.bindGeneration(generation);
                    var cycle = new GroupSubscriptionCycle(authority, generation, this::active, this::end);
                    var attempt = cycle.start(origin);
                    cancel = http.execute(attempt.request, reply -> ui.execute(() -> {
                        if (!active()) return;
                        if (reply == null) { end(); return; }
                        binding = attempt.complete(reply.status, reply.body);
                        if (binding == null) return;
                        id = uuid(reply.body,"subscriptionId");
                        delivery.bindSubscription(generation, id);
                        int count = buffered.size();
                        while (active() && count-- > 0) receive(dequeue());
                        if (active()) page(null);
                    }));
                } else if ("sync.error".equals(type)) {
                    end();
                } else if ("group.message.ack".equals(type)) {
                    UUID key = uuid(frame.getAsJsonObject("payload"), "clientMessageId");
                    var op = pending.get(key);
                    if (op != null && link.ack(op, delivery.ack(generation, text, key))) pending.remove(key);
                } else if ("subscription.retired".equals(type) || "group.message.live".equals(type)) {
                    if (generation == null || !generation.equals(uuid(frame,"connectionGeneration"))
                            || !group.equals(uuid(frame,"conversationId"))) return;
                    if (binding == null) { queue(text); return; }
                    if (!binding.matches(authority, generation, uuid(frame,"subscriptionId"))) return;
                    if ("subscription.retired".equals(type)) { binding.retired(frame); return; }
                    if (loading) { queue(text); return; }
                    var row = delivery.live(generation, text);
                    if (row != null && !link.live(ticket, row)) end();
                }
            } catch (IOException | RuntimeException malformed) { end(); }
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
            var get = historyRequest(origin, group, cursor == null ? null : cursor.cursor, 50);
            cancel = http.execute(get, reply -> ui.execute(() -> {
                if (!active()) return;
                if (reply == null || reply.status != 200) { end(); return; }
                try {
                    var history = History.parse(group, reply.body.toString());
                    cancel = resolver.read(group, fresh -> reconcile(cursor, history, fresh));
                } catch (IOException | RuntimeException malformed) { end(); }
            }));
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
            if (!link.history(cursor, history)) { end(); return; }
            if (!active()) return;
            var next = link.next();
            if (next != null) { page(next); return; }
            ticket = link.serverBinding(id);
            if (ticket == null) { end(); return; }
            loading = false;
            while (active() && !buffered.isEmpty()) receive(dequeue());
            if (active() && !request.publish()) end();
        }
    }
}