package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class DirectChatPresentationStateTest {
    @Test public void repeatedReattachmentPreservesDraftAndDoesNotReconnectOrResend() {
        var state = new DirectChatPresentationState(() -> true);
        var reconnects = new AtomicInteger();
        var removed = new AtomicInteger();
        var pending = new PendingDirectSend();
        var frozen = pending.begin(UUID.randomUUID(), "exact frozen body");
        state.edit("another unsent draft");
        Runnable first = removed::incrementAndGet;
        assertTrue(state.attach(first));
        state.startOnce(reconnects::incrementAndGet);

        for (int recreation = 0; recreation < 3; recreation++) {
            Runnable next = removed::incrementAndGet;
            assertTrue(state.attach(next));
            assertFalse(state.accepts(first));
            assertTrue(state.accepts(next));
            state.startOnce(reconnects::incrementAndGet);
            assertEquals("another unsent draft", state.draft());
            assertSame(frozen, pending.operation());
        }

        assertEquals(3, removed.get());
        assertEquals(1, reconnects.get());
        assertTrue(pending.settle(frozen.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        assertFalse(pending.settle(frozen.clientMessageId(), DirectRealtimeClient.Settlement.SENT));
        assertEquals("another unsent draft", state.draft());
    }

    @Test public void retiredCallbackCannotDetachReplacementOrRestartTransport() {
        var state = new DirectChatPresentationState(() -> true);
        var detached = new AtomicInteger();
        Runnable old = detached::incrementAndGet;
        Runnable replacement = detached::incrementAndGet;
        assertTrue(state.attach(old));
        state.detach();
        assertEquals(1, detached.get());
        assertTrue(state.attach(replacement));
        state.release(old);
        assertFalse(state.accepts(old));
        assertTrue(state.accepts(replacement));
        state.detach();
        assertEquals(2, detached.get());
        assertFalse(state.accepts(replacement));
    }

    @Test public void retirementRejectsReattachAndClearsPrivateDraft() {
        var current = new AtomicBoolean(true);
        var state = new DirectChatPresentationState(current::get);
        var detached = new AtomicInteger();
        Runnable owner = detached::incrementAndGet;
        assertTrue(state.attach(owner));
        state.edit("private draft");
        current.set(false);
        assertFalse(state.accepts(owner));
        assertFalse(state.attach(() -> fail("Retired scope attached")));
        state.startOnce(() -> fail("Retired scope connected"));
        assertEquals("", state.draft());
        state.clear();
        assertEquals(1, detached.get());
        current.set(true);
        assertFalse(state.accepts(owner));
        assertEquals("", state.draft());
    }
}
