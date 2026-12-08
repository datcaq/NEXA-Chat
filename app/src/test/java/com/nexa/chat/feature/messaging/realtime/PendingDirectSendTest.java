package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;

import java.util.UUID;
import org.junit.Test;

public class PendingDirectSendTest {
    @Test public void ambiguousSendKeepsFrozenIdentityAndRequiresMatchingSettlement() {
        var pending = new PendingDirectSend();
        UUID grant = UUID.randomUUID();
        var frozen = pending.begin(grant, "exact text");
        assertEquals(DirectRealtimeClient.Settlement.PENDING, pending.settlement());
        assertTrue(pending.settle(frozen.clientMessageId(), DirectRealtimeClient.Settlement.AMBIGUOUS));
        assertSame(frozen, pending.operation());
        assertEquals(grant, pending.operation().directAuthorityId());
        assertEquals("exact text", pending.operation().body());
        assertFalse(pending.settle(UUID.randomUUID(), DirectRealtimeClient.Settlement.SENT));
        assertSame(frozen, pending.operation());
        assertTrue(pending.settle(frozen.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        assertNull(pending.operation());
        assertFalse(pending.settle(frozen.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        assertEquals(DirectRealtimeClient.Settlement.SENT, pending.settlement());
    }

    @Test public void clearingScopeFencesOldOperationSettlement() {
        var pending = new PendingDirectSend();
        var retired = pending.begin(UUID.randomUUID(), "old account");
        pending.clear();
        assertNull(pending.operation());
        assertNull(pending.settlement());
        var current = pending.begin(UUID.randomUUID(), "new account");
        assertFalse(pending.settle(retired.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        assertSame(current, pending.operation());
    }
}
