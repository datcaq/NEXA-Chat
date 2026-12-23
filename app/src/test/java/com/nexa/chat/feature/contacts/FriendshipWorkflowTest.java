package com.nexa.chat.feature.contacts;

import static com.nexa.chat.feature.contacts.FriendshipRepository.*;
import static com.nexa.chat.feature.contacts.FriendshipWorkflow.State.*;
import static org.junit.Assert.*;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.Test;

public class FriendshipWorkflowTest {
    private final UUID account = UUID.randomUUID();
    private final UUID otherAccount = UUID.randomUUID();
    private final Person sender = new Person(UUID.randomUUID(), "Public name");
    private final Invitation invite = new Invitation(UUID.randomUUID(), account, sender);
    private final ArrayDeque<Runnable> worker = new ArrayDeque<>();
    private final ArrayDeque<Runnable> owner = new ArrayDeque<>();
    private final Repository repo = new Repository();
    private boolean current = true;
    private final FriendshipWorkflow workflow = new FriendshipWorkflow(
            repo, account, () -> current, worker::add, owner::add, () -> {});

    @Test public void messageRequiresCurrentFriendshipAndLiveScope() {
        refresh();
        assertFalse(workflow.canMessage(sender.id)); // Pending invitation only.
        repo.friends.add(sender);
        refresh();
        assertTrue(workflow.canMessage(sender.id));
        assertFalse(workflow.canMessage(account));
        repo.friends.clear();
        refresh();
        assertFalse(workflow.canMessage(sender.id));
        repo.friends.add(sender);
        refresh();
        current = false; // Logout, expiry or replacement account.
        assertFalse(workflow.canMessage(sender.id));
        assertEquals(EXPIRED, workflow.state());
    }

    @Test public void definitiveExpiryAndClosedBindingDenyPreviouslyLoadedFriend() {
        repo.friends.add(sender);
        refresh();
        assertTrue(workflow.canMessage(sender.id));
        workflow.expire();
        assertFalse(workflow.canMessage(sender.id));
        var next = new FriendshipWorkflow(repo, otherAccount, () -> true,
                worker::add, owner::add, () -> {});
        next.refresh();
        step();
        assertTrue(next.canMessage(sender.id));
        next.close();
        assertFalse(next.canMessage(sender.id));
    }

    @Test public void loadsOnlyIncomingPendingAndDoesNotSendBeforeConfirmation() {
        refresh();
        assertEquals(List.of(invite), workflow.inbox());
        assertTrue(workflow.friends().isEmpty());
        workflow.respond(repo.foreign.id, Response.ACCEPT);
        workflow.respond(repo.self.id, Response.ACCEPT);
        assertTrue(worker.isEmpty());
        workflow.respond(invite.id, Response.ACCEPT);
        workflow.respond(invite.id, Response.REJECT);
        assertEquals(1, worker.size());
        assertEquals(SAVING, workflow.state());
        assertTrue(workflow.friends().isEmpty());
        step();
        assertEquals(LOADING, workflow.state());
        step();
        assertEquals(List.of(sender), workflow.friends());
        assertTrue(workflow.inbox().isEmpty());
        assertEquals(List.of(Response.ACCEPT), repo.responses);
    }

    @Test public void rejectDoesNotAddFriendAndRefreshUsesLatestRepositoryData() {
        refresh();
        workflow.respond(invite.id, Response.REJECT);
        step();
        step();
        assertTrue(workflow.friends().isEmpty());
        assertTrue(workflow.inbox().isEmpty());
        repo.friends.add(sender);
        refresh();
        assertEquals(List.of(sender), workflow.friends());
    }

    @Test public void retryOfRateLimitedOrAmbiguousMutationKeepsOperationAndDecision() {
        refresh();
        repo.failure = new ContactRepository.Failure(ContactRepository.Failure.Kind.RATE_LIMITED);
        workflow.respond(invite.id, Response.ACCEPT);
        step();
        assertEquals(RATE_LIMITED, workflow.state());
        workflow.respond(invite.id, Response.REJECT);
        repo.failure = new IOException();
        workflow.retry();
        step();
        assertEquals(ACTION_ERROR, workflow.state());
        repo.failure = null;
        workflow.retry();
        step();
        step();
        assertEquals(List.of(Response.ACCEPT, Response.ACCEPT, Response.ACCEPT), repo.responses);
        assertEquals(1, repo.keys.stream().distinct().count());
        assertEquals(READY, workflow.state());
    }

