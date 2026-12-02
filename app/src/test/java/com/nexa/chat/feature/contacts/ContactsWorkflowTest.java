package com.nexa.chat.feature.contacts;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class ContactsWorkflowTest {
    private final UUID account = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final AtomicBoolean current = new AtomicBoolean(true);
    private final ArrayDeque<Runnable> worker = new ArrayDeque<>();
    private final ArrayDeque<Runnable> owner = new ArrayDeque<>();
    private final Repository repository = new Repository();
    private final ContactsWorkflow workflow = new ContactsWorkflow(
            repository, account, current::get, worker::add, owner::add, () -> {});

    @Test public void searchRendersLoadingSuccessEmptyAndRetryableError() {
        workflow.search("+12025550123");
        assertEquals(ContactsWorkflow.Search.LOADING, workflow.searchState());
        drain();
        assertEquals("Public label", workflow.result().displayName);
        repository.noResult = true;
        search();
        assertEquals(ContactsWorkflow.Search.EMPTY, workflow.searchState());
        repository.searchError = true;
        search();
        assertEquals(ContactsWorkflow.Search.ERROR, workflow.searchState());
        assertNull(workflow.result());
        repository.searchError = false;
        repository.noResult = false;
        search();
        assertEquals(ContactsWorkflow.Search.RESULT, workflow.searchState());
    }

    @Test public void inviteSuppressesDuplicatesAndRetriesWithOriginalOperation() {
        search();
        repository.sendError = true;
        workflow.invite();
        workflow.invite();
        drain();
        assertEquals(1, repository.keys.size());
        assertEquals(ContactsWorkflow.Invite.ERROR, workflow.inviteState());
        search();
        repository.sendError = false;
        workflow.invite();
        drain();
        assertEquals(ContactsWorkflow.Invite.SENT, workflow.inviteState());
        assertEquals(repository.keys.get(0), repository.keys.get(1));
        workflow.invite();
        assertTrue(worker.isEmpty());
    }

    @Test public void expiredScopePreventsDispatch() {
        workflow.search("+12025550123");
        current.set(false);
        drain();
        assertEquals(0, repository.searches);
        assertNull(workflow.result());
        assertEquals(ContactsWorkflow.Search.UNAVAILABLE, workflow.searchState());
    }

    @Test public void retiredAccountCannotDeliverItsQueuedResult() {
        workflow.search("+12025550123");
        worker.remove().run();
        current.set(false);
        owner.remove().run();
        assertNull(workflow.result());
        assertEquals(ContactsWorkflow.Search.UNAVAILABLE, workflow.searchState());
        var replacement = new ContactsWorkflow(repository, UUID.randomUUID(), () -> true,
                worker::add, owner::add, () -> {});
        assertNull(replacement.result());
    }

    @Test public void alreadyFriendNeverDispatchesAnInvitation() {
        repository.friendship = ContactRepository.Friendship.FRIEND;
        search();
        assertEquals(ContactsWorkflow.Invite.FRIEND, workflow.inviteState());
        workflow.invite();
        assertTrue(worker.isEmpty());
    }

    @Test public void selfResultNeverEnablesAnInvitation() {
        repository.id = account;
        search();
        assertNull(workflow.result());
        workflow.invite();
        assertTrue(worker.isEmpty());
    }

    private void search() {
        workflow.search("+12025550123");
        drain();
    }

    private void drain() {
        assertEquals(1, worker.size());
        worker.remove().run();
        owner.remove().run();
    }

    private final class Repository implements ContactRepository {
        UUID id = target;
        Friendship friendship = Friendship.AVAILABLE;
        boolean noResult;
        boolean searchError;
        boolean sendError;
        int searches;
        final List<UUID> keys = new ArrayList<>();

        @Override public Optional<PublicContact> search(String phone) throws IOException {
            searches++;
            assertEquals("+12025550123", phone);
            if (searchError) throw new IOException();
            return noResult ? Optional.empty() : Optional.of(new PublicContact(id, "Public label", friendship));
        }

        @Override public void sendFriendRequest(UUID recipient, UUID key) throws IOException {
            assertEquals(target, recipient);
            keys.add(key);
            if (sendError) throw new IOException();
        }
    }
}
