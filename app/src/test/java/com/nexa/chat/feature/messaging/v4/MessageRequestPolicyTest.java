package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;
import org.junit.Test;
import static com.nexa.chat.feature.messaging.v4.MessagingContract.*;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;

/** Isolated server decisions for the existing proposal. No wire aliases or client clocks. */
public class MessageRequestPolicyTest {
    private final Scope owner = new Scope(randomUUID(), randomUUID(), randomUUID());
    private Scope live = owner;
    private final UUID peer = randomUUID(), id = randomUUID();
    private final Fixture source = new Fixture();
    private final MessagingContractAdapter adapter = new MessagingContractAdapter(owner, () -> live, source);
    private final MessagingRepository repo = adapter.repository();
    private int renders;

    private final class Fixture implements MessagingContractAdapter.Source {
        MessagingContractAdapter.Receiver receiver;
        final Map<UUID, Command> operations = new HashMap<>();
        Command last;
        boolean maySend;
        final Set<UUID> resolvable = new HashSet<>();

        @Override public Runnable subscribe(Scope scope, MessagingContractAdapter.Receiver next) {
            assertEquals(owner, scope);
            receiver = next;
            return () -> { if (receiver == next) receiver = null; };
        }

        @Override public boolean submit(Command c) {
            if (!owner.equals(live) || !owner.equals(c.scope) || receiver == null) return false;
            assertNull(c.authorityId);
            Command original = operations.get(c.operation);
            if (original != null) return original == c;
            if (c.action == Action.REQUEST) {
                if (!maySend) return false;
            } else if (c.action == Action.ACCEPT || c.action == Action.REJECT) {
                if (!resolvable.remove(c.target)) return false;
            } else return false;
            operations.put(c.operation, c);
            last = c;
            return true;
        }

        void publish(long revision, Request... rows) {
            receiver.snapshot(owner, revision, Arrays.asList(rows), Collections.emptyMap());
        }
    }

    private Request incoming(Status status, long version) {
        return new Request(id, peer, owner.account(), version, status, true);
    }

    private void start() {
        adapter.observe(() -> renders++);
        assertTrue(adapter.connect());
        assertNull(repo.unreadRequests());
        source.resolvable.add(id);
        source.publish(1, incoming(Status.PENDING, 7));
    }

    @Test public void acceptRetriesOneOperationAndWaitsForAuthoritativeSnapshot() {
        start();
        assertEquals(Integer.valueOf(1), repo.unreadRequests());
        assertTrue(repo.decide(id, true));
        Command c = source.last;
        assertEquals(Action.ACCEPT, c.action);
        assertEquals(Long.valueOf(7), c.expectedRevision);
        assertFalse(repo.decide(id, false));
        assertTrue(repo.retry(repo.generation(), c));
        assertEquals(1, source.operations.size());
        assertEquals(1, renders);
        assertEquals(Status.PENDING, repo.requests().get(0).status);
        source.publish(2, incoming(Status.ACCEPTED, 8));
        assertTrue(repo.requests().isEmpty());
        assertEquals(Integer.valueOf(0), repo.unreadRequests());
        assertFalse(repo.retry(repo.generation(), c));
        source.publish(1, incoming(Status.PENDING, 7));
        assertEquals(2, renders);
        assertTrue(repo.requests().isEmpty());
    }

    @Test public void refusalUsesProposalOnlyAndResendNeedsServerPermission() {
        start();
        assertTrue(repo.decide(id, false));
        assertEquals(Action.REJECT, source.last.action);
        assertFalse(repo.decide(id, true));
        source.publish(2, incoming(Status.REJECTED, 8));
        assertFalse(repo.request(peer));
        source.maySend = true;
        assertTrue(repo.request(peer));
        assertFalse(repo.request(peer));
        assertEquals(Action.REQUEST, source.last.action);
        assertEquals(Integer.valueOf(0), repo.unreadRequests());
    }

    @Test public void serverExpiryWinsEvenWhileOldRowIsVisible() {
        start();
        source.resolvable.clear();
        assertFalse(repo.decide(id, true));
        assertTrue(source.operations.isEmpty());
        source.publish(2);
        assertFalse(repo.decide(id, true));
        assertTrue(repo.requests().isEmpty());
    }

    @Test public void onlyRecipientCanDecideAndOutgoingDoesNotCount() {
        start();
        source.maySend = true;
        assertFalse(repo.request(peer));
        UUID outgoing = randomUUID();
        source.publish(2, new Request(outgoing, owner.account(), peer, 1, Status.PENDING, true));
        assertFalse(repo.decide(outgoing, true));
        assertFalse(repo.request(peer));
        assertEquals(Integer.valueOf(0), repo.unreadRequests());
        source.publish(3, new Request(id, peer, randomUUID(), 9, Status.PENDING, true));
        assertEquals(2, renders);
        assertTrue(repo.requests().isEmpty());
    }

    @Test public void reconnectDropsOldCallbacksAndRetryAfterExpiry() {
        start();
        var old = source.receiver;
        Object ticket = repo.generation();
        assertTrue(repo.decide(id, true));
        assertTrue(adapter.connect());
        old.snapshot(owner, 99, List.of(incoming(Status.PENDING, 9)), Map.of());
        assertNull(repo.unreadRequests());
        source.publish(2);
        assertFalse(repo.retry(ticket, source.last));
        assertFalse(repo.retry(repo.generation(), source.last));
        assertEquals(2, renders);
    }

    @Test public void logout() { verifyRetirement(null); }

    @Test public void sameAccountNewSession() {
        verifyRetirement(new Scope(owner.account(), randomUUID(), randomUUID()));
    }

    @Test public void accountSwitch() {
        verifyRetirement(new Scope(randomUUID(), randomUUID(), randomUUID()));
    }

    private void verifyRetirement(Scope replacement) {
        start();
        assertTrue(repo.decide(id, true));
        var late = source.receiver;
        live = replacement;
        late.snapshot(owner, 2, List.of(incoming(Status.ACCEPTED, 8)), Map.of());
        assertNull(source.receiver);
        assertEquals(1, renders);
        assertNull(repo.unreadRequests());
        assertTrue(repo.requests().isEmpty());
        assertFalse(repo.retry(repo.generation(), source.last));
        assertFalse(adapter.connect());
    }
}
