package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.time.Instant;
import java.util.*;
import org.junit.Test;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;
import static com.nexa.chat.feature.messaging.v4.MessagingContract.*;

public class MessagingRepositoryTest {
    Scope scope = new Scope(randomUUID(),randomUUID(),randomUUID());
    Scope current = scope;
    UUID id = randomUUID(), sender = randomUUID();
    List<Command> sent = new ArrayList<>();
    MessagingRepository repo = new MessagingRepository(scope, () -> current, sent::add);
    Object ticket = repo.generation();
    PremiumInboxState inbox = new PremiumInboxState(scope);
    Summary row = new Summary(id,Type.GROUP,"name",null,Instant.EPOCH,"1","2",null,randomUUID(),null,8,"7");

    boolean snapshot(long revision, Status status, boolean archive) {
        return repo.replace(ticket,scope,revision,Collections.singletonList(new Request(id,sender,scope.account(),revision,status,true)),
                archive ? Collections.singletonMap(id,row.membershipPeriod()) : Collections.emptyMap());
    }

    @Test public void pendingHasNoPreviewAndAcceptRequiresCommittedSnapshot() {
        assertNull(repo.unreadRequests());
        assertTrue(snapshot(1,Status.PENDING,false));
        assertEquals(6,Request.class.getFields().length);
        assertEquals(Integer.valueOf(1),repo.unreadRequests());
        assertTrue(repo.decide(id,true));
        assertFalse(repo.decide(id,false));
        assertEquals(1,repo.requests().size());
        assertTrue(repo.retry(ticket,sent.get(0)));
        assertSame(sent.get(0),sent.get(1));
        assertTrue(snapshot(3,Status.ACCEPTED,false));
        assertTrue(repo.requests().isEmpty());
        assertFalse(repo.retry(ticket,sent.get(0)));
        assertEquals(Integer.valueOf(0),repo.unreadRequests());
        assertFalse(inbox.valid());
    }

    @Test public void declineReconnectAndLoginReplacement() {
        snapshot(2,Status.PENDING,false);
        assertTrue(repo.decide(id,false));
        assertEquals(Action.REJECT,sent.get(0).action);
        repo.reconnect();
        assertFalse(snapshot(3,Status.REJECTED,false));
        assertTrue(repo.requests().isEmpty());
        ticket = repo.generation();
        assertTrue(snapshot(2,Status.PENDING,false));
        assertFalse(repo.decide(id,false));
        assertTrue(snapshot(3,Status.REJECTED,false));
        assertFalse(snapshot(1,Status.PENDING,false));
        current = new Scope(scope.account(),randomUUID(),randomUUID());
        assertFalse(snapshot(5,Status.PENDING,false));
        current = scope;
        assertNull(repo.unreadRequests());
        assertFalse(repo.decide(id,true));
    }

    @Test public void archiveUsesOriginalAuthorityAndPreservesUnreadAndCursor() {
        inbox.snapshot(scope,"1",Collections.singletonList(row));
        snapshot(1,Status.REJECTED,false);
        assertTrue(repo.archive(inbox,row,true));
        assertFalse(repo.archive(inbox,row,true));
        assertTrue(repo.filter(inbox,Collections.singletonList(row),true).isEmpty());
        snapshot(2,Status.REJECTED,true);
        assertEquals(Collections.singletonList(row),repo.filter(inbox,Arrays.asList(row,row),true));
        assertEquals(Integer.valueOf(8),row.unreadCount());
        assertEquals("7",row.readThrough());
        assertTrue(repo.archive(inbox,row,false));
        snapshot(3,Status.REJECTED,false);
        assertSame(row,inbox.rows(Filter.ALL).get(0));
        assertTrue(repo.archive(inbox,row,true));
        inbox.invalidate();
        assertFalse(repo.retry(ticket,sent.get(2)));
        assertTrue(repo.filter(inbox,Collections.singletonList(row),false).isEmpty());
    }

