package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.time.Instant;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;

public class IdentityProjectionTest {
    Scope owner = new Scope(randomUUID(),randomUUID(),randomUUID());
    Scope current = owner;
    UUID id = randomUUID();
    long now = 1;
    int invitations;

    @Test public void qrRequiresExplicitSingleConfirmationAndRejectsExpiredOrSwitchedSession() {
        var disabled = new QrInvitationAdapter(owner, () -> current, null, () -> now);
        assertNull(disabled.inspect("fixture"));
        var qr = new QrInvitationAdapter(owner, () -> current, new QrInvitationAdapter.Verifier() {
            public QrInvitationAdapter.Identity verify(Scope session,String value) {
                return value.equals("fixture") ? new QrInvitationAdapter.Identity(id,10) : null;
            }
            public boolean identityEnabled(Scope viewer) { return true; }
            public boolean invitationsEnabled(Scope viewer) { return true; }
            public boolean invite(QrInvitationAdapter.Invitation request) {
                assertEquals(owner,request.viewer);
                assertEquals(id,request.verified.peer);
                assertNotNull(request.operation);
                invitations++;
                return true;
            }
        },() -> now);
        assertTrue(qr.availableFor(owner));
        assertFalse(qr.availableFor(new Scope(owner.account(), randomUUID(), owner.sessionId())));
        assertFalse(qr.availableFor(new Scope(owner.account(), owner.epoch(), randomUUID())));
        assertNull(qr.inspect("https://example.invalid"));
        var first = qr.inspect("fixture");
        assertEquals(0,invitations);
        assertTrue(qr.confirm(first));
        assertFalse(qr.confirm(first));
        var expired = qr.inspect("fixture");
        now = 10;
        assertFalse(qr.confirm(expired));
        now = 2;
        var stale = qr.inspect("fixture");
        current = new Scope(owner.account(),randomUUID(),randomUUID());
        assertFalse(qr.confirm(stale));
        assertEquals(1,invitations);
    }

    @Test public void identityOnlyDoesNotOfferAnInvitationOrReuseADismissedPreview() {
        boolean[] allowed = {false};
        var qr = new QrInvitationAdapter(owner, () -> current, new QrInvitationAdapter.Verifier() {
            public QrInvitationAdapter.Identity verify(Scope viewer, String raw) {
                return new QrInvitationAdapter.Identity(id, 100);
            }
            public boolean identityEnabled(Scope viewer) { return true; }
            public boolean invitationsEnabled(Scope viewer) { return allowed[0]; }
            public boolean invite(QrInvitationAdapter.Invitation request) { invitations++; return true; }
        }, () -> now);
        var readOnly = qr.inspect("identity");
        assertNotNull(readOnly);
        assertFalse(qr.canInvite(readOnly));
        qr.discard(readOnly);
        allowed[0] = true;
        assertFalse(qr.confirm(readOnly));
        var first = qr.inspect("first");
        var next = qr.inspect("second");
        qr.discard(first);
        assertTrue(qr.canInvite(next));
        allowed[0] = false;
        assertFalse(qr.confirm(next));
        allowed[0] = true;
        assertFalse(qr.confirm(next));
        assertEquals(0, invitations);
    }

    @Test public void verifierAloneDoesNotEnableQr() {
        var qr = new QrInvitationAdapter(owner,() -> current,new QrInvitationAdapter.Verifier() {
            public QrInvitationAdapter.Identity verify(Scope viewer,String opaque) { fail(); return null; }
            public boolean invite(QrInvitationAdapter.Invitation command) { fail(); return false; }
        },() -> now);
        assertFalse(qr.available());
        assertNull(qr.inspect("fixture"));
    }

