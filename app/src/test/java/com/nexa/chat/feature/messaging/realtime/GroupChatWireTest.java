package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.HttpUrl;
import okio.Buffer;
import org.junit.Test;

public class GroupChatWireTest {
    private static final HttpUrl ORIGIN = HttpUrl.get("https://fixture.test/");
    private static final UUID C = UUID.randomUUID();
    private static final UUID PENDING = UUID.randomUUID();
    private static final UUID MESSAGE = UUID.randomUUID();

    @Test public void constructsGroupSendWithoutDirectAuthorityAndPreservesBody() throws Exception {
        var send = new GroupChatWire.Send(C, PENDING, "  exact fixture  ");
        var request = send.restRequest(ORIGIN);
        var sink = new Buffer();
        request.body().writeTo(sink);
        var payload = JsonParser.parseString(sink.readUtf8()).getAsJsonObject();
        assertEquals(2, payload.size());
        assertEquals("  exact fixture  ", payload.get("body").getAsString());
        assertEquals(PENDING.toString(), payload.get("clientMessageId").getAsString());
        assertEquals("/api/v1/groups/" + C + "/messages", request.url().encodedPath());
        var frame = JsonParser.parseString(send.frame()).getAsJsonObject();
        assertEquals("group.message.send", frame.get("type").getAsString());
        assertEquals(C.toString(), frame.get("conversationId").getAsString());
        assertEquals(payload, frame.getAsJsonObject("payload"));
    }

    @Test public void rejectsBlankAndNulGroupBodiesAtTheWireBoundary() {
        assertThrows(IllegalArgumentException.class, () -> new GroupChatWire.Send(C, PENDING, "\t\n "));
        assertThrows(IllegalArgumentException.class, () -> new GroupChatWire.Send(C, PENDING, "body\0NUL"));
    }

    @Test public void bindsV2SendToTheResolvedPeriodAndSubscription() {
        UUID period = UUID.randomUUID(), generation = UUID.randomUUID(), subscription = UUID.randomUUID();
        var send = new GroupChatWire.Send(C, PENDING, "body");
        var frame = JsonParser.parseString(send.frameV2(period, generation, subscription)).getAsJsonObject();
        assertEquals(2, frame.get("schemaVersion").getAsInt());
        assertEquals("group.message.send", frame.get("type").getAsString());
        assertEquals(C.toString(), frame.get("conversationId").getAsString());
        assertEquals(generation.toString(), frame.get("connectionGeneration").getAsString());
        assertEquals(subscription.toString(), frame.get("subscriptionId").getAsString());
        assertEquals(period.toString(), frame.getAsJsonObject("payload").get("membershipPeriodId").getAsString());
        assertEquals(PENDING.toString(), frame.getAsJsonObject("payload").get("clientMessageId").getAsString());
        assertEquals(send.frameV2(period, generation, subscription), send.frameV2(period, generation, subscription));
        assertEquals(1, JsonParser.parseString(send.frame()).getAsJsonObject().get("schemaVersion").getAsInt());
    }

    @Test public void admitsOnlyPersistedMatchingGroupAckFromCurrentGeneration() throws Exception {
        var active = new AtomicBoolean(true);
        var delivery = new GroupChatWire.Delivery(C, active::get);
        UUID old = UUID.randomUUID(), current = UUID.randomUUID();
        delivery.bindGeneration(old);
        delivery.bindGeneration(current);
        String valid = frame("group.message.ack", C, "{\"messageId\":\"" + MESSAGE
                + "\",\"clientMessageId\":\"" + PENDING + "\",\"persisted\":true,\"serverSequence\":\"2\"}");
        assertNull(delivery.ack(old, valid, PENDING));
        assertNull(delivery.ack(current, valid, UUID.randomUUID()));
        assertNull(delivery.ack(current, valid.replace("group.message.ack", "message.ack"), PENDING));
        assertNull(delivery.ack(current, valid.replace(C.toString(), UUID.randomUUID().toString()), PENDING));
        assertThrows(IOException.class, () -> delivery.ack(current, valid.replace("true", "false"), PENDING));
        assertEquals(MESSAGE, delivery.ack(current, valid, PENDING).messageId);
        active.set(false);
        assertNull(delivery.ack(current, valid, PENDING));
    }