    @Test public void adapterDisposesBeforeReconnectAndRejectsLateSnapshot() {
        var callbacks = new ArrayList<MessagingContractAdapter.Receiver>();
        var cancelled = new ArrayList<MessagingContractAdapter.Receiver>();
        var source = new MessagingContractAdapter.Source() {
            public Runnable subscribe(Scope owner, MessagingContractAdapter.Receiver callback) {
                callbacks.add(callback);
                return () -> cancelled.add(callback);
            }
            public boolean submit(Command command) { return sent.add(command); }
        };
        var adapter = new MessagingContractAdapter(scope, () -> current, source);
        assertTrue(adapter.connect());
        assertTrue(adapter.connect());
        assertEquals(1,cancelled.size());
        var rows = Collections.singletonList(new Request(id,sender,scope.account(),1,Status.PENDING,true));
        callbacks.get(0).snapshot(scope,5,rows,Collections.emptyMap());
        assertNull(adapter.repository().unreadRequests());
        callbacks.get(1).snapshot(scope,3,rows,Collections.emptyMap());
        assertTrue(adapter.repository().decide(id,true));
        callbacks.get(0).rejected(sent.get(0));
        assertFalse(adapter.repository().decide(id,false));
        current = null;
        callbacks.get(1).snapshot(scope,7,rows,Collections.emptyMap());
        assertTrue(adapter.repository().requests().isEmpty());
        assertEquals(2,cancelled.size());
        assertFalse(adapter.connect());
        assertFalse(new MessagingContractAdapter(scope, () -> scope,null).connect());
    }

    @Test public void proposedRequestHasNoLocalGrantOrIncomingPrivileges() {
        snapshot(1,Status.REJECTED,false);
        assertFalse(repo.request(scope.account()));
        assertTrue(repo.request(sender));
        assertFalse(repo.request(sender));
        assertTrue(repo.retry(ticket,sent.get(0)));
        assertEquals(sent.get(0).operation,sent.get(1).operation);
        var outgoing = new Request(id,scope.account(),sender,7,Status.PENDING,false);
        assertTrue(repo.replace(ticket,scope,2,List.of(outgoing),Map.of()));
        assertFalse(repo.decide(id,true));
        assertFalse(repo.request(sender));
        assertFalse(repo.replace(ticket,scope,3,List.of(
                new Request(id,randomUUID(),sender,8,Status.PENDING,true)),Map.of()));
        assertFalse(inbox.valid());
    }

    @Test public void decisionUsesRequestRevisionAndArchiveCannotCrossPeriods() {
        inbox.snapshot(scope,"1",List.of(row));
        var incoming = new Request(id,sender,scope.account(),7,Status.PENDING,true);
        assertTrue(repo.replace(ticket,scope,99,List.of(incoming),Map.of(id,randomUUID())));
        assertTrue(repo.filter(inbox,List.of(row),true).isEmpty());
        assertTrue(repo.decide(id,false));
        assertEquals(Long.valueOf(7),sent.get(0).expectedRevision);
        assertFalse(repo.decide(id,true));
        snapshot(100,Status.PENDING,false);
        assertFalse(repo.retry(ticket,sent.get(0)));
        assertTrue(repo.archive(inbox,row,true));
        assertEquals(row.membershipPeriod(),sent.get(1).authorityId);
    }

    @Test public void opposingRequestAndAccountSwitchFenceCommands() {
        snapshot(1,Status.PENDING,false);
        assertFalse(repo.request(sender));
        assertTrue(repo.decide(id,true));
        current = new Scope(randomUUID(),randomUUID(),randomUUID());
        assertFalse(repo.retry(ticket,sent.get(0)));
        assertTrue(repo.requests().isEmpty());
        assertNull(repo.unreadRequests());
        assertFalse(repo.request(sender));
        assertEquals(1,sent.size());
    }

    @Test public void offAndDuplicateRowsFailClosed() {
        repo = new MessagingRepository(scope, () -> current, MessagingContract.OFF);
        ticket = repo.generation();
        var r = new Request(id,sender,scope.account(),1,Status.PENDING,true);
        assertFalse(repo.replace(ticket,scope,1,Arrays.asList(r,r),Collections.emptyMap()));
        snapshot(1,Status.PENDING,false);
        assertFalse(repo.decide(id,true));
        assertTrue(sent.isEmpty());
    }

