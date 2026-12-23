package com.nexa.chat.feature.groupshost;

import static com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendStatus.*;
import static org.junit.Assert.*;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendObserver;
import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.Test;

public class GroupSendTrackerTest {
    private final GroupSendTracker tracker = new GroupSendTracker();
    private final UUID id = UUID.randomUUID();
    private final List<SendStatus> events = new ArrayList<>();
    private SendObserver sink;
    private int detached;

    private Runnable register(SendObserver observer) {
        sink = observer;
        return () -> detached++;
    }

    private boolean send() {
        return tracker.submit(this::register, () -> {
            sink.changed(id, DISPATCHED_UNCONFIRMED);
            return true;
        }, events::add);
    }

    @Test public void synchronousRejectionNeverBecomesDispatchSuccess() {
        assertTrue(tracker.submit(this::register, () -> {
            sink.changed(id, SERVER_REJECTED);
            return true;
        }, events::add));
        assertFalse(tracker.busy());
        assertEquals(List.of(SERVER_REJECTED), events);
        assertEquals(1, detached);
    }

    @Test public void dispatchedRejectsDuplicateAndOnlyMatchingPersistedAckCompletes() {
        assertTrue(send());
        assertFalse(send());
        sink.changed(UUID.randomUUID(), PERSISTED_ACK);
        assertTrue(tracker.busy());
        sink.changed(id, PERSISTED_ACK);
        sink.changed(id, OUTCOME_UNKNOWN);
        assertEquals(List.of(DISPATCHED_UNCONFIRMED, PERSISTED_ACK), events);
        assertEquals(1, detached);
    }

    @Test public void staleAckAfterReplacementCannotBindToNewAttempt() {
        send();
        SendObserver old = sink;
        tracker.close();
        tracker.close();
        assertTrue(tracker.submit(this::register, () -> {
            old.changed(id, PERSISTED_ACK);
            return true;
        }, events::add));
        assertTrue(tracker.busy());
        sink.changed(UUID.randomUUID(), RETIRED_OR_CANCELLED);
        assertEquals(List.of(DISPATCHED_UNCONFIRMED, RETIRED_OR_CANCELLED), events);
        assertEquals(2, detached);
    }

    @Test public void unconfirmedDisconnectAndLocalRefusalNeverReplay() {
        send();
        sink.changed(id, OUTCOME_UNKNOWN);
        assertFalse(tracker.busy());
        assertFalse(tracker.submit(this::register, () -> false, events::add));
        assertEquals(List.of(DISPATCHED_UNCONFIRMED, OUTCOME_UNKNOWN, LOCAL_REJECTED), events);
    }

    @Test public void synchronousAckBeforeReturnIsTerminal() {
        tracker.submit(this::register, () -> {
            sink.changed(id, PERSISTED_ACK);
            return true;
        }, events::add);
        assertEquals(List.of(PERSISTED_ACK), events);
        assertFalse(tracker.busy());
    }

    private GroupsAccountScope account(UUID user, UUID epoch) {
        return new GroupsAccountScope(user, epoch, () -> GroupsAccountScope.Access.ACTIVE, Runnable::run);
    }

    @Test public void draftRequiresUserEpochGroupAndVerifiedPeriod() {
        UUID user = UUID.randomUUID(), epoch = UUID.randomUUID(), group = UUID.randomUUID();
        try (var owner = account(user, epoch);
             var other = account(UUID.randomUUID(), epoch);
             var switched = account(user, UUID.randomUUID())) {
            var draft = new GroupHostNavigator.Draft(owner, group, id, "text");
            assertTrue(draft.matches(owner, group, id));
            assertFalse(draft.matches(other, group, id));
            assertFalse(draft.matches(switched, group, id));
            assertFalse(draft.matches(owner, UUID.randomUUID(), id));
            assertFalse(draft.matches(owner, group, null));
            assertFalse(draft.matches(owner, group, UUID.randomUUID()));
            owner.close();
            assertFalse(draft.matches(owner, group, id));
        }
    }
}
