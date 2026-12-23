package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import static com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendStatus.*;
import com.google.gson.*;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.util.*;
import java.util.function.Consumer;
import okhttp3.*;
import org.junit.*;

public class GroupIntegrationTest implements GroupPresentation.View {
    final UUID user = UUID.randomUUID(), session = UUID.randomUUID(), group = UUID.randomUUID();
    UUID period = UUID.randomUUID(), generation = UUID.randomUUID(), sub = UUID.randomUUID();
    boolean current = true, allowed, rejectDispatch, echo;
    String offered;
    int pending, cancelled;
    final Queue<Runnable> ui = new java.util.concurrent.ConcurrentLinkedQueue<>();
    final Queue<Request> requests = new ArrayDeque<>();
    final Queue<Consumer<GroupAuthorityResolver.Reply>> callbacks = new ArrayDeque<>();
    final List<Consumer<String>> sockets = new ArrayList<>();
    final List<String> writes = new ArrayList<>();
    final List<String> rows = new ArrayList<>();
    final GroupsAccountScope account = new GroupsAccountScope(user, UUID.randomUUID(),
            () -> current ? GroupsAccountScope.Access.ACTIVE : GroupsAccountScope.Access.EXPIRED, ui::add);
    final GroupIntegration integration = new GroupIntegration(account, session, HttpUrl.get("https://example.invalid/"),
            (request, callback) -> {
                if (rejectDispatch) throw new java.util.concurrent.RejectedExecutionException();
                requests.add(request);
                callbacks.add(callback);
                return () -> cancelled++;
            },
            ui::add, (GroupIntegration.ScopedDial) (receive, protocol) -> {
                offered = protocol;
                sockets.add(receive);
                return new GroupIntegration.Socket() {
                    public boolean labEcho() { return echo; }
                    public boolean premium() { return negotiatedServing; }
                    public boolean send(String text) {
                        if (rejectDispatch) throw new IllegalStateException("Socket closed");
                        return writes.add(text);
                    }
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
    boolean negotiatedServing;

    @Test public void timelineMetadataCannotTerminateOrPopulateClassicSubscription() {
        negotiatedServing = true;
        start();
        var before = new java.util.ArrayList<>(rows);
        frame(object("type","timeline.live","conversationId",group,"connectionGeneration",generation,
                "subscriptionId",sub,"payload",object("kind","TEXT")));
        assertTrue(allowed);
        assertEquals(before, rows);
        assertEquals(1, sockets.size());
        frame(live(6));
        assertEquals(before.size() + 1, rows.size());
    }

    void start() {
        host.open(render); ready(); subscribed(); history(JsonNull.INSTANCE); reply(200,authority());
        assertTrue(allowed);
    }

    @Test public void timelineHintRefreshesOnlyAuthorizedHistoryOnce() {
        negotiatedServing = true;
        start();
        var hint = object("type","timeline.live","conversationId",group,"connectionGeneration",generation,
                "subscriptionId",sub,"lineage",period,"visibilityRevision","3",
                "payload",object("messageId",new UUID(1,6),"serverSequence","6"));
        frame(hint);
        frame(hint);
        assertEquals(1, requests.size());
        assertEquals(2, rows.size());
        var items = new JsonArray();
        items.add(row(6)); items.add(row(5)); items.add(row(4));
        reply(200,object("items",items,"nextCursor",JsonNull.INSTANCE));
        assertEquals(2, rows.size());
        reply(200,authority());
        assertTrue(requests.isEmpty());
        assertTrue(allowed);
        assertEquals(3, rows.size());
    }

    @Test public void labUsesSingleSocketAndOnlyWritesAfterEchoAndHistory() throws Exception {
        for (boolean negotiated : new boolean[]{false,true}) {
            echo = negotiated;
            var reader = com.nexa.chat.feature.messaging.inbox.HostReaderFixture.group(
                    user, account.epoch(), session, group, period);
            var admission = reader.admission();
            var actions = new com.nexa.chat.feature.messaging.advanced.MessageActions(
                    admission, () -> admission, null, null, Collections.emptyList());
            reader.bindTools(new com.nexa.chat.feature.messaging.advanced.ChatTools() {
                public com.nexa.chat.feature.messaging.advanced.MessageActions actions() { return actions; }
                public String protocol() { return "nexa.premium.lab.v1"; }
                public void subscribed(java.util.function.Predicate<String> send) { assertTrue(send.test("fixture")); }
                public void event(String text) { fail(); }
                public void mount(android.widget.LinearLayout parent, android.widget.EditText input,
                        com.nexa.chat.ui.MessageDecorations decorations, java.util.function.BooleanSupplier ready) {}
                public void row(UUID message, boolean own) {}
                public void close() { actions.close(); }
            });
            host.bindReader(reader);
            int before = sockets.size();
            host.open(render);
            ready();
            assertEquals("nexa.premium.lab.v1", offered);
            subscribed();
            assertTrue(writes.isEmpty());
            history(JsonNull.INSTANCE);
            reply(200,authority());
            assertEquals(before + 1, sockets.size());
            assertEquals(negotiated ? 1 : 0, writes.size());
            assertEquals(negotiated, actions.current());
            integration.stop();
            assertFalse(actions.current());
        }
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

    @Test public void persistedAckFetchesVerifiedHistoryWithoutReplayOrSelfEcho() {
        start(); observe();
        assertTrue(host.sendText("hi"));
        var receipt = ack(ids.get(0));
        receipt.getAsJsonObject("payload").addProperty("messageId", new UUID(1,7).toString());
        frame(receipt);
        assertEquals(Arrays.asList(DISPATCHED_UNCONFIRMED, PERSISTED_ACK), states);
        assertEquals(Arrays.asList("4","5"), rows);
        assertEquals("GET",requests.element().method());
        assertTrue(requests.element().url().encodedPath().endsWith("/messages"));
        var page = new JsonArray(); page.add(row(7));
        reply(200,object("items",page,"nextCursor","older"));
        reply(200,authority());
        assertEquals(Arrays.asList("4","5"),rows);
        assertEquals("older",requests.element().url().queryParameter("cursor"));
        history(JsonNull.INSTANCE);
        assertEquals(Arrays.asList("4","5"),rows);
        reply(200,authority());
        assertEquals(Arrays.asList("4","5","7"),rows);
        assertEquals(1,writes.size());
        assertEquals(1,sockets.size());
        assertTrue(requests.isEmpty());
    }

    @Test public void readerBoundLiveCoalescesAndRetiresOnChangedPeriod() throws Exception {
        var reader = com.nexa.chat.feature.messaging.inbox.HostReaderFixture.group(
                user, account.epoch(), session, group, period);
        host.bindReader(reader);
        start();
        frame(live(6)); frame(live(7)); frame(live(8));
        assertEquals(Arrays.asList("4","5","6","7","8"),rows);
        assertEquals(1,requests.size());
        var page = new JsonArray();
        for (int i=6;i>=4;i--) page.add(row(i));
        reply(200,object("items",page,"nextCursor",JsonNull.INSTANCE));
        reply(200,authority());
        assertTrue(reader.active());
        assertEquals(1,requests.size());
        assertTrue(requests.element().url().encodedPath().endsWith("/messages"));
        page.add(row(7)); page.add(row(8));
        reply(200,object("items",page,"nextCursor",JsonNull.INSTANCE));
        period=UUID.randomUUID();
        reply(200,authority());
        assertTrue(rows.isEmpty());
        assertFalse(reader.active());
        assertFalse(allowed);
        assertTrue(requests.isEmpty());
        assertEquals(1,sockets.size());
    }

    @Test public void acknowledgedRefreshFencedByRetirementBeforeAuthorityRecheck() {
        start(); observe(); assertTrue(host.sendText("hi"));
        frame(ack(ids.get(0)));
        history(JsonNull.INSTANCE);
        var event = envelope("subscription.retired");
        event.addProperty("code","NOT_FOUND");
        event.addProperty("membershipPeriodId",period.toString());
        event.addProperty("visibilityRevision","3");
        frame(event);
        reply(200,authority());
        assertTrue(rows.isEmpty());
        assertFalse(allowed);
        assertTrue(requests.isEmpty());
        assertEquals(1,writes.size());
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
        freshBinding(); history(JsonNull.INSTANCE);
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
        assertEquals("GET",requests.element().method());
        var confirmed = row(6);
        confirmed.add("messageId",ack.get("messageId"));
        var page = new JsonArray();
        page.add(confirmed); page.add(row(5)); page.add(row(4));
        reply(200,object("items",page,"nextCursor",JsonNull.INSTANCE));
        reply(200,authority());
        assertEquals(Arrays.asList("4","5","6"),rows);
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
                ui::add, (GroupIntegration.ScopedDial) (receive, protocol) -> {
                offered = protocol; throw new IllegalStateException("unavailable"); });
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

    private void continuation() {
        host.open(render);
        ready();
        subscribed();
        history(new JsonPrimitive("old-page"));
        reply(200, authority());
        assertEquals("old-page", requests.element().url().queryParameter("cursor"));
        assertTrue(rows.isEmpty());
    }

    private void freshBinding() {
        generation = UUID.randomUUID();
        sub = UUID.randomUUID();
        ready();
        subscribed();
        assertNull(requests.element().url().queryParameter("cursor"));
    }

    @Test public void invalidCursorReacquiresAndDropsBothOldPageAndQueuedLive() {
        continuation();
        frame(live(6));
        var late = callbacks.element();
        var staleFrame = live(7);
        reply(400, object("code","INVALID_CURSOR"));
        assertFalse(host.sendTextRest("early"));
        assertTrue(cancelled >= 2);
        period = UUID.randomUUID();
        freshBinding();
        late.accept(new GroupAuthorityResolver.Reply(200,
                object("items",new JsonArray(),"nextCursor",JsonNull.INSTANCE)));
        sockets.get(0).accept(staleFrame.toString());
        flush();
        assertTrue(rows.isEmpty());
        assertFalse(host.sendText("early"));
        frame(live(9));
        var items = new JsonArray();
        items.add(row(8));
        reply(200,object("items",items,"nextCursor",JsonNull.INSTANCE));
        assertFalse(allowed);
        reply(200,authority());
        assertEquals(Arrays.asList("8","9"),rows);
        assertTrue(allowed);
        assertTrue(requests.isEmpty());
    }

    @Test public void retryBudgetIsOnePerHostRequest() {
        continuation();
        reply(400,object("code","INVALID_CURSOR"));
        freshBinding();
        history(new JsonPrimitive("new-page"));
        reply(200,authority());
        assertEquals("new-page",requests.element().url().queryParameter("cursor"));
        reply(400,object("code","INVALID_CURSOR"));
        assertTrue(requests.isEmpty());
        assertEquals(2,sockets.size());
        assertFalse(allowed);
        assertTrue(rows.isEmpty());
        assertFalse(host.sendTextRest("denied"));
    }

    @Test public void invalidCursorOnFirstPageNeverRetries() {
        host.open(render); ready(); subscribed();
        reply(400,object("code","INVALID_CURSOR"));
        assertTrue(requests.isEmpty());
        assertFalse(allowed);
    }

    @Test public void retryRejectsReusedGeneration() {
        continuation();
        reply(400,object("code","INVALID_CURSOR"));
        reply(200,authority());
        frame(object("type","connection.ready","schemaVersion",1,
                "connectionGeneration",generation,"authenticatedUserId",user));
        assertTrue(requests.isEmpty());
        assertFalse(allowed);
    }

    @Test public void retryRejectsReusedSubscriptionId() {
        continuation();
        reply(400,object("code","INVALID_CURSOR"));
        generation = UUID.randomUUID();
        ready();
        reply(201,object("connectionGeneration",generation,"subscriptionId",sub));
        assertTrue(requests.isEmpty());
        assertFalse(allowed);
    }

    @Test public void closureDuringRetryCancelsNewAuthorityRead() {
        continuation();
        reply(400,object("code","INVALID_CURSOR"));
        int before = cancelled;
        host.invalidate();
        assertEquals(before + 1,cancelled);
        reply(200,authority());
        assertEquals(1,sockets.size());
        assertFalse(allowed);
    }

    @Test public void unavailableHistoryCannotPublishPartialHistoryOrLiveOnly() {
        continuation();
        frame(live(8));
        reply(409,object("code","HISTORY_UNAVAILABLE"));
        frame(live(9));
        assertTrue(rows.isEmpty());
        assertTrue(requests.isEmpty());
        assertFalse(host.sendText("denied"));
        assertFalse(host.sendTextRest("denied"));
    }

    @Test public void concealedHistoryRetiresAccessAndPendingOperations() {
        start();
        assertTrue(host.sendText("pending"));
        assertEquals(1,pending);
        host.foreground(render);
        freshBinding();
        reply(404,object("code","NOT_FOUND"));
        frame(live(6));
        assertTrue(rows.isEmpty());
        assertEquals(0,pending);
        assertFalse(host.sendText("denied"));
        assertFalse(host.sendTextRest("denied"));
        assertTrue(requests.isEmpty());
    }

    @Test public void authorityAndTransportFailuresSuspendUntilExplicitRefresh() {
        continuation();
        reply(503,object("code","AUTHORITY_UNAVAILABLE"));
        assertFalse(allowed);
        assertTrue(rows.isEmpty());
        assertTrue(requests.isEmpty());
        host.foreground(render);
        freshBinding();
        requests.remove();
        callbacks.remove().accept(null);
        flush();
        assertFalse(host.sendText("offline"));
        assertTrue(requests.isEmpty());
        host.reconnect(render);
        freshBinding();
        history(JsonNull.INSTANCE); reply(200,authority());
        assertTrue(allowed);
        assertTrue(host.sendText("restored"));
    }

    @Test public void composerDeniesInvalidInputAndClearsOnUnpersistedAck() {
        assertFalse(host.sendText("before open"));
        start();
        assertFalse(host.sendText("  "));
        assertFalse(host.sendTextRest(null));
        assertFalse(host.sendTextRest("a\0b"));
        assertTrue(writes.isEmpty());
        assertTrue(requests.isEmpty());
        assertEquals(0,pending);
        assertTrue(host.sendText("hello"));
        var sent = JsonParser.parseString(writes.get(0)).getAsJsonObject();
        var ack = object("clientMessageId",UUID.randomUUID(),"messageId",UUID.randomUUID(),
                "serverSequence","8","persisted",true);
        frame(object("type","group.message.ack","schemaVersion",1,"conversationId",group,"payload",ack));
        assertEquals(1,pending);
        ack.add("clientMessageId",sent.getAsJsonObject("payload").get("clientMessageId"));
        ack.addProperty("persisted",false);
        frame(object("type","group.message.ack","schemaVersion",1,"conversationId",group,"payload",ack));
        assertFalse(allowed);
        assertEquals(0,pending);
        assertFalse(host.sendTextRest("late"));
    }

    @Test public void rejectedDispatchDoesNotLeavePhantomPendingSends() {
        start();
        rejectDispatch = true;
        assertFalse(host.sendText("closed"));
        assertFalse(allowed);
        assertEquals(0,pending);
        rejectDispatch = false;
        host.reconnect(render);
        freshBinding(); history(JsonNull.INSTANCE); reply(200,authority());
        rejectDispatch = true;
        assertFalse(host.sendTextRest("rejected"));
        assertFalse(allowed);
        assertEquals(0,pending);
    }

    @Test public void rejectedHistoryDispatchSuspendsBeforeAdmission() {
        host.open(render);
        ready();
        rejectDispatch = true;
        reply(201,object("connectionGeneration",generation,"subscriptionId",sub));
        assertTrue(requests.isEmpty());
        assertFalse(allowed);
        assertTrue(cancelled > 0);
        assertFalse(host.sendText("no"));
    }

    @Test public void wrongStatusForCursorCodeNeverTriggersRecovery() {
        continuation();
        reply(409,object("code","INVALID_CURSOR"));
        assertTrue(requests.isEmpty());
        assertTrue(rows.isEmpty());
        assertFalse(allowed);
    }

    @Test public void logoutClearsComposerAndRejectsBothTransports() throws Exception {
        start();
        assertTrue(host.sendTextRest("pending"));
        assertEquals(1,pending);
        account.close();
        assertFalse(host.sendText("before UI cleanup"));
        assertFalse(host.sendTextRest("before UI cleanup"));
        assertTrue(account.awaitCleanup(5, java.util.concurrent.TimeUnit.SECONDS));
        flush();
        assertTrue(rows.isEmpty());
        assertEquals(0,pending);
        assertFalse(host.sendTextRest("late"));
        assertFalse(host.sendText("late"));
    }

    final List<UUID> ids = new ArrayList<>();
    final List<GroupHostAdapter.SendStatus> states = new ArrayList<>();

    Runnable observe() {
        Thread owner = Thread.currentThread();
        return host.observeSends((key, status) -> {
            assertSame(owner, Thread.currentThread());
            ids.add(key);
            states.add(status);
        });
    }

    JsonObject receipt(UUID key) {
        return object("messageId",UUID.randomUUID(),"clientMessageId",key,"persisted",true,"serverSequence","7");
    }

    JsonObject ack(UUID key) {
        var event = envelope("group.message.ack");
        event.add("payload",receipt(key));
        return event;
    }

    @Test public void onlyCorrelatedPersistedSocketAckSettlesOnce() {
        observe();
        assertFalse(host.sendText("early"));
        start();
        assertTrue(host.sendText("a"));
        UUID key = ids.get(1);
        assertEquals(key.toString(),JsonParser.parseString(writes.get(0)).getAsJsonObject()
                .getAsJsonObject("payload").get("clientMessageId").getAsString());
        var stale = ack(key);
        stale.addProperty("subscriptionId",UUID.randomUUID().toString());
        frame(stale);
        frame(ack(UUID.randomUUID()));
        assertEquals(Arrays.asList(LOCAL_REJECTED, DISPATCHED_UNCONFIRMED),states);
        frame(ack(key));
        frame(ack(key));
        assertEquals(Arrays.asList(LOCAL_REJECTED, DISPATCHED_UNCONFIRMED, PERSISTED_ACK),states);
        assertEquals(key,ids.get(2));
    }

    @Test public void concurrentRestAndSocketAreIndependent() throws Exception {
        start(); observe();
        assertTrue(host.sendText("one"));
        assertTrue(host.sendTextRest("two"));
        assertNotEquals(ids.get(0),ids.get(1));
        var bytes = new okio.Buffer();
        requests.element().body().writeTo(bytes);
        assertEquals(ids.get(1).toString(),JsonParser.parseString(bytes.readUtf8()).getAsJsonObject()
                .get("clientMessageId").getAsString());
        reply(201,receipt(ids.get(1)));
        assertEquals(ids.get(1),ids.get(2));
        assertEquals(PERSISTED_ACK,states.get(2));
        assertEquals(1,pending);
        sockets.get(0).accept(null); flush();
        assertEquals(OUTCOME_UNKNOWN,states.get(3));
        assertEquals(ids.get(0),ids.get(3));
        assertEquals(1,writes.size());
        assertFalse(host.verifiedMembershipPeriod().isPresent());
    }

    @Test public void explicitRestRejectionVersusPostCommitAmbiguity() {
        start(); observe();
        host.sendTextRest("a");
        reply(400,object("code","INVALID_REQUEST"));
        assertEquals(SERVER_REJECTED,states.get(1));
        start(); host.sendTextRest("b");
        reply(404,object("code","NOT_FOUND"));
        assertEquals(OUTCOME_UNKNOWN,states.get(3));
        start(); host.sendTextRest("c");
        requests.remove(); callbacks.remove().accept(null); flush();
        assertEquals(OUTCOME_UNKNOWN,states.get(5));
        assertTrue(requests.isEmpty());
    }

    @Test public void invalidPersistenceProofNeverSettles() {
        start(); observe();
        host.sendText("x");
        var event = ack(ids.get(0));
        event.getAsJsonObject("payload").addProperty("persisted",false);
        frame(event);
        assertEquals(Arrays.asList(DISPATCHED_UNCONFIRMED,OUTCOME_UNKNOWN),states);
        start(); host.sendTextRest("x");
        reply(200,receipt(UUID.randomUUID()));
        assertEquals(OUTCOME_UNKNOWN,states.get(3));
    }

    @Test public void retirementClearsLineageAndFencesOldAckAfterRejoin() {
        observe();
        host.open(render); ready(); subscribed(); history(JsonNull.INSTANCE);
        assertFalse(host.verifiedMembershipPeriod().isPresent());
        reply(200,authority());
        assertEquals(period,host.verifiedMembershipPeriod().get());
        host.sendText("draft");
        var late = ack(ids.get(0));
        var event = envelope("subscription.retired");
        event.addProperty("membershipPeriodId",period.toString());
        event.addProperty("visibilityRevision","3");
        event.addProperty("code","NOT_FOUND");
        frame(event);
        assertEquals(RETIRED_OR_CANCELLED,states.get(1));
        assertFalse(host.verifiedMembershipPeriod().isPresent());
        period = UUID.randomUUID(); generation = UUID.randomUUID(); sub = UUID.randomUUID();
        start();
        sockets.get(0).accept(late.toString()); flush();
        frame(late);
        assertEquals(2,states.size());
        assertEquals(period,host.verifiedMembershipPeriod().get());
    }

    @Test public void replacingOrDetachingObserverDoesNotTransferPendingOperations() {
        start();
        Runnable old = observe();
        host.sendText("a");
        Runnable detach = observe();
        old.run();
        frame(ack(ids.get(0)));
        host.sendText("b");
        detach.run();
        frame(ack(ids.get(1)));
        assertEquals(Arrays.asList(DISPATCHED_UNCONFIRMED,DISPATCHED_UNCONFIRMED),states);
        assertEquals(0,pending);
    }

    @Test public void accountSwitchSuppressesQueuedAckAndPeriod() {
        start(); observe(); host.sendText("a");
        sockets.get(0).accept(ack(ids.get(0)).toString());
        current = false;
        assertFalse(host.verifiedMembershipPeriod().isPresent());
        flush();
        assertEquals(Collections.singletonList(DISPATCHED_UNCONFIRMED),states);
    }

    @Test public void logoutSuppressesQueuedSettlement() {
        start(); observe(); host.sendTextRest("a");
        callbacks.remove().accept(new GroupAuthorityResolver.Reply(200,receipt(ids.get(0))));
        account.close(); flush();
        assertFalse(host.verifiedMembershipPeriod().isPresent());
        assertEquals(Collections.singletonList(DISPATCHED_UNCONFIRMED),states);
    }
}
