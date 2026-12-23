package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import static com.nexa.chat.feature.messaging.realtime.GroupMembership.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class GroupConversationTest {
    @Test public void firstDeliveryRequiresBothVisibilityAndSubscriptionWatermark() throws Exception {
        var old = subscribe(link, 7);
        assertFalse(link.live(old, message(8)));
        assertTrue(link.live(old, message(9)));
        var next = subscribe(link, 12);
        assertFalse(link.live(old, message(13)));
        assertFalse(link.live(next, message(12)));
        assertTrue(link.live(next, message(13)));
        assertFalse(link.revoked(old));
        assertTrue(link.revoked(next));
        assertTrue(view.sequences.isEmpty());
        assertFalse(link.live(next, message(14)));
    }
    private final UUID group = UUID.randomUUID(), client = UUID.randomUUID();
    private final AtomicBoolean session = new AtomicBoolean(true);
    private final GroupConversation owner = scope(9);
    private final GroupConversation.Link link = owner.admitted();
    private final Screen view = new Screen();
    private final GroupPresentation.Binding binding = owner.attach(view);

    private GroupConversation scope(long floor) {
        return new GroupConversation(group, session::get, HistoryState.AVAILABLE,
                Messaging.ALLOWED, floor, floor);
    }

    private static final class Screen implements GroupPresentation.View {
        final List<String> sequences = new ArrayList<>();
        boolean history, send;
        int pending;

        @Override public void clear() {
            sequences.clear();
            history = send = false;
            pending = 0;
        }

        @Override public void replace(List<GroupChatWire.Message> rows, boolean read,
                                      boolean write, int count) {
            clear();
            for (var row : rows) sequences.add(row.serverSequence);
            history = read;
            send = write;
            pending = count;
        }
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


    private Subscription subscribe(GroupConversation.Link target, long after) {
        return target.subscribed(target.requestSubscription(), UUID.randomUUID(), after);
    }

    @Test public void R01_oldCallbacksCannotSettleNewPeriod() throws Exception {
        var request = link.first(2, null);
        var op = link.beginSend(client);
        var sub = subscribe(link, 8);
        var delayed = ack();
        assertEquals(1, view.pending);
        owner.invalidate();
        var joined = scope(12);
        var fresh = joined.admitted();
        joined.attach(view);
        assertNotNull(fresh.beginSend(client));
        assertFalse(link.ack(op, delayed));
        assertFalse(link.history(request, page(row(9), null)));
        assertFalse(link.live(sub, message(10)));
        assertTrue(fresh.live(subscribe(fresh, 11), message(12)));
        binding.redraw();
        binding.detach();
        assertEquals(1, view.pending);
        assertEquals(List.of("12"), view.sequences);
    }

    @Test public void R02_retirementClearsAttachedAndRecreatedView() throws Exception {
        assertTrue(link.history(link.first(1, null), page(row(9), "p")));
        Runnable queued = binding::redraw;
        var request = link.next();
        var sub = subscribe(link, 9);
        assertTrue(link.revoked(sub));
        assertFalse(link.revoked(sub));
        assertTrue(view.sequences.isEmpty());
        assertFalse(view.send);
        assertFalse(link.history(request, page(row(10), null)));
        queued.run();
        var recreated = new Screen();
        recreated.sequences.add("stale");
        owner.attach(recreated).redraw();
        assertTrue(recreated.sequences.isEmpty());
        assertNull(owner.admitted());
    }

    @Test public void R03_concealmentCannotCrossPageOrPeriod() throws Exception {
        var first = link.first(1, null);
        assertTrue(link.history(first, page(row(9), "opaque")));
        assertFalse(link.failed(first, Failure.CONCEALED));
        assertTrue(view.send);
        assertTrue(link.failed(link.next(), Failure.CONCEALED));
        assertTrue(view.sequences.isEmpty());
        assertNull(link.next());
        assertFalse(view.history);
        assertFalse(view.send);
    }

    @Test public void R04_fixedLimitStaleCursorAndNoLoop() throws Exception {
        assertTrue(link.history(link.first(2, null), page("", "x +/=")));
        assertEquals(2, link.next().limit);
        assertEquals("x +/=", link.next().cursor);
        var old = link.next();
        assertTrue(link.failed(old, Failure.INVALID_CURSOR));
        assertNull(link.first(2, null));
        var refreshed = owner.admitted();
        assertFalse(refreshed.history(old, page(row(9), null)));
        var start = refreshed.first(2, null);
        assertNull(start.cursor);
        assertTrue(refreshed.history(start, page("", "x")));
        assertFalse(refreshed.history(refreshed.next(), page("", "x")));
        assertNull(refreshed.next());
    }

    @Test public void R05_historyLossRetainsIndependentSendAndPersistedAck() throws Exception {
        assertTrue(link.history(link.first(1, null), page(row(9), "p")));
        assertTrue(link.failed(link.next(), Failure.LEGACY_HISTORY));
        assertTrue(view.sequences.isEmpty());
        assertFalse(view.history);
        assertTrue(view.send);
        var op = link.beginSend(client);
        assertEquals(1, view.pending);
        assertTrue(link.ack(op, ack()));
        assertFalse(link.ack(op, ack()));
        assertEquals(0, view.pending);
    }

    @Test public void R06_legacyLiveNeedsDeliveryBoundaryAndCurrentSubscription() throws Exception {
        var legacy = new GroupConversation(group, session::get, HistoryState.LEGACY_UNAVAILABLE,
                Messaging.ALLOWED, null, 9L);
        var current = legacy.admitted();
        var screen = new Screen();
        legacy.attach(screen);
        var sub = subscribe(current, 7);
        assertFalse(current.live(sub, message(8)));
        assertTrue(current.live(sub, message(9)));
        assertEquals(List.of("9"), screen.sequences);
        assertFalse(screen.history);
        var unsafe = new GroupConversation(group, session::get, HistoryState.UNKNOWN,
                Messaging.ALLOWED, null, null).admitted();
        assertNull(unsafe.requestSubscription());
        assertNull(unsafe.beginSend(client));
    }

    @Test public void R07_snapshotMergeAcrossFreshAdmission() throws Exception {
        var request = link.first(2, 10L);
        var sub = subscribe(link, 9);
        assertTrue(link.live(sub, message(11)));
        assertTrue(link.live(sub, message(10)));
        assertTrue(link.history(request, page(row(10)+","+row(9), null)));
        link.disconnected();
        assertTrue(view.sequences.isEmpty());
        var current = owner.admitted();
        assertTrue(current.history(current.first(2, 12L), page(row(12)+","+row(11), null)));
        assertFalse(current.history(current.first(1, null), page(row(10).replace("fixture","bad"), null)));
        assertEquals(List.of("9","10","11","12"), view.sequences);
    }

    @Test public void R08_malformedCannotReplaceVisibleRows() throws Exception {
        assertTrue(link.history(link.first(1, null), page("", null)));
        assertNull(link.next());
        String valid = "{\"items\":[" + row(9) + "],\"nextCursor\":null}";
        for (String bad : List.of("{}", "{\"items\":[]}", "{\"items\":null,\"nextCursor\":null}",
                valid.replace(row(9), String.join(",", Collections.nCopies(101, row(9)))))) {
            assertThrows(IOException.class, () -> GroupChatWire.History.parse(group, bad));
        }
        for (String seq : List.of("0", "-1", "09", "9223372036854775808")) {
            assertThrows(IOException.class, () -> page(row(9).replace("\"9\"", "\""+seq+"\""), null));
        }
        assertTrue(view.sequences.isEmpty());
        assertTrue(view.send);
    }

    @Test public void R09_delayedAdmissionClosureAndGeneration() throws Exception {
        Object slow = link.requestSubscription();
        var old = subscribe(link, 8);
        assertNull(link.subscribed(slow, client, 8));
        var newer = subscribe(link, 9);
        assertFalse(link.closed(old));
        assertFalse(link.revoked(old));
        assertFalse(link.live(old, message(9)));
        var fresh = owner.admitted();
        link.disconnected();
        assertFalse(link.live(newer, message(10)));
        assertTrue(fresh.live(subscribe(fresh, 9), message(10)));
        assertEquals(List.of("10"), view.sequences);
    }

    @Test public void sessionLossAndDelayedDetachAreIsolated() throws Exception {
        assertTrue(link.history(link.first(1, null), page(row(9), null)));
        var other = new GroupConversation(group, () -> true, HistoryState.AVAILABLE,
                Messaging.ALLOWED, 10L, 10L);
        var independent = new Screen();
        other.admitted();
        other.attach(independent);
        var replacement = new Screen();
        var active = owner.attach(replacement);
        binding.detach();
        assertTrue(view.sequences.isEmpty());
        assertEquals(List.of("9"), replacement.sequences);
        session.set(false);
        active.redraw();
        assertTrue(replacement.sequences.isEmpty());
        assertFalse(replacement.send);
        assertTrue(independent.send);
    }

    @Test public void R08_capacityStopsWithoutBroadeningVisibility() throws Exception {
        var request = link.first(100, null);
        for (int batch = 0; batch < 100; batch++) {
            var items = new ArrayList<String>();
            for (int i = 0; i < 100; i++) items.add(row(10008 - batch * 100 - i));
            assertTrue(link.history(request, page(String.join(",", items), "p" + batch)));
            request = link.next();
        }
        assertFalse(link.history(request, page(row(10009), null)));
        assertNull(link.next());
        assertEquals(10000, view.sequences.size());
        assertEquals("9", view.sequences.get(0));
        assertTrue(view.send);
        owner.invalidate();
        assertTrue(view.sequences.isEmpty());
    }

    @Test public void R09_decodedLiveAndQueuedRedrawAfterRetirement() throws Exception {
        var wire = new GroupChatWire.Delivery(group, session::get);
        UUID generation = UUID.randomUUID();
        var sub = subscribe(link, 8);
        wire.bindGeneration(generation);
        assertTrue(wire.bindSubscription(generation, sub.id));
        String frame = "{\"type\":\"group.message.live\",\"schemaVersion\":1,\"conversationId\":\""
                + group + "\",\"connectionGeneration\":\"" + generation + "\",\"subscriptionId\":\""
                + sub.id + "\",\"payload\":" + row(9) + "}";
        var decoded = Objects.requireNonNull(wire.live(generation, frame));
        Runnable dispatch = () -> assertFalse(link.live(sub, decoded));
        Runnable redraw = binding::redraw;
        owner.invalidate();
        dispatch.run();
        redraw.run();
        assertTrue(view.sequences.isEmpty());
        assertFalse(view.send);
    }
}