    @Test public void logoutDropsLateSnapshotAndOtherAccountCannotDisplayOldInvitation() {
        workflow.refresh();
        worker.remove().run();
        current = false;
        owner.remove().run();
        assertEquals(EXPIRED, workflow.state());
        assertTrue(workflow.inbox().isEmpty());
        var next = new FriendshipWorkflow(repo, otherAccount, () -> true,
                worker::add, owner::add, () -> {});
        next.refresh();
        step();
        assertEquals(List.of(repo.foreign), next.inbox());
    }

    @Test public void closedDuringMutationCannotPublishOrRefresh() {
        refresh();
        workflow.respond(invite.id, Response.ACCEPT);
        worker.remove().run();
        workflow.close();
        owner.remove().run();
        assertTrue(workflow.inbox().isEmpty());
        assertTrue(workflow.friends().isEmpty());
        assertTrue(worker.isEmpty());
    }

    @Test public void unauthorizedClearsRowsAndDeclinesFurtherRequests() {
        refresh();
        repo.failure = new ContactRepository.Failure(ContactRepository.Failure.Kind.SESSION_EXPIRED);
        workflow.respond(invite.id, Response.REJECT);
        step();
        assertEquals(EXPIRED, workflow.state());
        assertTrue(workflow.inbox().isEmpty());
        workflow.retry();
        workflow.refresh();
        assertTrue(worker.isEmpty());
    }

    @Test public void loadFailureCanRetryWithoutSendingMutation() {
        repo.failure = new IOException();
        workflow.refresh();
        step();
        assertEquals(LOAD_ERROR, workflow.state());
        repo.failure = null;
        workflow.retry();
        step();
        assertEquals(READY, workflow.state());
        assertEquals(List.of(invite), workflow.inbox());
        assertTrue(repo.responses.isEmpty());
    }

    @Test public void reloadReplacesSamePeerNameAndRetiresOldAccessDuringFetch() {
        repo.friends.add(sender);
        refresh();
        repo.friends.set(0, new Person(sender.id, "New visible name"));
        workflow.refresh();
        assertFalse(workflow.canMessage(sender.id));
        step();
        assertEquals("New visible name", workflow.friends().get(0).displayName);
        workflow.refresh();
        worker.remove().run();
        current = false;
        owner.remove().run();
        assertTrue(workflow.friends().isEmpty());
        assertEquals(EXPIRED, workflow.state());
    }

    private void refresh() {
        workflow.refresh();
        step();
        assertEquals(READY, workflow.state());
    }

    private void step() {
        worker.remove().run();
        owner.remove().run();
    }

    private final class Repository implements FriendshipRepository {
        final Invitation foreign = new Invitation(UUID.randomUUID(), otherAccount, sender);
        final Invitation self = new Invitation(UUID.randomUUID(), account, new Person(account, "Self"));
        final List<Person> friends = new ArrayList<>();
        final List<Response> responses = new ArrayList<>();
        final List<UUID> keys = new ArrayList<>();
        IOException failure;
        boolean resolved;

        @Override public Snapshot loadFriendships() throws IOException {
            if (failure != null) throw failure;
            return new Snapshot(resolved ? List.of(foreign, self) : List.of(invite, foreign, self), friends);
        }

        @Override public void respond(UUID id, Response response, UUID operationId) throws IOException {
            assertEquals(invite.id, id);
            responses.add(response);
            keys.add(operationId);
            if (failure != null) throw failure;
            resolved = true;
            if (response == Response.ACCEPT) friends.add(sender);
        }

        @Override public Optional<PublicContact> search(String phone) { throw new AssertionError(); }
        @Override public void sendFriendRequest(UUID recipient, UUID operationId) { throw new AssertionError(); }
    }
}
