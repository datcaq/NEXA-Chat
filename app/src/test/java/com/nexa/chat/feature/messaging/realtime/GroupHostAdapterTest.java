package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Test;

public class GroupHostAdapterTest {
    @Test public void workerDispatchRechecksAfterRefreshAndCancellation() throws Exception {
        var queue = new java.util.concurrent.ConcurrentLinkedQueue<Runnable>();
        var cancelled = new java.util.concurrent.atomic.AtomicInteger();
        adapter.open(results::add);
        var first = requests.get(0);
        first.onCancel(cancelled::incrementAndGet);
        Thread worker = new Thread(() -> first.dispatch(queue::add, request -> fail("obsolete")));
        worker.start();
        worker.join();
        adapter.foreground(results::add);
        assertEquals(1, cancelled.get());
        queue.remove().run();
        requests.get(1).dispatch(queue::add, GroupHostAdapter.Request::deny);
        queue.remove().run();
        assertEquals(1, results.size());
        adapter.reconnect(results::add);
        requests.get(2).onCancel(cancelled::incrementAndGet);
        requests.get(2).dispatch(queue::add, request -> fail("closed"));
        adapter.invalidate();
        queue.remove().run();
        assertEquals(2, cancelled.get());
    }
    private final UUID group = UUID.randomUUID(), client = UUID.randomUUID();
    private final Queue<Runnable> ui = new ConcurrentLinkedQueue<>();
    private final AtomicReference<UUID> user = new AtomicReference<>(UUID.randomUUID());
    private final UUID initial = user.get();
    private final GroupsAccountScope account = new GroupsAccountScope(initial, UUID.randomUUID(),
            () -> initial.equals(user.get()) ? GroupsAccountScope.Access.ACTIVE
                    : GroupsAccountScope.Access.EXPIRED, ui::add);
    private final List<GroupHostAdapter.Request> requests = new ArrayList<>();
    private final List<GroupHostAdapter.Reason> reasons = new ArrayList<>();
    private final List<Optional<GroupPresentation>> results = new ArrayList<>();
    private final GroupHostAdapter adapter = new GroupHostAdapter(account, group,
            (scope, id, reason, request) -> {
                assertSame(account, scope);
                assertEquals(group, id);
                requests.add(request);
                reasons.add(reason);
            });
    private final Screen screen = new Screen();

    private static final class Screen implements GroupPresentation.View {
        int writes, count, pending;
        public void replace(List<GroupChatWire.Message> rows, boolean read, boolean send, int pending) {
            writes++;
            count = rows.size();
            this.pending = pending;
        }
        public void clear() { count = pending = 0; }
    }

    private GroupConversation.Link admit(int index, long floor) {
        return requests.get(index).verified(GroupMembership.HistoryState.AVAILABLE,
                GroupMembership.Messaging.ALLOWED, floor, floor);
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
        var delivery = new GroupChatWire.Delivery(group, account::hasAccess);
        UUID generation = UUID.randomUUID();
        delivery.bindGeneration(generation);
        return Objects.requireNonNull(delivery.ack(generation, "{\"type\":\"group.message.ack\","
                + "\"schemaVersion\":1,\"conversationId\":\"" + group + "\",\"payload\":{\"messageId\":\""
                + client + "\",\"clientMessageId\":\"" + client
                + "\",\"persisted\":true,\"serverSequence\":\"10\"}}", client));
    }



    @After public void cleanup() throws Exception {
        adapter.invalidate();
        account.close();
        assertTrue(account.awaitCleanup(5, TimeUnit.SECONDS));
        while (!ui.isEmpty()) ui.remove().run();
    }

    @Test public void publicFactoryNeverConvertsAccountAccessIntoMembership() {
        var production = GroupHostAdapter.create(account, group);
        production.open(results::add);
        production.foreground(results::add);
        production.reconnect(results::add);
        assertEquals(3, results.size());
        assertTrue(results.stream().noneMatch(Optional::isPresent));
        production.invalidate();
        production.open(results::add);
        assertFalse(results.get(3).isPresent());
        assertTrue(account.hasAccess());
    }

