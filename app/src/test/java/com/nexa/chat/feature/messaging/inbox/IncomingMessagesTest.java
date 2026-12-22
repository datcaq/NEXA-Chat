package com.nexa.chat.feature.messaging.inbox;

import static org.junit.Assert.*;
import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.time.Instant;
import java.util.UUID;
import org.junit.Test;

public class IncomingMessagesTest implements IncomingMessages.Presenter {
    private final UUID account = UUID.randomUUID(), room = UUID.randomUUID(), gen = UUID.randomUUID();
    private final Scope owner = new Scope(account, UUID.randomUUID(), UUID.randomUUID());
    private Scope current = owner;
    private final IncomingMessages events = new IncomingMessages(owner, () -> current, this);
    private int shown, cleared;
    private boolean suppressed;
    public boolean suppressed(Scope scope, Summary row) { return suppressed; }
    public void show(Scope scope, Summary row) { assertEquals(owner, scope); shown++; }
    public void clear(Scope scope) { assertEquals(owner, scope); cleared++; }

    private Summary row(Type type, int sequence, boolean own, Integer unread) {
        return new Summary(room, type, null, null, Instant.EPOCH, "1", "1",
                type == Type.DIRECT ? gen : null, type == Type.GROUP ? gen : null,
                new Preview(UUID.randomUUID(), Integer.toString(sequence), own, null, "TEXT", null),
                unread, null);
    }

    @Test public void scopedWireProjectionPreservesNullableDisclosureAndLargeSequence() throws Exception {
        var input = com.google.gson.JsonParser.parseString(PremiumInboxWireTest.ROW).getAsJsonObject();
        input.addProperty("unreadCount", 1);
        input.getAsJsonObject("lastVisibleMessage").addProperty("sequence", "9223372036854775808");
        var page = PremiumInboxWire.page(PremiumInboxWireTest.page(input.toString()));
        var row = page.rows.get(0);
        assertNull(row.title());
        assertNull(row.lastVisibleMessage().senderDisplayName());
        events.accept(row);
        events.accept(row);
        assertEquals(1, shown);
    }

    @Test public void replayAndOlderUpdatesStaySilent() {
        var row = row(Type.DIRECT, 2, false, 1);
        events.accept(row);
        events.accept(row);
        events.accept(row(Type.DIRECT, 1, false, 1));
        assertEquals(1, shown);
    }

    @Test public void groupSuppressionSurvivesLeavingRoom() {
        suppressed = true;
        var row = row(Type.GROUP, 1, false, 1);
        events.accept(row);
        suppressed = false;
        events.accept(row);
        assertEquals(0, shown);
        events.accept(row(Type.GROUP, 2, false, 2));
        assertEquals(1, shown);
    }

    @Test public void ownReadAndUnknownNeverNotify() {
        events.accept(row(Type.DIRECT, 1, true, 1));
        events.accept(row(Type.DIRECT, 2, false, 0));
        events.accept(row(Type.GROUP, 3, false, null));
        assertEquals(0, shown);
    }

    @Test public void retiredSessionClearsOnceAndRejectsLateResults() {
        current = new Scope(account, UUID.randomUUID(), UUID.randomUUID());
        events.accept(row(Type.DIRECT, 1, false, 1));
        events.close();
        current = owner;
        events.accept(row(Type.DIRECT, 2, false, 1));
        assertEquals(0, shown);
        assertEquals(1, cleared);
    }

    @Test public void hintRequiresCurrentRecipientAndGeneration() {
        var o = new JsonObject();
        assertNull(IncomingMessages.hint(o, gen, account));
        o.addProperty("type", "message.incoming");
        o.addProperty("schemaVersion", 1);
        o.addProperty("connectionGeneration", gen.toString());
        o.addProperty("recipientId", account.toString());
        o.addProperty("senderId", UUID.randomUUID().toString());
        o.addProperty("conversationId", room.toString());
        assertEquals(room, IncomingMessages.hint(o, gen, account));
        // A second message from the same sender produces an identical hint.
        assertEquals(room, IncomingMessages.hint(o, gen, account));
        var extra = o.deepCopy();
        extra.addProperty("body","unexpected");
        assertNull(IncomingMessages.hint(extra, gen, account));
        var wrongVersion = o.deepCopy();
        wrongVersion.addProperty("schemaVersion", "1");
        assertNull(IncomingMessages.hint(wrongVersion, gen, account));
        assertNull(IncomingMessages.hint(o, UUID.randomUUID(), account));
        assertNull(IncomingMessages.hint(o, gen, UUID.randomUUID()));
        o.addProperty("senderId", account.toString());
        assertNull(IncomingMessages.hint(o, gen, account));
    }
}
