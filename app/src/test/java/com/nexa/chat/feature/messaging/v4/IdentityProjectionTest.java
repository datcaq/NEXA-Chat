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
            public boolean invite(Scope session,QrInvitationAdapter.Identity peer,UUID operation) {
                assertEquals(owner,session);
                invitations++;
                return true;
            }
        },() -> now);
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