    @Test public void attachRedrawDetachRecreateAndDuplicateInvalidation() throws Exception {
        adapter.open(results::add);
        var link = admit(0, 9);
        var presentation = results.get(0).get();
        var first = presentation.attach(screen);
        assertTrue(link.history(link.first(1, null), page(row(9), null)));
        assertEquals(1, screen.count);
        first.redraw();
        first.detach();
        first.detach();
        int writes = screen.writes;
        first.redraw();
        assertEquals(writes, screen.writes);
        assertEquals(0, screen.count);
        var replacement = presentation.attach(screen);
        assertEquals(1, screen.count);
        adapter.invalidate();
        adapter.invalidate();
        replacement.redraw();
        presentation.attach(screen).redraw();
        assertEquals(0, screen.count);
        assertNull(link.beginSend(client));
    }

    @Test public void refreshSupersedesQueuedAdmissionAndLogoutCancelsResult() {
        adapter.open(results::add);
        adapter.foreground(results::add);
        adapter.reconnect(results::add);
        assertEquals(List.of(GroupHostAdapter.Reason.OPEN, GroupHostAdapter.Reason.FOREGROUND,
                GroupHostAdapter.Reason.RECONNECT), reasons);
        assertNull(admit(0, 9));
        requests.get(1).deny();
        assertTrue(results.isEmpty());
        assertNotNull(admit(2, 9));
        assertNull(admit(2, 9));
        adapter.foreground(results::add);
        account.close();
        assertNull(admit(3, 9));
        assertEquals(1, results.size());
    }

    @Test public void replacementRetiresAllOldTicketsAndLeavesDirectAlone() throws Exception {
        var direct = new PendingDirectSend();
        var independent = direct.begin(UUID.randomUUID(), "direct");
        adapter.open(results::add);
        var old = admit(0, 9);
        var binding = results.get(0).get().attach(screen);
        assertTrue(old.history(old.first(1, null), page(row(9), "cursor")));
        var page = old.next();
        var op = old.beginSend(client);
        var sub = old.subscribed(old.requestSubscription(), client, 9);
        var delayed = ack();
        assertEquals(1, screen.pending);
        adapter.reconnect(results::add);
        assertEquals(0, screen.pending);
        assertEquals(0, screen.count);
        var fresh = admit(1, 12);
        results.get(1).get().attach(screen);
        assertFalse(old.ack(op, delayed));
        assertFalse(old.history(page, page(row(10), null)));
        assertFalse(old.live(sub, message(11)));
        assertFalse(old.revoked(sub));
        assertNull(fresh.next());
        assertFalse(fresh.history(fresh.first(1, null), page(row(11), null)));
        assertTrue(fresh.history(fresh.first(1, null), page(row(12), null)));
        binding.redraw();
        assertEquals(1, screen.count);
        assertSame(independent, direct.operation());
        assertTrue(account.hasAccess());
    }

    @Test public void switchRejectsOutstandingUiAndAdmission() throws Exception {
        adapter.open(results::add);
        var link = admit(0, 9);
        var view = results.get(0).get().attach(screen);
        assertTrue(link.history(link.first(1, null), page(row(9), null)));
        user.set(UUID.randomUUID());
        view.redraw();
        assertEquals(0, screen.count);
        adapter.foreground(results::add);
        assertFalse(results.get(1).isPresent());
        assertEquals(1, requests.size());
    }

    @Test public void accountClosureClearsWithoutAnotherDraw() throws Exception {
        adapter.open(results::add);
        var link = admit(0, 9);
        results.get(0).get().attach(screen);
        assertTrue(link.history(link.first(1, null), page(row(9), null)));
        account.close();
        assertTrue(account.awaitCleanup(5, TimeUnit.SECONDS));
        while (!ui.isEmpty()) ui.remove().run();
        assertEquals(0, screen.count);
        assertNull(link.first(1, null));
    }

    @Test public void offThreadCompletionCannotConsumeRequest() throws Exception {
        adapter.open(results::add);
        var task = new FutureTask<>(() -> admit(0, 9));
        new Thread(task).start();
        assertTrue(assertThrows(ExecutionException.class,
                () -> task.get(5, TimeUnit.SECONDS)).getCause() instanceof IllegalStateException);
        assertNotNull(admit(0, 9));
    }
}
