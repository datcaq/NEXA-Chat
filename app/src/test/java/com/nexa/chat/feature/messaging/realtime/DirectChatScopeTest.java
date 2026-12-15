package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;

import com.nexa.chat.feature.auth.session.SessionRepository;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class DirectChatScopeTest {
    private final UUID user = UUID.randomUUID(), epoch = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID(), grant = UUID.randomUUID();
    private SessionSnapshot current = new SessionSnapshot(SessionRepository.State.AUTHENTICATED, user, epoch);
    private final DirectChatScope chat = new DirectChatScope(user, epoch, conversation,
            () -> current.isAuthenticatedIn(epoch) && user.equals(current.getCurrentUserId()));
    private final DirectChatScope.Admission first = chat.admit(conversation, grant);
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final ArrayList<String> rows = new ArrayList<>();

    // Internal observation fixture. No relationship mutation or backend frame is simulated.
    private void observeRetirement() {
        assertTrue(chat.retire(user, epoch, conversation, grant));
    }

    @Test public void blockWhileSendPendingDropsDelayedAckAndRetry() {
        var operation = first.begin("pending");
        assertSame(operation, chat.pending.operation());
        queue.add(() -> assertFalse(first.settle(operation.clientMessageId(),
                DirectRealtimeClient.Settlement.SENT)));
        observeRetirement();
        queue.remove().run();
        assertNull(chat.pending.operation());
        assertNull(chat.pending.settlement());
        assertNull(first.retry());
        assertNull(first.begin("late"));
    }

    @Test public void activeSubscriptionClosesOnceAndRejectsQueuedAndReentrantLive() {
        var cancellations = new AtomicInteger();
        first.own(() -> {
            cancellations.incrementAndGet();
            first.deliver(() -> rows.add("during cancellation"));
        });
        first.deliver(() -> rows.add("accepted"));
        queue.add(() -> first.deliver(() -> rows.add("queued")));
        observeRetirement();
        chat.close();
        queue.remove().run();
        assertEquals(1, cancellations.get());
        assertEquals(java.util.List.of("accepted"), rows);
    }

    @Test public void accountSwitchBeforeHistoryDeliverySuppressesOldPageBeforeObserverCleanup() {
        queue.add(() -> first.deliver(() -> rows.add("old history")));
        current = new SessionSnapshot(SessionRepository.State.AUTHENTICATED, UUID.randomUUID(), UUID.randomUUID());
        queue.remove().run();
        assertTrue(rows.isEmpty());
        assertNull(first.begin("stale"));
        chat.close();
        assertNull(chat.admit(conversation, grant));
    }

    @Test public void logoutAndNewEpochForSameUserCannotSettleOrRestorePending() {
        var operation = first.begin("old");
        current = new SessionSnapshot(SessionRepository.State.SIGNED_OUT, null, UUID.randomUUID());
        assertFalse(first.settle(operation.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        current = new SessionSnapshot(SessionRepository.State.AUTHENTICATED, user, UUID.randomUUID());
        assertFalse(first.accepts());
        chat.close();
        assertNull(chat.pending.operation());
    }

    @Test public void noAuthorityCannotReconnectAndFreshSameGrantPreservesOnlyExactRetry() {
        var operation = first.begin("frozen");
        chat.disconnect();
        assertNull(chat.admit(conversation, null));
        assertNull(chat.admit(UUID.randomUUID(), grant));
        assertNull(first.retry());
        var second = chat.admit(conversation, grant);
        assertSame(operation, second.retry());
        first.deliver(() -> rows.add("late history"));
        assertFalse(first.settle(operation.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        second.deliver(() -> rows.add("fresh history"));
        assertEquals(java.util.List.of("fresh history"), rows);
        assertTrue(second.settle(operation.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        assertNull(second.retry());
    }

    @Test public void unblockWithoutRenewedGrantCannotReviveRetiredScreen() {
        first.begin("old");
        chat.disconnect();
        observeRetirement();
        // Auth is still valid. Unblock on its own supplies no new admission.
        assertTrue(current.isAuthenticatedIn(epoch));
        assertNull(chat.admit(conversation, null));
        assertNull(chat.admit(conversation, grant));
        assertNull(first.retry());
        assertNull(chat.pending.operation());
    }

    @Test public void changedGrantDuringReconnectDiscardsOldOperationAndDraft() {
        first.begin("old");
        chat.presentation.edit("draft");
        chat.disconnect();
        assertNull(chat.admit(conversation, UUID.randomUUID()));
        assertNull(chat.pending.operation());
        assertEquals("", chat.presentation.draft());
        assertFalse(chat.current());
    }

    @Test public void retirementOvertakingInitialOpenRejectsItsResponse() {
        var opening = new DirectChatScope(user, epoch, null, () -> true);
        opening.retire(user, epoch, conversation, grant);
        opening.retire(user, epoch, UUID.randomUUID(), grant);
        assertNull(opening.admit(conversation, grant));
        assertFalse(opening.current());
    }

    @Test public void transportRequiresExactPendingOperationEvenAfterReadmission() {
        var operation = first.begin("frozen");
        assertTrue(first.permits(operation));
        assertFalse(first.permits(new DirectRealtimeClient.Operation(
                operation.clientMessageId(), grant, "changed")));
        assertFalse(first.permits(new DirectRealtimeClient.Operation(
                operation.clientMessageId(), UUID.randomUUID(), "frozen")));
        chat.disconnect();
        var next = chat.admit(conversation, grant);
        assertFalse(first.permits(operation));
        assertTrue(next.permits(operation));
        observeRetirement();
        assertFalse(next.permits(operation));
    }

    @Test public void unrelatedConversationAndStaleRetirementRemainIsolated() {
        UUID other = UUID.randomUUID();
        var sibling = new DirectChatScope(user, epoch, other, () -> true);
        var live = sibling.admit(other, grant);
        var operation = live.begin("unrelated");
        assertFalse(chat.retire(user, UUID.randomUUID(), conversation, grant));
        assertFalse(chat.retire(UUID.randomUUID(), epoch, conversation, grant));
        assertFalse(chat.retire(user, epoch, conversation, UUID.randomUUID()));
        assertFalse(sibling.retire(user, epoch, conversation, grant));
        assertTrue(first.accepts());
        observeRetirement();
        assertTrue(live.settle(operation.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        live.deliver(() -> rows.add("unrelated"));
        assertEquals(java.util.List.of("unrelated"), rows);
    }
}
