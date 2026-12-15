package com.nexa.chat.feature.messaging.realtime;

import static com.nexa.chat.feature.messaging.realtime.GroupChatWire.*;
import com.google.gson.*;
import com.nexa.chat.feature.messaging.media.AttachmentMetadata;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;

/** Disposable attachment-only REST fixture boundary. Never issues a request or grants download. */
final class MediaCandidateSend {
    private final UUID sender, thread, grant, key;
    private final DirectChatScope owner;
    private final Instant expires;
    private final Map<UUID, String> files;
    final String fingerprint;
    private JsonObject committed;
    private DirectChatScope.Admission attempted;

    MediaCandidateSend(DirectChatScope owner, UUID sender, UUID thread, UUID grant, UUID key,
                       LinkedHashMap<UUID, String> ordered, Instant expires) {
        this.owner = Objects.requireNonNull(owner);
        this.sender = Objects.requireNonNull(sender);
        this.thread = Objects.requireNonNull(thread);
        this.grant = Objects.requireNonNull(grant);
        this.key = Objects.requireNonNull(key);
        this.expires = Objects.requireNonNull(expires);
        files = new LinkedHashMap<>(ordered);
        if (files.isEmpty() || files.size() > 10) throw new IllegalArgumentException();
        var pairs = new JsonArray();
        files.forEach((id, hash) -> {
            if (!hash.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
            var pair = new JsonArray();
            pair.add(id.toString());
            pair.add(hash);
            pairs.add(pair);
        });
        var vector = new JsonArray();
        for (Object part : Arrays.asList("nexa-direct-media-r1", sender, thread, grant, key, "MEDIA", ""))
            vector.add(part.toString());
        vector.add(pairs);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(vector.toString().getBytes(StandardCharsets.UTF_8));
            fingerprint = String.format(Locale.ROOT, "%064x", new java.math.BigInteger(1, digest));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    JsonObject attempt(DirectChatScope.Admission scope, Instant now) {
        if (!scope.matches(owner, sender, thread, grant) || committed != null || !now.isBefore(expires)) return null;
        var json = new JsonObject();
        json.addProperty("clientMessageId", key.toString());
        json.addProperty("type", "MEDIA");
        json.addProperty("body", "");
        var ids = new JsonArray();
        files.keySet().forEach(id -> ids.add(id.toString()));
        json.add("attachmentIds", ids);
        json.add("replyToMessageId", JsonNull.INSTANCE);
        attempted = scope;
        return json;
    }

    // Shared by REST message, HISTORY item and LIVE payload (conversation on envelope).
    static Map<UUID, String> attachments(JsonObject row) {
        if (!"MEDIA".equals(string(row, "type"))) throw new IllegalArgumentException();
        var items = row.getAsJsonArray("attachments");
        if (items.size() < 1 || items.size() > 10) throw new IllegalArgumentException();
        var result = new LinkedHashMap<UUID, String>();
        for (var element : items) {
            var item = element.getAsJsonObject();
            AttachmentMetadata.Kind.valueOf(string(item, "mediaType"));
            String hash = string(item, "checksum");
            if (item.size() != 6 || string(item, "originalFileName").isEmpty()
                    || string(item, "mimeType").isEmpty() || !hash.matches("[a-f0-9]{64}")
                    || !item.get("sizeBytes").toString().matches("[1-9][0-9]{0,17}")
                    || result.put(uuid(item, "attachmentId"), hash) != null) throw new IllegalArgumentException();
        }
        return Collections.unmodifiableMap(result);
    }

    boolean settle(DirectChatScope.Admission scope, int status, JsonObject response) {
        if (scope == null || attempted != scope || !scope.matches(owner, sender, thread, grant)
                || (status != 200 && status != 201)) return false;
        try {
            var row = response.getAsJsonObject("message");
            var ack = response.getAsJsonObject("acknowledgement");
            var projected = attachments(row);
            if (!files.equals(projected) || !new ArrayList<>(files.keySet()).equals(new ArrayList<>(projected.keySet()))
                    || !key.equals(uuid(row, "clientMessageId")) || !thread.equals(uuid(row, "conversationId"))
                    || !sender.equals(uuid(row, "senderId")) || !"".equals(string(row, "body"))
                    || !new JsonPrimitive(true).equals(ack.get("persisted"))) return false;
            uuid(row, "messageId");
            Instant.parse(string(row, "createdAt"));
            if (!string(row, "serverSequence").matches("[1-9][0-9]{0,18}")
                    || Long.parseLong(string(row, "serverSequence")) < 1) return false;
            for (String field : Arrays.asList("messageId","clientMessageId","senderId","conversationId",
                    "serverSequence","createdAt","attachments"))
                if (!row.get(field).equals(ack.get(field))) return false;
            if (committed == null) committed = row.deepCopy();
            return committed.equals(row);
        } catch (RuntimeException invalid) { return false; }
    }
}
