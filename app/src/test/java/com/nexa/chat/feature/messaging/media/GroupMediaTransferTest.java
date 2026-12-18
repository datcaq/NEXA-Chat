package com.nexa.chat.feature.messaging.media;

import static org.junit.Assert.*;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.nexa.chat.feature.messaging.media.GroupMediaTransfer.*;
import com.google.gson.JsonObject;
import java.io.*;
import java.util.*;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class GroupMediaTransferTest implements Port {
    @Rule public final TemporaryFolder cache = new TemporaryFolder();
    private final Scope session = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final ChatAdmission owner = new ChatAdmission(session, Type.GROUP, UUID.randomUUID(), UUID.randomUUID(), 1);
    private final UUID message = UUID.randomUUID(), file = UUID.randomUUID();
    private ChatAdmission current = owner;
    private Upload last;
    private final List<UUID> attempts = new ArrayList<>();
    private boolean fail, corrupt, withdraw;
    private byte[] content = "%PDF-1.4\nfixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private GroupMediaTransfer transfer() {
        return new GroupMediaTransfer(owner, () -> current, cache.getRoot().toPath(), this);
    }

    private Result evidence(ChatAdmission admission, UUID id, UUID linked, UUID group) throws IOException {
        var json = new JsonObject();
        json.addProperty("conversationId", group.toString());
        json.addProperty("messageId", linked == null ? null : linked.toString());
        json.addProperty("attachmentId", file.toString());
        json.addProperty("mediaType", last.kind.name());
        json.addProperty("mimeType", last.mime);
        json.addProperty("originalFileName", last.filename);
        json.addProperty("checksum", last.checksum);
        json.addProperty("sizeBytes", last.size);
        json.addProperty("uploadState", linked == null ? "UPLOADED" : "LINKED");
        json.addProperty("createdAt", "2026-12-18T00:00:00Z");
        json.add("expiresAt", com.google.gson.JsonNull.INSTANCE);
        return new Result(admission, id, AttachmentMetadata.parse(json.toString()));
    }

    @Override public Result upload(Upload operation) throws IOException {
        last = operation;
        attempts.add(operation.id);
        if (fail) throw new IOException();
        var sink = new Buffer();
        operation.writeTo(sink);
        assertArrayEquals(content, sink.readByteArray());
        if (withdraw) current = null;
        return evidence(owner, operation.id, null, owner.conversation);
    }

    @Override public Result commit(ChatAdmission admission, UUID operation, UUID attachment) throws IOException {
        assertEquals(file, attachment);
        return evidence(admission, operation, message, admission.conversation);
    }

    @Override public InputStream download(ChatAdmission admission, UUID id, UUID attachment) {
        assertSame(owner, admission);
        assertEquals(message, id);
        return new ByteArrayInputStream(corrupt ? new byte[content.length] : content);
    }

    @Override public void cancel(UUID operation) {}

    private void select(GroupMediaTransfer client) throws IOException {
        client.prepare(AttachmentMetadata.Kind.FILE, "application/pdf", "sample.pdf", (long) content.length,
                new ByteArrayInputStream(content));
    }

    @Test public void selectedUploadRetryLinkedAndVerifiedDownload() throws Exception {
        try (var client = transfer()) {
            select(client);
            assertEquals(State.READY, client.state());
            assertNull(client.uploadedId());
            assertTrue(attempts.isEmpty());
            assertThrows(IOException.class, client::commit);
            fail = true;
            assertThrows(IOException.class, client::upload);
            assertEquals(State.RETRY, client.state());
            fail = false;
            client.upload();
            assertEquals(attempts.get(0), attempts.get(1));
            assertEquals(file, client.uploadedId());
            assertThrows(IOException.class, () -> client.download(message, new Buffer()));
            var rejoined = new ChatAdmission(session, Type.GROUP, owner.conversation, UUID.randomUUID(), 1);
            assertFalse(client.link(message, evidence(rejoined, last.id, message, owner.conversation)));
            assertFalse(client.link(message, evidence(owner, last.id, message, UUID.randomUUID())));
            assertFalse(client.link(message, evidence(owner, UUID.randomUUID(), message, owner.conversation)));
            client.commit();
            assertEquals(State.LINKED, client.state());
            var output = new Buffer();
            client.download(message, output);
            assertArrayEquals(content, output.readByteArray());
            corrupt = true;
            assertThrows(IOException.class, () -> client.download(message, output));
            assertEquals(0, output.size());
            current = rejoined;
            assertThrows(IOException.class, () -> client.download(message, output));
            assertEquals(State.CLOSED, client.state());
        }
        assertEquals(0, cache.getRoot().list().length);
    }

    @Test public void mismatchOversizeEmptyAndBadSignatureAreRejectedBeforeTransport() throws Exception {
        try (var client = transfer()) {
            for (Long size : List.of(0L, -1L, 1L, 16777217L)) {
                assertThrows(IOException.class, () -> client.prepare(AttachmentMetadata.Kind.FILE,
                        "application/pdf", "a.pdf", size, new ByteArrayInputStream(content)));
            }
            for (String mime : List.of("image/jpeg", "video/mp4", "application/zip"))
                assertThrows(IOException.class, () -> client.prepare(AttachmentMetadata.Kind.IMAGE,
                        mime, "bad", null, new ByteArrayInputStream(content)));
            assertThrows(IOException.class, () -> client.prepare(AttachmentMetadata.Kind.FILE,
                    "application/pdf", "../secret", null, new ByteArrayInputStream(content)));
            assertTrue(attempts.isEmpty());
        }
    }

    @Test public void cancellationAndRetirementFenceWorkerAndLateUpload() throws Exception {
        try (var client = transfer()) {
            long reservation = client.generation();
            select(client);
            client.cancel();
            assertThrows(IOException.class, () -> client.prepare(reservation, AttachmentMetadata.Kind.FILE,
                    "application/pdf", "late.pdf", null, new ByteArrayInputStream(content)));
            assertThrows(IOException.class, client::upload);
            select(client);
            withdraw = true;
            assertThrows(IOException.class, client::upload);
            assertNull(client.uploadedId());
            assertThrows(IOException.class, () -> last.writeTo(new Buffer()));
            current = owner;
            assertEquals(State.CLOSED, client.state());
        }
        assertEquals(0, cache.getRoot().list().length);
    }
}
