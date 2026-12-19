package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.*;
import java.io.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ServingVectorTest {
    @Test public void publicDirectTextAndMediaCorrelateOnBothNodes() throws IOException {
        try (var in = getClass().getResourceAsStream("/tv3-public-752.json");
             var reader = new InputStreamReader(Objects.requireNonNull(in), java.nio.charset.StandardCharsets.UTF_8)) {
            var vectors = JsonParser.parseReader(reader).getAsJsonObject();
            for (String node : List.of("36444","36445")) {
                var text = vectors.getAsJsonObject("public-wss-"+node);
                var ack = text.getAsJsonObject("ack").getAsJsonObject("payload");
                var live = text.getAsJsonObject("live").getAsJsonObject("payload");
                var row = text.getAsJsonObject("recipientHistoryRow");
                assertEquals(text.getAsJsonObject("send").getAsJsonObject("payload").get("clientMessageId"),ack.get("clientMessageId"));
                for (String key : List.of("messageId","serverSequence","createdAt","senderId")) {
                    assertEquals(ack.get(key),live.get(key));
                    assertEquals(live.get(key),row.get(key));
                }
                assertFalse(ack.has("deliveredAt"));
                assertFalse(ack.has("readAt"));
                var media = vectors.getAsJsonObject("public-media-"+node);
                assertTrue(media.getAsJsonObject("send").get("replyToMessageId").isJsonNull());
                var linked = media.getAsJsonObject("recipientHistoryRow");
                var thread = GroupChatWire.uuid(linked,"conversationId");
                assertEquals(1,DirectMediaRest.projection(thread,linked).size());
                assertEquals(linked.get("messageId"),media.getAsJsonObject("response")
                        .getAsJsonObject("acknowledgement").get("messageId"));
            }
        }
    }
}
