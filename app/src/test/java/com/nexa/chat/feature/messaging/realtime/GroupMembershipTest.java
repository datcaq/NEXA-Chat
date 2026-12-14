package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import static com.nexa.chat.feature.messaging.realtime.GroupMembership.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class GroupMembershipTest {
    private final UUID group = UUID.randomUUID(), client = UUID.randomUUID();
    private final AtomicBoolean session = new AtomicBoolean(true);
    private final GroupMembership member = fresh();
    private final Object connection = member.connected();

    private GroupMembership fresh() {
        return new GroupMembership(group, session::get, Lifecycle.ACTIVE, HistoryState.AVAILABLE,
                Messaging.ALLOWED, 9L, 9L);
    }

    private String row(long seq) {
        return "{\"messageId\":\"" + new UUID(0, seq) + "\",\"conversationId\":\"" + group
                + "\",\"senderUserId\":\"" + client + "\",\"serverSequence\":\"" + seq
                + "\",\"createdAt\":\"2026-12-08T03:00:00Z\",\"messageType\":\"TEXT\",\"body\":\"fixture\"}";
    }

    private GroupChatWire.History page(String items, String cursor) throws Exception {
        return GroupChatWire.History.parse(group, "{\"items\":[" + items + "],\"nextCursor\":"
                + (cursor == null ? "null" : "\"" + cursor + "\"") + "}");
    }

    private GroupChatWire.Message message(long seq) throws Exception {
        return page(row(seq), null).items.get(0);
    }

    private GroupChatWire.Ack ack() throws Exception {
        var delivery = new GroupChatWire.Delivery(group, session::get);
        UUID generation = UUID.randomUUID();
        delivery.bindGeneration(generation);
        return Objects.requireNonNull(delivery.ack(generation, "{\"type\":\"group.message.ack\","
                + "\"schemaVersion\":1,\"conversationId\":\"" + group + "\",\"payload\":{\"messageId\":\""
                + client + "\",\"clientMessageId\":\"" + client
                + "\",\"persisted\":true,\"serverSequence\":\"10\"}}", client));
    }

    @Test public void unknownsFailClosedIndependently() {
        for (Messaging grant : Messaging.values()) {
            var scope = new GroupMembership(group, session::get, Lifecycle.ACTIVE,
                    HistoryState.AVAILABLE, grant, 9L, grant == Messaging.ALLOWED ? null : 9L);
            Object g = scope.connected();
            assertTrue(scope.canRead(g));
            assertNull(scope.subscribe(g, client, 0));
            assertNull(scope.send(g, client));
        }
        var unknown = new GroupMembership(group, session::get, Lifecycle.UNKNOWN,
                HistoryState.AVAILABLE, Messaging.ALLOWED, 9L, 9L);
        assertNull(unknown.connected());
        assertNull(unknown.start(null, 1, null));
        assertNull(member.next(null));
    }

    @Test public void prospectiveDeliveryWithoutHistory() throws Exception {
        var legacy = new GroupMembership(group, session::get, Lifecycle.ACTIVE,
                HistoryState.LEGACY_UNAVAILABLE, Messaging.ALLOWED, null, 9L);
        Object g = legacy.connected();
        assertFalse(legacy.canRead(g));
        assertNotNull(legacy.send(g, client));
        var sub = legacy.subscribe(g, client, 7);
        assertFalse(legacy.live(sub, message(8)));
        assertTrue(legacy.live(sub, message(9)));
    }

    @Test public void lateSuccessAfterRejoinCannotSettleOrRender() throws Exception {
        Page p = member.start(connection, 3, null);
        assertTrue(member.accept(p, page(row(9), "opaque")));
        Page old = member.next(connection);
        var send = member.send(connection, client);
        var sub = member.subscribe(connection, client, 9);
        var queued = message(10);
        var delayed = ack();
        var success = page(row(10), "next");
        assertTrue(member.revoked(connection));
        member.retire();
        var joined = new GroupMembership(group, session::get, Lifecycle.ACTIVE,
                HistoryState.AVAILABLE, Messaging.ALLOWED, 15L, 15L);
        Object g = joined.connected();
        var fresh = joined.send(g, client);
        assertNotNull(joined.start(g, 3, null));
        for (var scope : Arrays.asList(member, joined)) {
            assertFalse(scope.live(sub, queued));
            assertFalse(scope.accept(old, success));
            assertFalse(scope.failed(old, Failure.MEMBERSHIP));
            assertFalse(scope.ack(send, delayed));
            assertFalse(scope.complete(send));
            assertTrue(scope.render().isEmpty());
        }
        assertNull(member.connected());
        assertNull(member.send(connection, client));
        assertNull(joined.next(g).cursor);
        assertFalse(joined.accept(joined.next(g), page(row(14), null)));
        assertTrue(joined.live(joined.subscribe(g, client, 14), message(15)));
        assertTrue(joined.complete(fresh));
    }

    @Test public void opaqueFixedLimitAndCycleStop() throws Exception {
        Page p = member.start(connection, 2, null);
        assertTrue(member.accept(p, page("", " x+y/=")));
        Page next = member.next(connection);
        assertEquals(" x+y/=", next.cursor);
        assertEquals(2, next.limit);
        assertFalse(member.accept(p, page(row(10), null)));
        assertFalse(member.accept(next, page(row(9), next.cursor)));
        assertNull(member.next(connection));
        assertTrue(member.render().isEmpty());
    }

    @Test public void historyFailurePreservesOnlyIndependentLive() throws Exception {
        assertTrue(member.accept(member.start(connection, 2, null), page(row(9), "x")));
        var sub = member.subscribe(connection, client, 9);
        assertTrue(member.live(sub, message(10)));
        assertTrue(member.failed(member.next(connection), Failure.LEGACY_HISTORY));
        assertFalse(member.canRead(connection));
        assertEquals("10", member.render().get(0).serverSequence);
        assertTrue(member.live(sub, message(11)));
        assertTrue(member.ack(member.send(connection, client), ack()));
    }

    @Test public void distinctFailuresAndNoAutomaticRestart() {
        for (Failure reason : Failure.values()) {
            var scope = fresh();
            Object g = scope.connected();
            assertTrue(scope.failed(scope.start(g, 1, null), reason));
            assertSame(reason, scope.failure());
            assertNull(scope.next(g));
            assertEquals(reason == Failure.INVALID_CURSOR || reason == Failure.LEGACY_HISTORY,
                    scope.canMessage(g));
        }
    }

    @Test public void snapshotOverlapAndConflictAreAtomic() throws Exception {
        var sub = member.subscribe(connection, client, 9);
        assertFalse(member.live(sub, message(9)));
        assertTrue(member.live(sub, message(11)));
        assertTrue(member.live(sub, message(10)));
        assertTrue(member.accept(member.start(connection, 2, 10L), page(row(10)+","+row(9), null)));
        assertEquals(3, member.render().size());
        assertEquals("9", member.render().get(0).serverSequence);
        assertEquals("11", member.render().get(2).serverSequence);
        for (String invalid : Arrays.asList(row(8), row(10).replace("fixture", "conflict"),
                row(10).replace(new UUID(0,10).toString(), client.toString()), row(14))) {
            assertFalse(member.accept(member.start(connection, 2, 13L), page(row(12)+","+invalid, null)));
            assertEquals(3, member.render().size());
        }
    }

    @Test public void replacementAndReconnectInvalidateQueuedWork() throws Exception {
        var old = member.subscribe(connection, client, 8);
        var replacement = member.subscribe(connection, client, 8);
        assertFalse(member.revokedSubscription(old));
        assertFalse(member.close(old));
        assertFalse(member.live(old, message(9)));
        assertTrue(member.live(replacement, message(9)));
        var send = member.send(connection, client);
        var request = member.start(connection, 2, null);
        Object g = member.connected();
        member.disconnect(connection);
        assertFalse(member.revoked(connection));
        assertFalse(member.live(replacement, message(10)));
        assertFalse(member.ack(send, ack()));
        assertFalse(member.accept(request, page(row(10), null)));
        assertFalse(member.canMessage(connection));
        var current = member.subscribe(g, client, 9);
        assertTrue(member.live(current, message(10)));
        assertTrue(member.revokedSubscription(current));
        assertFalse(member.revokedSubscription(current));
        assertTrue(member.render().isEmpty());
    }

    @Test public void roleChangePreservesCacheAndSessionLossPurgesIt() throws Exception {
        assertTrue(member.accept(member.start(connection, 1, null), page(row(9), null)));
        member.transfer(connection, true);
        assertTrue(member.isOwner(connection));
        member.transfer(connection, false);
        assertFalse(member.isOwner(connection));
        assertEquals(1, member.render().size());
        var other = new GroupMembership(UUID.randomUUID(), () -> true, Lifecycle.ACTIVE,
                HistoryState.AVAILABLE, Messaging.ALLOWED, 9L, 9L);
        Object g = other.connected();
        assertFalse(other.live(other.subscribe(g, client, 0), message(9)));
        session.set(false);
        assertTrue(member.render().isEmpty());
        assertFalse(member.canMessage(connection));
        assertTrue(other.canMessage(g));
    }

    @Test public void rejectedCursorRequiresFreshAdmission() throws Exception {
        Page first = member.start(connection, 1, null);
        assertTrue(member.accept(first, page("", "opaque")));
        assertTrue(member.failed(member.next(connection), Failure.INVALID_CURSOR));
        assertNull(member.start(connection, 1, null));
        Object refreshed = member.connected();
        Page fresh = member.start(refreshed, 1, null);
        assertNull(fresh.cursor);
        assertTrue(member.accept(fresh, page("", null)));
        assertNull(member.next(refreshed));
    }

    @Test public void retirementBeforeWorkerDispatchFencesAllWrites() throws Exception {
        var gate = new java.util.concurrent.CountDownLatch(1);
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        var sub = member.subscribe(connection, client, 8);
        var request = member.start(connection, 1, null);
        var pending = member.send(connection, client);
        try {
            var queued = worker.submit(() -> {
                gate.await();
                assertFalse(member.accept(request, page(row(9), "old")));
                assertFalse(member.live(sub, message(10)));
                assertFalse(member.ack(pending, ack()));
                return member.render();
            });
            member.retire();
            gate.countDown();
            assertTrue(queued.get(5, java.util.concurrent.TimeUnit.SECONDS).isEmpty());
            assertNull(member.next(connection));
        } finally {
            worker.shutdownNow();
        }
    }
}