    @Test public void archivedUnreadExcludesOnlyMatchingGrantAndSurvivesNewMessages() {
        var direct = new Summary(randomUUID(), Type.DIRECT, "Work", null, Instant.EPOCH, "1", "1",
                randomUUID(), null, null, 4, "5");
        inbox.snapshot(scope, "17", List.of(row, direct));
        var work = new WorkClassification(scope, () -> current);
        assertTrue(work.replace(work.ticket(), scope, 41, inbox, List.of(direct)));
        assertNull(repo.unread(inbox, false));
        snapshot(8, Status.REJECTED, false);
        assertEquals(Long.valueOf(12), repo.unread(inbox, false));
        assertTrue(repo.archive(inbox, row, true));
        assertEquals(Long.valueOf(8), sent.get(0).expectedRevision);
        assertEquals(Long.valueOf(12), repo.unread(inbox, false));
        assertFalse(repo.archive(inbox, direct, true));
        snapshot(9, Status.REJECTED, true);
        assertFalse(repo.savingArchive());
        assertTrue(work.contains(inbox, direct));
        assertEquals(Long.valueOf(4), repo.unread(inbox, false));
        assertEquals(Long.valueOf(8), repo.unread(inbox, true));
        var newer = new Summary(id, Type.GROUP, null, null, Instant.EPOCH, "2", "2",
                null, row.membershipPeriod(), null, 9, "7");
        inbox.snapshot(scope, "18", List.of(newer, direct));
        assertEquals(Long.valueOf(9), repo.unread(inbox, true));
        assertEquals(Long.valueOf(4), repo.unread(inbox, false));
        assertTrue(repo.archive(inbox, newer, false));
        assertEquals(Long.valueOf(9), sent.get(1).expectedRevision);
        assertEquals(Long.valueOf(4), repo.unread(inbox, false));
        snapshot(10, Status.REJECTED, false);
        assertEquals(Long.valueOf(13), repo.unread(inbox, false));
        assertEquals("7", newer.readThrough());
        assertTrue(work.contains(inbox, direct));
        inbox.invalidate();
        assertNull(repo.unread(inbox, true));
    }

    @Test public void aggregateDoesNotInventUnknownCountsOrInheritRetiredArchive() {
        var unknown = new Summary(id, Type.GROUP, "", null, Instant.EPOCH, "1", "3",
                null, randomUUID(), null, null, null);
        inbox.snapshot(scope, "1", List.of(unknown));
        snapshot(8, Status.REJECTED, true);
        assertNull(repo.unread(inbox, false));
        assertEquals(Long.valueOf(0), repo.unread(inbox, true));
        assertEquals(List.of(unknown), repo.filter(inbox, List.of(unknown), false));
        current = new Scope(scope.account(), randomUUID(), randomUUID());
        assertNull(repo.unread(inbox, true));
        assertNull(repo.unread(inbox, false));
    }

    @Test public void archiveConflictRefetchesBeforeNewOperationAndOldCallbacksStayFenced() {
        var callbacks = new ArrayList<MessagingContractAdapter.Receiver>();
        var source = new MessagingContractAdapter.Source() {
            public Runnable subscribe(Scope owner, MessagingContractAdapter.Receiver receiver) {
                callbacks.add(receiver);
                return () -> {};
            }
            public boolean submit(Command command) { return sent.add(command); }
        };
        var adapter = new MessagingContractAdapter(scope, () -> current, source);
        int[] errors = {0};
        adapter.onFailure(() -> errors[0]++);
        assertTrue(adapter.connect());
        inbox.snapshot(scope, "99", List.of(row));
        callbacks.get(0).snapshot(scope, 12, List.of(), Map.of());
        repo = adapter.repository();
        assertTrue(repo.archive(inbox, row, true));
        assertEquals(Long.valueOf(12), sent.get(0).expectedRevision);
        callbacks.get(0).rejected(sent.get(0));
        assertEquals(2, callbacks.size());
        assertFalse(repo.archive(inbox, row, true));
        callbacks.get(0).failed();
        callbacks.get(0).snapshot(scope, 200, List.of(), Map.of(id, row.membershipPeriod()));
        assertNull(repo.unread(inbox, false));
        assertEquals(0, errors[0]);
        callbacks.get(1).snapshot(scope, 13, List.of(), Map.of());
        assertTrue(repo.archive(inbox, row, true));
        assertEquals(Long.valueOf(13), sent.get(1).expectedRevision);
        assertNotEquals(sent.get(0).operation, sent.get(1).operation);
        callbacks.get(1).snapshot(scope, 14, List.of(), Map.of());
        assertFalse(repo.savingArchive());
        assertEquals(Long.valueOf(8), repo.unread(inbox, false));
        callbacks.get(1).failed();
        assertEquals(1, errors[0]);
        assertNull(repo.unread(inbox, false));
        adapter.close();
    }

