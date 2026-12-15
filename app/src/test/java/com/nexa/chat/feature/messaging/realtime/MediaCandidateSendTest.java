package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import com.google.gson.*;
import java.time.Instant;
import java.util.*;
import org.junit.Test;

public class MediaCandidateSendTest {
    @Test public void reconnectRequiresExplicitReplayBeforeSettlement() {
        var response = result();
        scope.disconnect();
        var replacement = scope.admit(id(2), id(3));
        assertFalse(send.settle(replacement, 200, response));
        assertNotNull(send.attempt(replacement, now));
        assertFalse(send.settle(admission, 201, response));
        assertTrue(send.settle(replacement, 200, response));
    }
    private static UUID id(int n) { return UUID.fromString("00000000-0000-4000-8000-00000000000" + n); }
    private final DirectChatScope scope = new DirectChatScope(id(1), id(9), id(2), () -> true);
    private final DirectChatScope.Admission admission = scope.admit(id(2), id(3));
    private final LinkedHashMap<UUID,String> files = new LinkedHashMap<>();
    private final Instant now = Instant.EPOCH;
    private final MediaCandidateSend send;

    public MediaCandidateSendTest() {
        files.put(id(5), "a".repeat(64));
        files.put(id(6), "b".repeat(64));
        send = operation();
    }

    private MediaCandidateSend operation() {
        return new MediaCandidateSend(scope, id(1), id(2), id(3), id(4), files, now.plusSeconds(10));
    }

    @Test public void publishedVectorFrozenRetryAndExpiry() {
        assertEquals("adfcdbbe10d1d322c7036c32d63fabe66517fd791fe5c8643bf56250a8d2eb83", send.fingerprint);
        files.put(id(5), files.remove(id(5)));
        assertNotEquals(send.fingerprint, operation().fingerprint);
        var body = send.attempt(admission, now);
        assertEquals(5, body.size());
        assertEquals("", body.get("body").getAsString());
        assertEquals(id(5).toString(), body.getAsJsonArray("attachmentIds").get(0).getAsString());
        assertEquals(body, send.attempt(admission, now.plusSeconds(9)));
        assertNull(send.attempt(admission, now.plusSeconds(10)));
    }

    private JsonObject result() {
        var message = send.attempt(admission, now);
        message.remove("attachmentIds");
        message.remove("replyToMessageId");
        message.addProperty("senderId", id(1).toString());
        message.addProperty("conversationId", id(2).toString());
        message.addProperty("messageId", id(7).toString());
        message.addProperty("serverSequence", "1");
        message.addProperty("createdAt", "2026-01-01T00:00:00.000000Z");
        var items = new JsonArray();
        files.forEach((id, hash) -> {
            var item = new JsonObject();
            item.addProperty("attachmentId", id.toString());
            item.addProperty("checksum", hash);
            item.addProperty("originalFileName", "a.pdf");
            item.addProperty("mimeType", "application/pdf");
            item.addProperty("sizeBytes", 10);
            item.addProperty("mediaType", "FILE");
            items.add(item);
        });
        message.add("attachments", items);
        var ack = message.deepCopy();
        ack.remove("type");
        ack.remove("body");
        ack.addProperty("persisted", true);
        var response = new JsonObject();
        response.add("message", message);
        response.add("acknowledgement", ack);
        return response;
    }

    @Test public void atomicProjectionAndReplay() {
        var response = result();
        var ack = response.getAsJsonObject("acknowledgement");
        ack.addProperty("persisted", false);
        assertFalse(send.settle(admission, 201, response));
        ack.addProperty("persisted", true);
        ack.getAsJsonArray("attachments").remove(0);
        assertFalse(send.settle(admission, 201, response));
        var good = result();
        assertTrue(send.settle(admission, 201, good));
        assertTrue(send.settle(admission, 200, good));
        assertNull(send.attempt(admission, now));
        var live = good.getAsJsonObject("message");
        assertEquals(files, MediaCandidateSend.attachments(live));
        live.remove("clientMessageId");
        live.remove("conversationId");
        assertEquals(files, MediaCandidateSend.attachments(live));
    }

    @Test public void retiredGrantRejectsLateCommit() {
        var response = result();
        var other = new DirectChatScope(id(1), id(8), id(2), () -> true).admit(id(2), id(3));
        assertNull(send.attempt(other, now));
        assertFalse(send.settle(other, 200, response));
        assertTrue(scope.retire(id(1), id(9), id(2), id(3)));
        assertFalse(send.settle(admission, 200, response));
        assertNull(send.attempt(admission, now));
    }
}
