package com.nexa.chat.lab;

import static com.nexa.chat.lab.LabTransport.*;
import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.io.IOException;
import java.security.*;
import java.util.*;
import okhttp3.*;

public final class LabMedia {
    private final LabTransport lab;
    // Network methods serialize on this. Retirement must never wait for blocking I/O.
    private final Map<UUID, UUID> staged = new HashMap<>();
    private final Map<UUID, String> fingerprints = new HashMap<>();
    private final Map<UUID, String> settlements = new HashMap<>();
    private final Map<UUID, UUID> reserved = new HashMap<>();
    private final Set<UUID> finished = new HashSet<>(), cancelled = new HashSet<>();

    public LabMedia(LabTransport lab) {
        require(lab.scope.type == Type.GROUP);
        this.lab = lab;
        lab.onClose(() -> {
            synchronized (staged) {
                staged.clear();
                settlements.clear();
                reserved.clear();
                fingerprints.clear();
                finished.clear();
                cancelled.clear();
            }
        });
    }

    static String sha(byte[] bytes) {
        try {
            StringBuilder out = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
                out.append(Integer.toHexString(256 + (b & 255)).substring(1));
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static Request.Builder raw(Request.Builder request, String mime, byte[] bytes) {
        return request.header("X-Content-SHA256", sha(bytes))
                .put(RequestBody.create(bytes, MediaType.get(mime)));
    }

    private static void size(String mime, int length) {
        int mb;
        switch (mime) {
            case "image/png":
            case "image/jpeg": mb = 8; break;
            case "application/pdf": mb = 16; break;
            case "video/mp4": mb = 32; break;
            default: throw new IllegalArgumentException();
        }
        require(length > 0 && length <= mb * 1024 * 1024);
    }

    private static void signature(String mime, byte[] bytes) {
        size(mime, bytes.length);
        String header = new String(bytes, 0, Math.min(12, bytes.length),
                java.nio.charset.StandardCharsets.ISO_8859_1);
        switch (mime) {
            case "image/png": require(header.startsWith("\211PNG\r\n\032\n")); break;
            case "image/jpeg": require(header.startsWith("\377\330\377")); break;
            case "application/pdf": require(header.startsWith("%PDF-")); break;
            case "video/mp4": require(header.startsWith("ftyp", 4)); break;
            default: throw new IllegalArgumentException();
        }
    }

    public synchronized UUID upload(UUID operation, String mime, byte[] source) throws IOException {
        lab.check();
        require(operation != null);
        size(mime, source.length);
        byte[] bytes = source.clone();
        signature(mime, bytes);
        String fingerprint = mime + "/" + sha(bytes);
        synchronized (staged) {
            lab.check();
            require(!finished.contains(operation));
            String previous = fingerprints.putIfAbsent(operation, fingerprint);
            require(previous == null || previous.equals(fingerprint));
            for (var entry : staged.entrySet())
                if (entry.getValue().equals(operation)) return entry.getKey();
        }
        JsonObject response = lab.object(raw((lab.trial ? lab.resource("uploads/" + operation) : lab.route("uploads/" + operation)), mime, bytes));
        fields(response, "attachmentId");
        UUID attachment = id(response, "attachmentId");
        synchronized (staged) {
            lab.check();
            require(!cancelled.contains(attachment) && !staged.containsKey(attachment));
            staged.put(attachment, operation);
        }
        return attachment;
    }

    public synchronized void cancel(UUID attachment) throws IOException {
        UUID operation;
        synchronized (staged) {
            lab.check();
            if (cancelled.contains(attachment)) return;
            require(!reserved.containsKey(attachment));
            operation = staged.get(attachment);
            require(operation != null);
        }
        lab.execute((lab.trial ? lab.resource("uploads/" + operation) : lab.route("uploads/" + operation)).delete(), 204, null, 0);
        synchronized (staged) {
            lab.check();
            finish(attachment);
            cancelled.add(attachment);
        }
    }

    private void finish(UUID attachment) {
        UUID operation = staged.remove(attachment);
        fingerprints.remove(operation);
        finished.add(operation);
    }

    public synchronized UUID settle(UUID clientId, String caption, List<UUID> attachments) throws IOException {
        List<UUID> order = new ArrayList<>(attachments);
        require(clientId != null
                && order.size() >= 1 && order.size() <= 8 && new HashSet<>(order).size() == order.size()
                && !order.contains(null));
        synchronized (staged) {
            lab.check();
            require(staged.keySet().containsAll(order));
        }
        JsonObject body = new JsonObject();
        body.addProperty("clientMessageId", clientId.toString());
        if (caption != null && !caption.trim().isEmpty()) body.addProperty("body", caption);
        JsonArray ids = new JsonArray();
        for (UUID file : order) ids.add(file.toString());
        body.add("attachmentIds", ids);
        // A lost POST response may hide a commit. Allow only an identical replay until resolved.
        String digest = sha(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        boolean replay;
        synchronized (staged) {
            lab.check();
            for (UUID id : order) require(!reserved.containsKey(id) || clientId.equals(reserved.get(id)));
            String previous = settlements.putIfAbsent(clientId, digest);
            replay = previous != null;
            require(!replay || previous.equals(digest));
            for (UUID id : order) reserved.put(id, clientId);
        }
        JsonObject result;
        try {
            result = lab.object(lab.route("media").post(json(body)));
        } catch (Failure rejected) {
            if (!replay && (rejected.status == 400 || rejected.status == 404 || rejected.status == 409
                    || rejected.status == 429)) {
                synchronized (staged) {
                    settlements.remove(clientId);
                    for (UUID id : order) reserved.remove(id);
                }
            }
            throw rejected;
        }
        fields(result, "messageId");
        UUID linked = id(result, "messageId");
        synchronized (staged) {
            lab.check();
            settlements.remove(clientId);
            for (UUID attachment : order) {
                reserved.remove(attachment);
                finish(attachment);
            }
        }
        return linked;
    }

    public static final class File {
        public final UUID attachment;
        public final int length;
        public final String mime, checksum;

        private File(JsonObject row, boolean trial) {
            String key = trial ? "attachmentId" : "id";
            String bytes = trial ? "sizeBytes" : "length";
            String type = trial ? "mimeType" : "mime";
            String digest = trial ? "checksum" : "sha";
            fields(row, key, bytes, type, digest);
            attachment = id(row, key);
            mime = string(row, type);
            checksum = string(row, digest);
            require(checksum.matches("[a-f0-9]{64}") && row.getAsJsonPrimitive(bytes).isNumber());
            length = Integer.parseInt(row.get(bytes).getAsString());
            size(mime, length);
        }
    }

    public List<File> metadata(UUID message) throws IOException {
        require(message != null);
        JsonArray array = lab.result(lab.projection(message, "attachments", "history/" + message + "/media"), 200).getAsJsonArray();
        require(array.size() <= 8 && (!lab.trial || array.size() > 0));
        Set<UUID> distinct = new HashSet<>();
        List<File> rows = new ArrayList<>();
        for (JsonElement element : array) {
            File file = new File(element.getAsJsonObject(), lab.trial);
            require(distinct.add(file.attachment));
            rows.add(file);
        }
        lab.check();
        return rows;
    }

    public byte[] download(UUID message, UUID attachment) throws IOException {
        File file = metadata(message).stream().filter(f -> f.attachment.equals(attachment))
                .findFirst().orElseThrow(() -> new IOException("Unavailable attachment"));
        byte[] bytes = lab.trial
                ? lab.execute(lab.resource("messages/" + message + "/attachments/" + attachment),
                        200, "application/octet-stream", file.length)
                : new byte[file.length];
        boolean verified = false;
        try {
            require(bytes.length == file.length);
            for (int offset = 0; !lab.trial && offset < bytes.length; offset += 65536) {
                int expected = Math.min(65536, bytes.length - offset);
                byte[] chunk = lab.execute(lab.route("history/" + message + "/media/" + attachment
                        + "?offset=" + offset), 200, "application/octet-stream", expected);
                require(chunk.length == expected);
                System.arraycopy(chunk, 0, bytes, offset, expected);
            }
            require(file.checksum.equals(sha(bytes)));
            signature(file.mime, bytes);
            lab.check();
            verified = true;
            return bytes;
        } finally {
            if (!verified) Arrays.fill(bytes, (byte) 0);
        }
    }
}