    @Test public void separateRequestFoldersRetainOnlyCurrentAuthorizedRows() {
        Request outgoing = new Request(randomUUID(), scope.account(), randomUUID(), 1, Status.PENDING, true);
        Request incoming = new Request(id, sender, scope.account(), 1, Status.PENDING, true);
        Request declined = new Request(randomUUID(), scope.account(), sender, 2, Status.REJECTED, false);
        assertTrue(repo.replace(ticket, scope, 1, List.of(outgoing, incoming, declined), Map.of()));
        assertEquals(List.of(outgoing, declined), repo.requestRows(true));
        assertEquals(List.of(incoming), repo.requestRows(false));
        assertEquals(List.of(incoming), repo.requests());
        assertSame(incoming, repo.pendingWith(sender));
        assertSame(outgoing, repo.pendingWith(outgoing.recipient));
        assertEquals(Integer.valueOf(1), repo.unreadRequests());
        assertFalse(repo.decide(outgoing.id, true));
        assertFalse(repo.decide(declined.id, false));
        assertFalse(repo.request(sender));
        assertTrue(repo.ownsRequest(incoming));
        Request accepted = new Request(id, sender, scope.account(), 2, Status.ACCEPTED, false);
        assertTrue(repo.replace(ticket, scope, 2, List.of(accepted), Map.of()));
        assertFalse(repo.ownsRequest(incoming));
        assertTrue(repo.ownsRequest(accepted));
        assertNull(repo.pendingWith(sender));
        assertTrue(repo.requestRows(true).isEmpty());
        assertEquals(List.of(accepted), repo.requestRows(false));
        assertTrue(repo.requests().isEmpty());
        assertTrue(sent.isEmpty());
    }

    @Test public void opposingPendingRowsAreRejectedAtomicallyAndReconnectScrubsBothDirections() {
        var outgoing = new Request(randomUUID(),scope.account(),sender,1,Status.PENDING,false);
        var incoming = new Request(id,sender,scope.account(),2,Status.PENDING,true);
        assertTrue(repo.replace(ticket,scope,1,List.of(outgoing),Map.of()));
        assertFalse(repo.replace(ticket,scope,2,List.of(outgoing,incoming),Map.of()));
        assertSame(outgoing,repo.pendingWith(sender));
        assertEquals(Integer.valueOf(0),repo.unreadRequests());
        assertTrue(repo.replace(ticket,scope,2,List.of(incoming),Map.of()));
        assertFalse(repo.ownsRequest(outgoing));
        repo.reconnect();
        assertNull(repo.pendingWith(sender));
        assertFalse(repo.ownsRequest(incoming));
        assertNull(repo.unreadRequests());
        assertTrue(repo.requestRows(false).isEmpty());
        assertFalse(repo.replace(ticket,scope,3,List.of(incoming),Map.of()));
        assertTrue(repo.replace(repo.generation(),scope,3,List.of(outgoing),Map.of()));
        current = new Scope(scope.account(), randomUUID(), randomUUID());
        assertFalse(repo.ownsRequest(outgoing));
        assertTrue(repo.requestRows(true).isEmpty());
        assertNull(repo.pendingWith(sender));
    }
}