    @Test public void preservesOpaqueHistoryCursorAndDeduplicatesLiveAcrossGenerations() throws Exception {
        String message = "{\"messageId\":\"" + MESSAGE + "\",\"conversationId\":\"" + C
                + "\",\"senderUserId\":\"" + UUID.randomUUID()
                + "\",\"serverSequence\":\"2\",\"createdAt\":\"2026-12-08T03:00:00Z\","
                + "\"messageType\":\"TEXT\",\"body\":\"fixture\"}";
        var history = GroupChatWire.History.parse(C, "{\"items\":[" + message + "],\"nextCursor\":\"+/=\"}");
        assertEquals("+/=", history.nextCursor);
        var request = GroupChatWire.historyRequest(ORIGIN, C, history.nextCursor, 50);
        assertEquals("+/=", request.url().queryParameter("cursor"));
        assertEquals("50", request.url().queryParameter("limit"));
        assertThrows(IllegalArgumentException.class, () -> GroupChatWire.historyRequest(ORIGIN, C, null, 101));
        var delivery = new GroupChatWire.Delivery(C, () -> true);
        UUID old = UUID.randomUUID(), current = UUID.randomUUID();
        delivery.bindGeneration(old);
        assertTrue(delivery.admit(old, history.items.get(0)));
        delivery.bindGeneration(current);
        UUID subscription = UUID.randomUUID();
        String live = liveFrame(current, subscription, message);
        assertNull(delivery.live(current, live));
        assertFalse(delivery.bindSubscription(old, subscription));
        assertTrue(delivery.bindSubscription(current, subscription));
        assertNull(delivery.live(old, live));
        assertNull(delivery.live(current, live));
        String next = live.replace(MESSAGE.toString(), UUID.randomUUID().toString());
        assertNull(delivery.live(current, next.replace(current.toString(), old.toString())));
        assertNull(delivery.live(current, next.replace(subscription.toString(), UUID.randomUUID().toString())));
        assertNotNull(delivery.live(current, next));
        assertNull(delivery.live(current, next));
        UUID replacement = UUID.randomUUID();
        assertTrue(delivery.bindSubscription(current, replacement));
        String fresh = live.replace(MESSAGE.toString(), UUID.randomUUID().toString());
        assertNull(delivery.live(current, fresh));
        assertNotNull(delivery.live(current, fresh.replace(subscription.toString(), replacement.toString())));
        delivery.clear();
        assertNull(delivery.live(current, fresh));
    }

    private static String liveFrame(UUID generation, UUID subscription, String payload) {
        var event = JsonParser.parseString(frame("group.message.live", C, payload)).getAsJsonObject();
        event.addProperty("connectionGeneration", generation.toString());
        event.addProperty("subscriptionId", subscription.toString());
        return event.toString();
    }

    @Test public void subscriptionClosedCannotRetireAReplacementBinding() throws Exception {
        var delivery = new GroupChatWire.Delivery(C, () -> true);
        UUID oldGeneration = UUID.randomUUID(), generation = UUID.randomUUID();
        UUID oldSubscription = UUID.randomUUID(), subscription = UUID.randomUUID();
        delivery.bindGeneration(generation);
        assertTrue(delivery.bindSubscription(generation, oldSubscription));
        assertTrue(delivery.bindSubscription(generation, subscription));
        String closed = "{\"type\":\"subscription.closed\",\"connectionGeneration\":\""
                + generation + "\",\"subscriptionId\":\"" + subscription + "\"}";
        assertFalse(delivery.subscriptionClosed(oldGeneration, closed));
        assertFalse(delivery.subscriptionClosed(generation,
                closed.replace(generation.toString(), oldGeneration.toString())));
        assertFalse(delivery.subscriptionClosed(generation,
                closed.replace(subscription.toString(), oldSubscription.toString())));
        String live = liveFrame(generation, subscription, messageWithSequence("2"));
        assertNotNull(delivery.live(generation, live));
        assertTrue(delivery.subscriptionClosed(generation, closed));
        assertFalse(delivery.subscriptionClosed(generation, closed));
        assertNull(delivery.live(generation, live.replace(MESSAGE.toString(), UUID.randomUUID().toString())));
    }

