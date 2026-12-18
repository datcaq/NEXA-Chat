package com.nexa.chat.feature.messaging.inbox;

import static com.nexa.chat.feature.messaging.inbox.ReadCursorClientTest.*;
import static org.junit.Assert.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.Test;

public class PremiumEvidenceTest {
    private final Scope expected = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private Scope active = expected;

    @Test public void deliveryAndSeenAreIndependentAndDirectOnly() throws Exception {
        UUID id = UUID.randomUUID();
        var outgoing = Map.of(id, 9L);
        var direct = row(false);
        for (var reader : java.util.List.of(
                new DirectReceiptClient(expected, () -> active, direct, caps(true, false), outgoing),
                new DirectReceiptClient(expected, () -> active, row(true), caps(true, true), outgoing))) {
            reader.authenticatedRecipientAcknowledgment(direct, id, Instant.EPOCH);
            reader.committedRecipientCursor(direct, 10);
            assertNull(reader.seen(id));
            assertNull(reader.deliveredAt(id));
        }
        var receipt = new DirectReceiptClient(expected, () -> active, direct, caps(true, true), outgoing);
        receipt.committedRecipientCursor(direct, 8);
        assertNull(receipt.seen(id));
        receipt.committedRecipientCursor(direct, 9);
        receipt.committedRecipientCursor(direct, 1);
        assertTrue(receipt.seen(id));
        assertNull(receipt.deliveredAt(id));
        receipt.authenticatedRecipientAcknowledgment(direct, id, Instant.EPOCH);
        assertEquals(Instant.EPOCH, receipt.deliveredAt(id));
        active = null;
        assertNull(receipt.deliveredAt(id));
        active = expected;
        assertNull(receipt.seen(id));
    }

    @Test public void explicitReceiptEvidenceRequiresMatchingSessionAndOutgoingHistory() throws Exception {
        UUID message = UUID.randomUUID();
        var direct = row(false);
        var client = new DirectReceiptClient(expected, () -> active, direct, caps(true, true), Map.of(message, 4L));
        var ack = DirectReceiptClient.Evidence.recipientAck(message.toString(), "2026-12-18T00:00:00Z");
        var foreign = new Scope(expected.account(), expected.epoch(), UUID.randomUUID());
        client.merge(foreign, direct, ack);
        assertNull(client.deliveredAt(message));
        client.merge(expected, direct, ack);
        assertNotNull(client.deliveredAt(message));
        assertNull(client.seen(message));
        client.merge(expected, direct, DirectReceiptClient.Evidence.committedRead("4"));
        assertTrue(client.seen(message));
        assertThrows(IllegalArgumentException.class, () -> DirectReceiptClient.Evidence.committedRead("0"));
        assertThrows(IllegalArgumentException.class, () -> DirectReceiptClient.Evidence.committedRead("01"));
        client.close();
        assertNull(client.deliveredAt(message));
        assertNull(client.seen(message));
    }

    @Test public void negotiatedDeliveryOnlyInvalidatesAndRequiresSeparateApproval() throws Exception {
        var direct = row(false);
        var id = direct.conversationId();
        var lineage = direct.directAuthorityId();
        var caps = caps(true, true);
        var frame = new com.google.gson.JsonObject();
        frame.addProperty("eventId", UUID.randomUUID().toString());
        frame.addProperty("kind", "DELIVERY_CONFIRMED");
        frame.addProperty("conversationId", id.toString());
        frame.addProperty("conversationType", "DIRECT");
        frame.addProperty("lineage", lineage.toString());
        frame.addProperty("visibilityRevision", "2");
        frame.addProperty("revision", "9");
        var payload = new com.google.gson.JsonObject();
        payload.addProperty("messageId", UUID.randomUUID().toString());
        payload.addProperty("deliveredAt", "2026-12-18T00:00:00Z");
        frame.add("payload", payload);
        var events = new PremiumEvents(true);
        assertFalse(new PremiumEvents().invalidates(frame.toString(), true, caps, id, false, lineage, "2"));
        assertFalse(events.invalidates(frame.toString(), false, caps, id, false, lineage, "2"));
        assertTrue(events.invalidates(frame.toString(), true, caps, id, false, lineage, "2"));
        assertFalse(events.invalidates(frame.toString(), true, caps, id, false, lineage, "2"));
        frame.addProperty("eventId", UUID.randomUUID().toString());
        frame.addProperty("revision", "7");
        assertFalse(events.invalidates(frame.toString(), true, caps, id, false, lineage, "2"));
        frame.addProperty("conversationType", "GROUP");
        assertFalse(new PremiumEvents(true).invalidates(frame.toString(), true, caps, id, true, lineage, "2"));
    }

    @Test public void negotiationMustBeBilateral() {
        String key = "Sec-WebSocket-Protocol", value = "nexa.premium.v1";
        var request = new Request.Builder().url("https://example.invalid/realtime");
        var response = new Response.Builder().request(request.build()).protocol(Protocol.HTTP_1_1)
                .code(101).message("fixture");
        assertFalse(PremiumEvents.negotiated(response.build()));
        response.header(key, value);
        assertFalse(PremiumEvents.negotiated(response.build()));
        response.request(request.header(key, value).build());
        assertTrue(PremiumEvents.negotiated(response.build()));
        assertFalse(PremiumEvents.negotiated(response.header(key, "other").build()));
    }

    @Test public void invalidationsCannotCrossLineageOrConnection() throws Exception {
        var events = new PremiumEvents();
        var caps = caps(true, false);
        var direct = row(false);
        var id = direct.conversationId();
        var grant = direct.directAuthorityId();
        String json = "{\"kind\":\"SUMMARY_CHANGED\",\"eventId\":\"" + UUID.randomUUID()
                + "\",\"conversationType\":\"DIRECT\",\"conversationId\":\"" + id
                + "\",\"lineage\":\"" + grant + "\",\"visibilityRevision\":\"2\",\"revision\":\"7\",\"payload\":{}}";
        assertFalse(events.invalidates(json, false, caps, id, false, grant, "2"));
        assertFalse(events.invalidates(json, true, caps, id, false, UUID.randomUUID(), "2"));
        assertTrue(events.invalidates(json, true, caps, id, false, grant, "2"));
        assertFalse(events.invalidates(json, true, caps, id, false, grant, "2"));
        assertFalse(new PremiumEvents().invalidates(json, false, caps, id, false, grant, "2"));
    }
}
