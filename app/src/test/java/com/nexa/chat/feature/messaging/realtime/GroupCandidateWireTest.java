package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import com.google.gson.*;
import java.util.UUID;
import okhttp3.HttpUrl;
import org.junit.Test;

public class GroupCandidateWireTest {
    private final UUID group = UUID.randomUUID(), account = UUID.randomUUID(), session = UUID.randomUUID(),
            period = UUID.randomUUID(), key = UUID.randomUUID(), connection = UUID.randomUUID();
    private final HttpUrl origin = HttpUrl.get("https://example.invalid/");
    private final JsonObject json = new JsonObject();

    public GroupCandidateWireTest() {
        json.addProperty("conversationId", group.toString());
        json.addProperty("accountId", account.toString());
        json.addProperty("sessionId", session.toString());
        json.addProperty("membershipPeriodId", period.toString());
        json.addProperty("membershipGeneration", period.toString());
        json.addProperty("status", "ACTIVE");
        json.addProperty("role", "MEMBER");
        json.addProperty("visibilityRevision", "2");
        json.addProperty("eligibilityEpoch", "3");
        json.addProperty("firstVisibleSequence", "8");
        json.addProperty("historyAvailable", true);
    }

    private GroupCandidateWire parse() { return new GroupCandidateWire(group, account, session, json); }

    @Test public void authorityIsBoundAndHistoryIsSeparate() {
        var get = GroupCandidateWire.authority(origin, group, "fixture");
        assertEquals("/api/v1/groups/" + group + "/membership-authority", get.url().encodedPath());
        assertEquals("Bearer fixture", get.header("Authorization"));
        assertEquals(Long.valueOf(8), parse().firstVisible);
        json.add("firstVisibleSequence", JsonNull.INSTANCE);
        assertThrows(IllegalArgumentException.class, this::parse);
        json.addProperty("historyAvailable", false);
        assertEquals(GroupMembership.HistoryState.LEGACY_UNAVAILABLE, parse().history);
        for (String field : new String[]{"accountId","sessionId","conversationId","membershipGeneration"}) {
            var old = json.get(field);
            json.addProperty(field, UUID.randomUUID().toString());
            assertThrows(IllegalArgumentException.class, this::parse);
            json.add(field, old);
        }
        json.addProperty("visibilityRevision", "02");
        assertThrows(IllegalArgumentException.class, this::parse);
    }

    @Test public void exactSendShapesAndPersistedReceipt() throws Exception {
        var dto = parse();
        var buffer = new okio.Buffer();
        dto.rest(origin, key, "hi").body().writeTo(buffer);
        var rest = JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
        assertEquals("TEXT", rest.remove("messageType").getAsString());
        var frame = dto.v2(key, "hi", connection, session);
        assertEquals(2, frame.get("schemaVersion").getAsInt());
        assertEquals(rest, frame.get("payload"));
        assertEquals(period.toString(), rest.get("membershipPeriodId").getAsString());
        var ack = new JsonObject();
        ack.addProperty("persisted", true);
        ack.addProperty("messageId", session.toString());
        ack.addProperty("clientMessageId", key.toString());
        ack.addProperty("serverSequence", "9");
        assertEquals(session, dto.receipt(key, ack).messageId);
        ack.addProperty("persisted", false);
        assertThrows(IllegalArgumentException.class, () -> dto.receipt(key, ack));
    }

    @Test public void oldRetirementCannotClearRejoinedBinding() {
        var dto = parse();
        var event = dto.v2(key, "hi", connection, session);
        event.remove("payload");
        event.addProperty("schemaVersion", 1);
        event.addProperty("type", "subscription.retired");
        event.addProperty("code", "NOT_FOUND");
        event.addProperty("membershipPeriodId", period.toString());
        event.addProperty("visibilityRevision", "2");
        assertTrue(dto.retired(event, connection, session));
        var direct = event.deepCopy();
        direct.remove("membershipPeriodId");
        direct.remove("visibilityRevision");
        assertFalse(dto.retired(direct, connection, session));
        assertFalse(dto.retired(event, key, session));
        event.addProperty("visibilityRevision", "1");
        assertFalse(dto.retired(event, connection, session));
        event.addProperty("visibilityRevision", "2");
        event.addProperty("membershipPeriodId", key.toString());
        assertFalse(dto.retired(event, connection, session));
    }
}
