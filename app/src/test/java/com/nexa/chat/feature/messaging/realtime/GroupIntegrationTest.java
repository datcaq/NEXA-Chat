package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import com.google.gson.*;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.util.*;
import java.util.function.Consumer;
import okhttp3.*;
import org.junit.*;

public class GroupIntegrationTest implements GroupPresentation.View {
    final UUID user = UUID.randomUUID(), session = UUID.randomUUID(), group = UUID.randomUUID();
    UUID period = UUID.randomUUID(), generation = UUID.randomUUID(), sub = UUID.randomUUID();
    boolean current = true, allowed;
    int pending, cancelled;
    final Queue<Runnable> ui = new ArrayDeque<>();
    final Queue<Request> requests = new ArrayDeque<>();
    final Queue<Consumer<GroupAuthorityResolver.Reply>> callbacks = new ArrayDeque<>();
    final List<Consumer<String>> sockets = new ArrayList<>();
    final List<String> writes = new ArrayList<>();
    final List<String> rows = new ArrayList<>();
    final GroupsAccountScope account = new GroupsAccountScope(user, UUID.randomUUID(),
            () -> current ? GroupsAccountScope.Access.ACTIVE : GroupsAccountScope.Access.EXPIRED, ui::add);
    final GroupIntegration integration = new GroupIntegration(account, session, HttpUrl.get("https://example.invalid/"),
            (request, callback) -> { requests.add(request); callbacks.add(callback); return () -> cancelled++; },
            ui::add, receive -> {
                sockets.add(receive);
                return new GroupIntegration.Socket() {
                    public boolean send(String text) { return writes.add(text); }
                    public void close() { cancelled++; }
                };
            });
    final GroupHostAdapter host = new GroupHostAdapter(account, group, integration);
    final Consumer<Optional<GroupPresentation>> render = result -> result.ifPresent(p -> p.attach(this));

    public void clear() { rows.clear(); allowed = false; pending = 0; }
    public void replace(List<GroupChatWire.Message> messages, boolean read, boolean send, int count) {
        rows.clear();
        for (var m : messages) rows.add(m.serverSequence);
        allowed = send;
        pending = count;
    }
    @After public void cleanup() { host.invalidate(); account.close(); }
    void flush() { while (!ui.isEmpty()) ui.remove().run(); }
    JsonObject object(Object... fields) {
        var o = new JsonObject();
        for (int i=0;i<fields.length;i+=2) {
            Object v = fields[i+1];
            String key = (String) fields[i];
            if (v instanceof JsonElement) o.add(key,(JsonElement)v);
            else if (v instanceof Integer) o.addProperty(key,(Integer)v);
            else if (v instanceof Boolean) o.addProperty(key,(Boolean)v);
            else o.addProperty(key,v.toString());
        }
        return o;
    }
    JsonObject authority() {
        return object("accountId",user,"conversationId",group,"sessionId",session,"membershipPeriodId",period,
                "membershipGeneration",period,"visibilityRevision","3","eligibilityEpoch","1","status","ACTIVE",
                "role","MEMBER","firstVisibleSequence","4","historyAvailable",true);
    }
    JsonObject row(int n) {
        return object("messageId",new UUID(1,n),"conversationId",group,"senderUserId",user,
                "serverSequence",String.valueOf(n),"createdAt","2026-12-15T00:00:00Z","messageType","TEXT","body","hi");
    }
    JsonObject envelope(String type) {
        return object("type",type,"schemaVersion",1,"conversationId",group,"connectionGeneration",generation,"subscriptionId",sub);
    }
    JsonObject live(int n) {
        var e = envelope("group.message.live"); e.add("payload",row(n)); return e;
    }
    void frame(JsonObject event) { sockets.get(sockets.size()-1).accept(event.toString()); flush(); }
    void reply(int code, JsonObject body) {
        requests.remove(); callbacks.remove().accept(new GroupAuthorityResolver.Reply(code,body)); flush();
    }
    void ready() {
        assertTrue(requests.element().url().encodedPath().endsWith("membership-authority"));
        reply(200,authority());
        assertFalse(allowed);
        frame(object("type","connection.ready","schemaVersion",1,"connectionGeneration",generation,"authenticatedUserId",user));
        assertEquals("1",requests.element().header("X-Nexa-Retirement"));
    }
    void subscribed() {
        reply(201,object("connectionGeneration",generation,"subscriptionId",sub));
        assertTrue(requests.element().url().encodedPath().endsWith("/messages"));
    }
    void history(JsonElement cursor) {
        var items = new JsonArray(); items.add(row(5)); items.add(row(4));
        reply(200,object("items",items,"nextCursor",cursor));
    }
    void start() {
        host.open(render); ready(); subscribed(); history(JsonNull.INSTANCE); reply(200,authority());
        assertTrue(allowed);
    }

