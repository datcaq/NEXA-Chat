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
        String live = frame("group.message.live", C, message);
        assertNull(delivery.live(old, live));
        assertNull(delivery.live(current, live));
        String next = live.replace(MESSAGE.toString(), UUID.randomUUID().toString());
        assertNotNull(delivery.live(current, next));
        assertNull(delivery.live(current, next));
    }

    private static String frame(String type, UUID conversation, String payload) {
        return "{\"type\":\"" + type + "\",\"schemaVersion\":1,\"conversationId\":\""
                + conversation + "\",\"payload\":" + payload + "}";
    }
}
