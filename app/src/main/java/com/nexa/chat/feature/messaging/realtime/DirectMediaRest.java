package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.messaging.media.AttachmentMetadata;
import com.nexa.chat.feature.messaging.media.MediaTransferClient;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Attachment-only REST operation. UI owns settlement, worker owns blocking I/O. */
final class DirectMediaRest {
    enum Outcome { PERSISTED, CONFLICT, DENIED, UNCERTAIN }
    private final MediaCandidateSend operation;
    private final UUID conversation, grant;
    private boolean busy, terminal;

    DirectMediaRest(DirectChatScope owner, UUID sender, UUID conversation, UUID grant,
                    List<AttachmentMetadata> uploads) {
        this.conversation = conversation;
        this.grant = grant;
        var files = new LinkedHashMap<UUID,String>();
        Instant expiry = Instant.MAX;
        for (var item : uploads) {
            if (!conversation.equals(item.conversationId) || item.uploadState != AttachmentMetadata.State.UPLOADED
                    || item.expiresAt == null || files.put(item.attachmentId, item.checksum) != null)
                throw new IllegalArgumentException("Invalid upload set");
            if (expiry.isAfter(item.expiresAt)) expiry = item.expiresAt;
        }
        operation = new MediaCandidateSend(owner, sender, conversation, grant, UUID.randomUUID(), files, expiry);
    }

    static boolean upload(DirectChatScope.Admission admission, MediaTransferClient client,
                          List<MediaTransferClient.Upload> uploads, Executor worker, Executor ui,
                          Consumer<DirectMediaRest> ready, Consumer<IOException> failure) {
        if (!admission.owns(client) || uploads.isEmpty() || uploads.size() > 10) return false;
        var frozen = new ArrayList<>(uploads);
        if (new HashSet<>(frozen).size() != frozen.size()) return false;
        worker.execute(() -> {
            var items = new ArrayList<AttachmentMetadata>();
            try {
                for (var file : frozen) items.add(client.upload(file));
            } catch (IOException rejected) {
                ui.execute(() -> { if (admission.owns(client)) failure.accept(rejected); });
                return;
            }
            ui.execute(() -> {
                if (!admission.owns(client)) return;
                DirectMediaRest operation;
                try { operation = admission.mediaOperation(items); }
                catch (IllegalArgumentException invalid) {
                    failure.accept(new IOException("Invalid upload metadata", invalid));
                    return;
                }
                ready.accept(operation);
            });
        });
        return true;
    }

    static boolean download(DirectChatScope.Admission admission, MediaTransferClient client,
                            AttachmentMetadata file, Executor worker, Executor ui,
                            Consumer<MediaTransferClient.Download> ready, Consumer<IOException> failure) {
        if (!admission.owns(client)) return false;
        worker.execute(() -> {
            try {
                var bytes = client.download(file);
                ui.execute(() -> {
                    if (admission.owns(client)) ready.accept(bytes);
                    else bytes.close();
                });
            } catch (IOException rejected) {
                ui.execute(() -> { if (admission.owns(client)) failure.accept(rejected); });
            }
        });
        return true;
    }

    boolean submit(DirectChatScope.Admission admission, MediaTransferClient client, Executor worker,
                   Executor ui, Consumer<Outcome> result, Consumer<JsonObject> committed) {
        if (busy || terminal || !admission.owns(client)) return false;
        var payload = operation.attempt(admission, Instant.now());
        if (payload == null) return false;
        busy = true;
        worker.execute(() -> {
            int status = 0;
            JsonObject response = null;
            try {
                var reply = client.settleDirect(conversation, grant, payload.toString());
                status = reply.status;
                response = JsonParser.parseString(reply.body).getAsJsonObject();
            } catch (MediaTransferClient.HttpFailure rejected) {
                status = rejected.statusCode;
            } catch (IOException | RuntimeException ambiguous) {
                // Retry only the frozen operation after another explicit submit.
            }
            final int code = status;
            final JsonObject body = response;
            ui.execute(() -> {
                busy = false;
                if (!admission.owns(client)) return;
                Outcome state;
                if (code == 409) state = Outcome.CONFLICT;
                else if (code >= 400 && code < 500 && code != 429) state = Outcome.DENIED;
                else if (body != null && operation.settle(admission, code, body)) state = Outcome.PERSISTED;
                else state = Outcome.UNCERTAIN;
                terminal = state != Outcome.UNCERTAIN;
                if (state == Outcome.PERSISTED) committed.accept(body.getAsJsonObject("message"));
                if (admission.owns(client)) result.accept(state);
            });
        });
        return true;
    }

    static List<AttachmentMetadata> projection(UUID thread, JsonObject row) {
        if (!"MEDIA".equals(GroupChatWire.string(row, "type"))) return Collections.emptyList();
        if (row.has("conversationId") && !thread.equals(GroupChatWire.uuid(row, "conversationId")))
            throw new IllegalArgumentException("Wrong conversation");
        MediaCandidateSend.attachments(row);
        var items = new ArrayList<AttachmentMetadata>();
        for (var file : row.getAsJsonArray("attachments")) {
            var linked = file.getAsJsonObject().deepCopy();
            linked.addProperty("conversationId", thread.toString());
            linked.addProperty("messageId", GroupChatWire.uuid(row,"messageId").toString());
            linked.addProperty("uploadState", "LINKED");
            linked.add("createdAt", row.get("createdAt"));
            linked.add("expiresAt", com.google.gson.JsonNull.INSTANCE);
            try { items.add(AttachmentMetadata.parse(linked.toString())); }
            catch (IOException malformed) { throw new IllegalArgumentException(malformed); }
        }
        return Collections.unmodifiableList(items);
    }
}