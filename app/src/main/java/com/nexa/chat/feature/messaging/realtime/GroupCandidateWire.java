package com.nexa.chat.feature.messaging.realtime;

import static com.nexa.chat.feature.messaging.realtime.GroupChatWire.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.UUID;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.MediaType;

/** Unapproved TV3 DTOs only. No socket, token acquisition or admission capability. */
final class GroupCandidateWire {
    final UUID group, account, session, period;
    final long revision, eligibility;
    final String role;
    final Long firstVisible;
    final GroupMembership.HistoryState history;

    static Request authority(HttpUrl origin, UUID group, String bearer) {
        if (bearer.trim().isEmpty()) throw new IllegalArgumentException();
        HttpUrl url = groupPath(origin, group).addPathSegment("membership-authority").build();
        return new Request.Builder().url(url).header("Authorization", "Bearer " + bearer)
                .header("Cache-Control", "no-store").build();
    }

    GroupCandidateWire(UUID group, UUID account, UUID session, JsonObject json) {
        this.group = group;
        this.account = account;
        this.session = session;
        role = string(json, "role");
        period = uuid(json, "membershipPeriodId");
        if (!group.equals(uuid(json, "conversationId")) || !account.equals(uuid(json, "accountId"))
                || !session.equals(uuid(json, "sessionId")) || !period.equals(uuid(json, "membershipGeneration"))
                || !"ACTIVE".equals(string(json, "status"))
                || !role.matches("OWNER|ADMIN|MEMBER")) throw new IllegalArgumentException();
        revision = decimal(json, "visibilityRevision");
        if (revision == 0) throw new IllegalArgumentException("Invalid visibility revision");
        eligibility = decimal(json, "eligibilityEpoch");
        firstVisible = json.get("firstVisibleSequence").isJsonNull() ? null : decimal(json, "firstVisibleSequence");
        var available = json.getAsJsonPrimitive("historyAvailable");
        if (!available.isBoolean() || available.getAsBoolean() != (firstVisible != null)
                || (firstVisible != null && firstVisible == 0)) throw new IllegalArgumentException();
        history = firstVisible == null ? GroupMembership.HistoryState.LEGACY_UNAVAILABLE
                : GroupMembership.HistoryState.AVAILABLE;
    }

    private static long decimal(JsonObject json, String key) {
        String value = string(json, key);
        if (!value.matches("0|[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
        return Long.parseLong(value);
    }

    // Codecs require separate messaging authorization at the caller.
    private JsonObject frame(UUID key, String body) {
        var frame = JsonParser.parseString(new Send(group, key, body).frame()).getAsJsonObject();
        frame.getAsJsonObject("payload").addProperty("membershipPeriodId", period.toString());
        return frame;
    }

    Request rest(HttpUrl origin, UUID key, String body) {
        var payload = frame(key, body).getAsJsonObject("payload");
        payload.addProperty("messageType", "TEXT");
        return new Send(group, key, body).restRequest(origin).newBuilder()
                .post(RequestBody.create(payload.toString(), MediaType.get("application/json"))).build();
    }

    JsonObject v2(UUID key, String body, UUID connection, UUID subscription) {
        var json = frame(key, body);
        json.addProperty("schemaVersion", 2);
        json.addProperty("connectionGeneration", connection.toString());
        json.addProperty("subscriptionId", subscription.toString());
        return json;
    }

    Ack receipt(UUID key, JsonObject json) {
        Ack ack = new Ack(json);
        if (!key.equals(ack.clientMessageId)) throw new IllegalArgumentException();
        return ack;
    }

    boolean retired(JsonObject event, UUID connection, UUID subscription) {
        if (event == null || event.size() != 8 || !event.has("membershipPeriodId") || !event.has("visibilityRevision")) return false;
        try {
            return matchesRetirement(event, connection, subscription);
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    private boolean matchesRetirement(JsonObject event, UUID connection, UUID subscription) {
        return "subscription.retired".equals(string(event, "type"))
                && "1".equals(event.get("schemaVersion").toString())
                && "NOT_FOUND".equals(string(event, "code"))
                && connection.equals(uuid(event, "connectionGeneration"))
                && subscription.equals(uuid(event, "subscriptionId"))
                && group.equals(uuid(event, "conversationId"))
                && period.equals(uuid(event, "membershipPeriodId"))
                && revision == decimal(event, "visibilityRevision");
    }
}