    @Test public void workSnapshotDoesNotCrossEpochOrMutateMessageProgress() {
        var inbox = new PremiumInboxState(owner);
        var first = row();
        inbox.snapshot(owner,"7",Collections.singletonList(first));
        var work = new WorkClassification(owner, () -> current);
        var events = new ArrayList<java.util.function.Consumer<WorkSyncAdapter.Snapshot>>();
        int[] stops = {0};
        var changes = new ArrayList<WorkSyncAdapter.Change>();
        var source = new WorkSyncAdapter.Source() {
            public boolean submit(Scope scope,WorkSyncAdapter.Change change) {
                return changes.add(change);
            }
            public boolean enabled(Scope scope) { return owner.equals(scope); }
            public Runnable subscribe(Scope scope,String revision,
                    java.util.function.Consumer<WorkSyncAdapter.Snapshot> receive) {
                events.add(receive);
                return () -> stops[0]++;
            }
        };
        var sync = new WorkSyncAdapter(owner,() -> current,work,source,() -> {});
        sync.bind(inbox);
        var callback = events.get(0);
        var ids = Collections.singletonList(id);
        callback.accept(new WorkSyncAdapter.Snapshot(owner,"6",2,ids));
        assertFalse(work.available());
        callback.accept(new WorkSyncAdapter.Snapshot(owner,"7",4,ids));
        assertTrue(work.contains(inbox,first));
        assertEquals(Integer.valueOf(1),first.unreadCount());
        assertNull(first.readThrough());
        assertSame(first,inbox.rows(Filter.ALL).get(0));
        assertTrue(sync.set(first,false));
        var op = changes.get(0);
        assertEquals(4,op.expectedRevision);
        assertEquals(first.directAuthorityId(),op.authorityId);
        assertFalse(sync.set(first,false));
        assertTrue(sync.retry(op));
        assertSame(op,changes.get(1));
        assertTrue(work.contains(inbox,first));
        sync.conflict(op);
        assertFalse(sync.retry(op));
        assertFalse(work.available());
        events.get(1).accept(new WorkSyncAdapter.Snapshot(owner,"7",8,Collections.emptyList()));
        assertTrue(work.available());
        assertFalse(work.contains(inbox,first));
        assertTrue(sync.set(first,true));
        events.get(1).accept(new WorkSyncAdapter.Snapshot(owner,"7",9,ids));
        assertTrue(work.contains(inbox,first));
        assertFalse(sync.retry(changes.get(2)));
        sync.invalidate();
        sync.bind(inbox);
        callback.accept(new WorkSyncAdapter.Snapshot(owner,"7",5,ids));
        assertFalse(work.available());
        current = new Scope(owner.account(),randomUUID(),randomUUID());
        events.get(2).accept(new WorkSyncAdapter.Snapshot(owner,"7",10,ids));
        assertFalse(work.available());
        assertEquals(3,stops[0]);
        assertTrue(inbox.owns(owner,first));
    }

    private Summary row() {
        return new Summary(id,Type.DIRECT,"Work",null,Instant.EPOCH,"1","3",randomUUID(),null,null,1,null);
    }

    @Test public void classificationRequiresCurrentSnapshotAndExactGrant() {
        var state = new PremiumInboxState(owner);
        var work = new WorkClassification(owner, () -> current);
        var first = row();
        state.snapshot(owner,"1",Collections.singletonList(first));
        assertFalse(work.contains(state,first));
        Object ticket = work.ticket();
        assertTrue(work.replace(ticket,owner,4,state,Collections.singletonList(first)));
        assertTrue(work.contains(state,first));
        assertFalse(work.replace(ticket,owner,3,state,Collections.emptyList()));
        var next = row();
        state.snapshot(owner,"2",Collections.singletonList(next));
        assertFalse(work.contains(state,next));
        assertFalse(work.contains(state,first));
        work.invalidate();
        assertFalse(work.replace(ticket,owner,5,state,Collections.singletonList(next)));
        assertTrue(work.replace(work.ticket(),owner,5,state,Collections.singletonList(next)));
        current = null;
        assertFalse(work.contains(state,next));
        current = owner;
        assertFalse(work.available());
    }
}
