package com.nexa.chat.feature.messaging.inbox;

import static org.junit.Assert.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.Test;

public class PremiumInboxStateTest {
    private final PremiumInboxState.Scope scope = new PremiumInboxState.Scope(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final UUID directAuthority = UUID.randomUUID();
    private PremiumInboxState.Summary row(UUID id, String rev, String visibility,
                                           Integer unread, String time) {
        return new PremiumInboxState.Summary(id, PremiumInboxState.Type.DIRECT, "Visible name", null,
                Instant.parse(time), rev, visibility, directAuthority, null, null, unread, null);
    }
    @Test public void snapshotSortAndUnknownUnread() {
        var state = new PremiumInboxState(scope);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertTrue(state.snapshot(scope, "1", List.of(
                row(a, "1", "1", null, "2026-01-01T00:00:00Z"),
                row(b, "1", "1", 2, "2026-01-02T00:00:00Z"))));
        assertEquals(b, state.rows(PremiumInboxState.Filter.ALL).get(0).conversationId());
        assertEquals(1, state.rows(PremiumInboxState.Filter.UNREAD).size());
        assertEquals(b, state.rows(PremiumInboxState.Filter.UNREAD).get(0).conversationId());
    }
    @Test public void eventDedupAndRevisionGapInvalidate() {
        var state = new PremiumInboxState(scope);
        UUID conversation = UUID.randomUUID(), event = UUID.randomUUID();
        state.snapshot(scope, "10", List.of(row(conversation, "2", "1", 0, "2026-01-01T00:00:00Z")));
        var next = row(conversation, "3", "1", 3, "2026-01-02T00:00:00Z");
        assertEquals(PremiumInboxState.Update.APPLIED, state.delta(scope, event, "10", "11", next));
        assertEquals(PremiumInboxState.Update.DUPLICATE, state.delta(scope, event, "10", "11", next));
        assertEquals(3, (int) state.rows(PremiumInboxState.Filter.ALL).get(0).unreadCount());
        assertEquals(PremiumInboxState.Update.INVALIDATED,
                state.delta(scope, UUID.randomUUID(), "13", "14", next));
        assertFalse(state.valid());
        assertTrue(state.rows(PremiumInboxState.Filter.ALL).isEmpty());
    }
    @Test public void scopeAndVisibilityCannotCross() {
        var state = new PremiumInboxState(scope);
        UUID conversation = UUID.randomUUID();
        state.snapshot(scope, "1", List.of(row(conversation, "2", "1", null, "2026-01-01T00:00:00Z")));
        var foreign = new PremiumInboxState.Scope(UUID.randomUUID(), scope.epoch(), scope.sessionId());
        assertEquals(PremiumInboxState.Update.INVALIDATED,
                state.delta(foreign, UUID.randomUUID(), "1", "2",
                        row(conversation, "3", "1", 1, "2026-01-02T00:00:00Z")));
        assertTrue(state.valid());
        assertEquals(PremiumInboxState.Update.INVALIDATED,
                state.delta(scope, UUID.randomUUID(), "1", "2",
                        row(conversation, "3", "2", 1, "2026-01-02T00:00:00Z")));
        assertTrue(state.rows(PremiumInboxState.Filter.ALL).isEmpty());
    }
    @Test public void badRevisionAndDuplicateSnapshotFailClosed() {
        var state = new PremiumInboxState(scope);
        UUID conversation = UUID.randomUUID();
        try { state.snapshot(scope, "01", List.of()); fail(); }
        catch (IllegalArgumentException expected) { }
        try { state.snapshot(scope, "1", List.of(
                row(conversation, "1", "1", 0, "2026-01-01T00:00:00Z"),
                row(conversation, "1", "1", 0, "2026-01-01T00:00:00Z"))); fail(); }
        catch (IllegalArgumentException expected) { }
        assertFalse(state.valid());
    }
    @Test public void directAuthorityChangeInvalidatesProjection() {
        var state = new PremiumInboxState(scope);
        UUID id = UUID.randomUUID();
        state.snapshot(scope, "1", List.of(row(id, "1", "1", null, "2026-01-01T00:00:00Z")));
        var changed = new PremiumInboxState.Summary(id, PremiumInboxState.Type.DIRECT,
                null, null, Instant.parse("2026-01-02T00:00:00Z"), "2", "1",
                UUID.randomUUID(), null, null, null, null);
        assertEquals(PremiumInboxState.Update.INVALIDATED,
                state.delta(scope, UUID.randomUUID(), "1", "2", changed));
        assertFalse(state.valid());
    }
    @Test public void authorityShapeMustMatchConversationType() {
        UUID id = UUID.randomUUID();
        try {
            new PremiumInboxState.Summary(id, PremiumInboxState.Type.DIRECT,
                null, null, Instant.EPOCH, "1", "1", null, null, null, null, null);
            fail("DIRECT without authority accepted");
        } catch (IllegalArgumentException expected) { }
        try {
            new PremiumInboxState.Summary(id, PremiumInboxState.Type.GROUP,
                null, null, Instant.EPOCH, "1", "1", directAuthority,
                UUID.randomUUID(), null, null, null);
            fail("GROUP with DIRECT authority accepted");
        } catch (IllegalArgumentException expected) { }
    }
}
