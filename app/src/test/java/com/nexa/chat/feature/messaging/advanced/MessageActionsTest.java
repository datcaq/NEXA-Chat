package com.nexa.chat.feature.messaging.advanced;

import static org.junit.Assert.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import org.junit.Test;

public class MessageActionsTest {
    private final Scope session = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final ChatAdmission scope = new ChatAdmission(session, Type.DIRECT, UUID.randomUUID(), UUID.randomUUID(), 9);
    private ChatAdmission current = scope;
    private final UUID original = UUID.randomUUID(), response = UUID.randomUUID();
    private final List<MessageActions.Pending> sends = new ArrayList<>();
    private final List<UUID> reactions = new ArrayList<>();
    private final MessageActions actions = new MessageActions(scope, () -> current, sends::add,
            (owner, key, id, emoji, revision) -> reactions.add(key), List.of("👍", "😮"));

    @Test public void onlyCurrentVisibleReferencesAndNoQuoteAfterDeletion() {
        var source = actions.row(original, null, null);
        var reply = actions.row(response, original, null);
        assertTrue(actions.live(reply));
        assertNull(actions.target(response));
        assertTrue(actions.live(source));
        assertEquals(original, actions.target(response));
        assertFalse(actions.live(reply));
        actions.select(original);
        assertTrue(actions.submit("reply"));
        actions.hide(scope, original);
        assertNull(actions.target(response));
        assertNull(actions.pending());
        assertFalse(actions.retry());
        assertFalse(actions.live(source));
        assertTrue(actions.history(scope, List.of(source, reply)));
        assertNull(actions.target(response));
    }

    @Test public void ackHistoryAndLiveReconcileInEitherOrder() {
        actions.live(actions.row(original, null, null));
        actions.select(original);
        assertTrue(actions.submit("answer"));
        var pending = actions.pending();
        assertEquals(original, pending.replyToMessageId);
        assertTrue(actions.retry());
        assertSame(pending, sends.get(1));
        actions.ack(scope, UUID.randomUUID(), response);
        assertSame(pending, actions.pending());
        actions.ack(scope, pending.clientMessageId, response);
        assertFalse(actions.retry());
        assertFalse(actions.contains(response));
        actions.live(actions.row(response, original, null));
        assertNull(actions.pending());
        actions.select(original);
        actions.submit("another");
        var second = actions.pending();
        UUID id = UUID.randomUUID();
        actions.history(scope, List.of(actions.row(original, null, null),
                actions.row(id, original, second.clientMessageId)));
        assertNull(actions.pending());
        actions.ack(scope, second.clientMessageId, id);
        assertEquals(original, actions.target(id));
    }

    @Test public void foreignAccountConversationGrantRevisionAndReconnectAreFenced() {
        for (var foreign : List.of(
                new ChatAdmission(session, Type.DIRECT, UUID.randomUUID(), scope.lineage, 9),
                new ChatAdmission(session, Type.DIRECT, scope.conversation, UUID.randomUUID(), 9),
                new ChatAdmission(session, Type.DIRECT, scope.conversation, scope.lineage, 10),
                new ChatAdmission(session, Type.DIRECT, scope.conversation, scope.lineage, 9),
                new ChatAdmission(new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                        Type.DIRECT, scope.conversation, scope.lineage, 9))) {
            assertFalse(actions.live(new MessageActions.Row(foreign, original, null, null)));
            assertFalse(actions.history(foreign, List.of()));
            assertFalse(actions.history(scope, List.of(new MessageActions.Row(foreign, original, null, null))));
        }
        actions.live(actions.row(original, null, null));
        actions.select(original);
        current = new ChatAdmission(session, Type.DIRECT, scope.conversation, scope.lineage, 9);
        assertFalse(actions.submit("old"));
        assertTrue(sends.isEmpty());
        current = scope;
        assertFalse(actions.contains(original));
    }

    @Test public void reactionsDedupeAndRejectStaleHistoryAndForeignAggregates() {
        var repository = actions.reactions;
        UUID event = UUID.randomUUID();
        var initial = repository.decode(original, "4", Map.of("👍", "2"), "👍");
        assertFalse(repository.merge(scope, null, initial));
        actions.live(actions.row(original, null, null));
        assertTrue(repository.merge(scope, null, initial));
        assertTrue(repository.toggle(original, "👍"));
        assertFalse(repository.toggle(original, "👍"));
        assertFalse(repository.toggle(original, "🚀"));
        var fresh = repository.decode(original, "7", Map.of("👍", "1"), null);
        assertTrue(repository.merge(scope, event, fresh));
        assertFalse(repository.merge(scope, event, repository.decode(original, "8", Map.of(), null)));
        assertFalse(repository.merge(scope, null, initial));
        assertSame(fresh, repository.get(original));
        assertEquals(1, reactions.size());
        var other = new ChatAdmission(session, Type.GROUP, scope.conversation, UUID.randomUUID(), 9);
        assertFalse(repository.merge(other, UUID.randomUUID(), fresh));
        var foreign = new MessageActions(other, () -> other, null, null, List.of("👍"));
        assertFalse(repository.merge(scope, UUID.randomUUID(),
                foreign.reactions.decode(original, "99", Map.of("👍", "10"), null)));
        actions.hide(scope, original);
        assertNull(repository.get(original));
        assertFalse(repository.toggle(original, "👍"));
    }

    @Test public void invalidAggregateAndCapabilityOff() {
        var repo = actions.reactions;
        for (String count : List.of("0", "-1", "01", "2147483648"))
            assertThrows(IllegalArgumentException.class, () -> repo.decode(original, "1", Map.of("👍", count), null));
        assertThrows(IllegalArgumentException.class, () -> repo.decode(original, "1", Map.of("🚀", "1"), null));
        assertThrows(IllegalArgumentException.class, () -> repo.decode(original, "01", Map.of(), null));
        var off = new MessageActions(scope, () -> scope, null, null, List.of());
        off.live(off.row(original, null, null));
        off.select(original);
        assertFalse(off.submit("unavailable"));
        assertFalse(off.reactions.toggle(original, "👍"));
    }

    @Test public void logoutPurgesPendingAndReactionState() {
        actions.live(actions.row(original, null, null));
        actions.reactions.merge(scope, null, actions.reactions.decode(original, "1", Map.of("😮", "1"), null));
        actions.select(original);
        actions.submit("private");
        current = null;
        assertNull(actions.pending());
        assertNull(actions.selected());
        assertNull(actions.reactions.get(original));
        assertFalse(actions.retry());
    }
}