    @Test public void concurrentSendAroundRegistrationReconcilesAndAcks() {
        host.open(render); ready(); frame(live(5)); subscribed(); frame(live(6));
        assertFalse(host.sendText("early"));
        history(JsonNull.INSTANCE); assertTrue(rows.isEmpty()); reply(200,authority());
        assertEquals(Arrays.asList("4","5","6"),rows);
        assertTrue(host.sendText("hi"));
        var sent = JsonParser.parseString(writes.get(0)).getAsJsonObject();
        assertEquals(2,sent.get("schemaVersion").getAsInt());
        assertEquals(period.toString(),sent.getAsJsonObject("payload").get("membershipPeriodId").getAsString());
        assertEquals(1,pending);
        frame(object("type","group.message.ack","schemaVersion",1,"conversationId",group,"payload",
                object("clientMessageId",sent.getAsJsonObject("payload").get("clientMessageId"),
                        "messageId",UUID.randomUUID(),"serverSequence","7","persisted",true)));
        assertEquals(0,pending);
    }

    @Test public void queuedOldPeriodCannotSurviveRejoinOrRetireReplacement() {
        start(); assertTrue(host.sendText("old"));
        var old = envelope("subscription.retired");
        old.addProperty("membershipPeriodId",period.toString()); old.addProperty("visibilityRevision","3");
        old.addProperty("code","NOT_FOUND");
        sockets.get(0).accept(live(8).toString());
        host.foreground(render);
        assertTrue(rows.isEmpty()); assertEquals(0,pending);
        period = UUID.randomUUID(); generation = UUID.randomUUID(); sub = UUID.randomUUID();
        ready(); subscribed(); history(JsonNull.INSTANCE); reply(200,authority());
        frame(old); assertTrue(allowed); assertEquals(Arrays.asList("4","5"),rows);
        old.addProperty("connectionGeneration",generation.toString()); old.addProperty("subscriptionId",sub.toString());
        frame(old); assertTrue(allowed);
        old.addProperty("membershipPeriodId",period.toString()); frame(old);
        assertFalse(allowed); assertTrue(rows.isEmpty()); assertFalse(host.sendText("late"));
    }

    @Test public void staleCursorAndChangedAuthoritySuspend() {
        host.open(render); ready(); subscribed(); history(new JsonPrimitive("opaque")); reply(200,authority());
        assertEquals("opaque",requests.element().url().queryParameter("cursor"));
        reply(400,object("code","INVALID_CURSOR"));
        assertTrue(rows.isEmpty()); assertFalse(allowed);
        host.reconnect(render); ready(); subscribed(); history(JsonNull.INSTANCE);
        var changed = authority(); changed.addProperty("visibilityRevision","4"); reply(200,changed);
        assertTrue(rows.isEmpty()); assertFalse(host.sendText("no"));
    }

    @Test public void earlyRetirementBeforeSubscribeReplySuppressesHistory() {
        host.open(render); ready();
        var event = envelope("subscription.retired");
        event.addProperty("membershipPeriodId",period.toString()); event.addProperty("visibilityRevision","3");
        event.addProperty("code","NOT_FOUND"); frame(event);
        reply(201,object("connectionGeneration",generation,"subscriptionId",sub));
        assertTrue(requests.isEmpty()); assertFalse(allowed);
    }

    @Test public void disconnectAndUnavailableRequireFreshAuthority() {
        start(); sockets.get(0).accept(null); flush();
        assertFalse(allowed); assertTrue(rows.isEmpty());
        host.reconnect(render); reply(503,null);
        assertFalse(allowed); assertEquals(1,sockets.size());
        host.foreground(render); reply(404,null); assertFalse(allowed);
    }

    @Test public void conflictingHistoryLiveIdentitySuspendsInsteadOfReplacingVisibleContent() {
        start();
        var conflict = live(5);
        conflict.getAsJsonObject("payload").addProperty("messageId",UUID.randomUUID().toString());
        frame(conflict);
        assertTrue(rows.isEmpty());
        assertFalse(allowed);
    }

    @Test public void freshBindingAcceptsFirstVisibleDeliveryWithoutGuessingRegistrationSequence() {
        host.open(render); ready(); subscribed(); frame(live(4));
        reply(200, object("items",new JsonArray(),"nextCursor",JsonNull.INSTANCE));
        reply(200,authority());
        assertEquals(Collections.singletonList("4"),rows);
        frame(live(4));
        assertEquals(Collections.singletonList("4"),rows);
        frame(live(3));
        assertTrue(rows.isEmpty()); assertFalse(allowed);
    }