    @Test public void readsOnlyPositiveSignedLongSequencesAcrossAckLiveAndHistory() throws Exception {
        var delivery = new GroupChatWire.Delivery(C, () -> true);
        UUID generation = UUID.randomUUID(), subscription = UUID.randomUUID();
        delivery.bindGeneration(generation);
        assertTrue(delivery.bindSubscription(generation, subscription));
        String max = Long.toString(Long.MAX_VALUE);
        String overflow = "9223372036854775808";
        String ack = frame("group.message.ack", C, "{\"messageId\":\"" + MESSAGE
                + "\",\"clientMessageId\":\"" + PENDING + "\",\"persisted\":true,\"serverSequence\":\"" + max + "\"}");
        assertEquals(max, delivery.ack(generation, ack, PENDING).serverSequence);
        assertThrows(IOException.class, () -> delivery.ack(generation, ack.replace(max, overflow), PENDING));
        assertThrows(IOException.class, () -> delivery.live(generation,
                liveFrame(generation, subscription, messageWithSequence(overflow))));
        assertEquals(max, delivery.live(generation, liveFrame(generation, subscription,
                messageWithSequence(max))).serverSequence);
        String history = "{\"items\":[" + messageWithSequence(overflow) + "],\"nextCursor\":null}";
        assertThrows(IOException.class, () -> GroupChatWire.History.parse(C, history));
        assertEquals(max, GroupChatWire.History.parse(C, history.replace(overflow, max)).items.get(0).serverSequence);
    }

    @Test public void replyTargetIsCanonicalAndConsistentAcrossHistoryAndLive() throws Exception {
        var target = UUID.randomUUID();
        String message = messageWithSequence("8").replace("\"body\":", "\"replyToMessageId\":\"" + target + "\",\"body\":");
        var history = GroupChatWire.History.parse(C, "{\"items\":[" + message + "],\"nextCursor\":null}");
        assertEquals(target, history.items.get(0).replyToMessageId);
        var generation = UUID.randomUUID();
        var subscription = UUID.randomUUID();
        var delivery = new GroupChatWire.Delivery(C, () -> true);
        delivery.bindGeneration(generation);
        assertTrue(delivery.bindSubscription(generation, subscription));
        assertEquals(target, delivery.live(generation, liveFrame(generation, subscription, message)).replyToMessageId);
        assertNull(GroupChatWire.optionalId(JsonParser.parseString(message.replace("replyToMessageId", "replyToId"))
                .getAsJsonObject(), "replyToMessageId"));
        assertNull(GroupChatWire.optionalId(JsonParser.parseString(message.replace(target.toString(), "1-1-1-1-1"))
                .getAsJsonObject(), "replyToMessageId"));
    }

    private static String messageWithSequence(String sequence) {
        return "{\"messageId\":\"" + MESSAGE + "\",\"conversationId\":\"" + C
                + "\",\"senderUserId\":\"" + UUID.randomUUID() + "\",\"serverSequence\":\"" + sequence
                + "\",\"createdAt\":\"2026-12-08T03:00:00Z\",\"messageType\":\"TEXT\",\"body\":\"fixture\"}";
    }

    private static String frame(String type, UUID conversation, String payload) {
        return "{\"type\":\"" + type + "\",\"schemaVersion\":1,\"conversationId\":\""
                + conversation + "\",\"payload\":" + payload + "}";
    }
}
