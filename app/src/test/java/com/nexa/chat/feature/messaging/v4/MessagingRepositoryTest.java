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
}