    @Test public void logoutCannotDeliverQueuedAuthorityOrNotifyDetachedHost() {
        host.open(result -> fail("detached"));
        requests.remove();
        callbacks.remove().accept(new GroupAuthorityResolver.Reply(200,authority()));
        account.close(); flush();
        assertTrue(sockets.isEmpty());
        assertTrue(cancelled > 0);
    }

    @Test public void periodChangeDuringHistoryRejectsPageAndQueuedLive() {
        host.open(render); ready(); subscribed(); frame(live(6));
        history(JsonNull.INSTANCE);
        period = UUID.randomUUID();
        reply(200,authority());
        assertTrue(rows.isEmpty()); assertFalse(allowed);
        assertFalse(host.sendTextRest("stale"));
    }

    @Test public void restUsesCurrentPeriodAndLateReceiptCannotSettleReplacement() throws Exception {
        start();
        assertTrue(host.sendTextRest("one"));
        var bytes = new okio.Buffer();
        requests.element().body().writeTo(bytes);
        var payload = JsonParser.parseString(bytes.readUtf8()).getAsJsonObject();
        assertEquals(period.toString(),payload.get("membershipPeriodId").getAsString());
        var ack = object("messageId",UUID.randomUUID(),"clientMessageId",payload.get("clientMessageId"),
                "persisted",true,"serverSequence","6");
        reply(201,ack);
        assertEquals(0,pending);
        assertTrue(host.sendTextRest("two"));
        requests.remove();
        var old = callbacks.remove();
        host.foreground(render);
        period = UUID.randomUUID(); generation = UUID.randomUUID(); sub = UUID.randomUUID();
        ready(); subscribed(); history(JsonNull.INSTANCE); reply(200,authority());
        assertTrue(host.sendTextRest("new"));
        old.accept(new GroupAuthorityResolver.Reply(503,null)); flush();
        assertTrue(allowed); assertEquals(1,pending);
        reply(503,null);
        assertFalse(allowed); assertTrue(rows.isEmpty());
    }

    @Test public void socketOpenFailureDeniesWithoutLeavingPendingHost() {
        var results = new ArrayList<Optional<GroupPresentation>>();
        var failed = new GroupIntegration(account, session, HttpUrl.get("https://example.invalid/"),
                (request, callback) -> { requests.add(request); callbacks.add(callback); return () -> cancelled++; },
                ui::add, receive -> { throw new IllegalStateException("unavailable"); });
        var other = new GroupHostAdapter(account, group, failed);
        try {
            other.open(results::add);
            reply(200,authority());
            assertEquals(Collections.singletonList(Optional.empty()),results);
            assertEquals(1,cancelled);
        } finally { other.invalidate(); }
    }

    @Test public void zeroRevisionCannotStartSocketButEligibilityZeroIsValid() {
        host.open(render);
        var invalid = authority();
        invalid.addProperty("visibilityRevision","0");
        reply(200,invalid);
        assertTrue(sockets.isEmpty());
        host.foreground(render);
        var eligible = authority();
        eligible.addProperty("eligibilityEpoch","0");
        reply(200,eligible);
        assertEquals(1,sockets.size());
    }

    @Test public void noPresentationBeforeFinalCursorAndBufferedLiveValidation() {
        var results = new ArrayList<Optional<GroupPresentation>>();
        host.open(results::add);
        ready(); subscribed(); history(new JsonPrimitive("page2")); reply(200,authority());
        assertTrue(results.isEmpty());
        frame(live(3));
        reply(200,object("items",new JsonArray(),"nextCursor",JsonNull.INSTANCE));
        reply(200,authority());
        assertEquals(Collections.singletonList(Optional.empty()),results);
        assertFalse(host.sendText("stale"));
    }

    @Test public void lateRetirementDuringPaginationStopsOutstandingRead() {
        var results = new ArrayList<Optional<GroupPresentation>>();
        host.open(results::add);
        ready(); subscribed(); history(new JsonPrimitive("page2")); reply(200,authority());
        var event = envelope("subscription.retired");
        event.addProperty("code","NOT_FOUND");
        event.addProperty("membershipPeriodId",period.toString());
        event.addProperty("visibilityRevision","3");
        frame(event);
        assertTrue(cancelled >= 2);
        assertEquals(Collections.singletonList(Optional.empty()),results);
        history(JsonNull.INSTANCE);
        assertTrue(requests.isEmpty());
        assertFalse(allowed);
    }

    @Test public void accountLossCancelsQueuedPage() {
        host.open(render); ready(); subscribed();
        current = false; history(JsonNull.INSTANCE);
        assertTrue(rows.isEmpty()); assertFalse(allowed); assertTrue(cancelled > 0);
    }
}