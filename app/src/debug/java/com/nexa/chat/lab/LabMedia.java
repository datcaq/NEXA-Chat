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
    private final Set<UUID> staged = new HashSet<>();

    public LabMedia(LabTransport lab) {
        require(lab.scope.type == Type.GROUP);
        this.lab = lab;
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
        JsonObject response = lab.object(raw(lab.route("uploads/" + operation), mime, bytes));
        fields(response, "attachmentId");
        UUID attachment = id(response, "attachmentId");
        lab.check();
        staged.add(attachment);
        return attachment;
    }

    public synchronized void cancel(UUID attachment) throws IOException {
        require(staged.contains(attachment));
        lab.execute(lab.route("uploads/" + attachment).delete(), 204, null, 0);
        staged.remove(attachment);
    }

    public synchronized UUID settle(UUID clientId, String caption, List<UUID> attachments) throws IOException {
        List<UUID> order = new ArrayList<>(attachments);
        require(clientId != null && caption != null && !caption.trim().isEmpty()
                && order.size() >= 1 && order.size() <= 8 && new HashSet<>(order).size() == order.size()
                && staged.containsAll(order));
        JsonObject body = new JsonObject();
        body.addProperty("clientMessageId", clientId.toString());
        body.addProperty("body", caption);
        JsonArray ids = new JsonArray();
        for (UUID file : order) ids.add(file.toString());
        body.add("attachmentIds", ids);
        JsonObject result = lab.object(lab.route("media").post(json(body)));
        fields(result, "messageId");
        UUID linked = id(result, "messageId");
        lab.check();
        staged.removeAll(order);
        return linked;
    }

    public static final class File {
        public final UUID attachment;
        public final int length;
        public final String mime, checksum;

        private File(JsonObject row) {
            fields(row, "id", "length", "mime", "sha");
            attachment = id(row, "id");
            mime = string(row, "mime");
            checksum = string(row, "sha");
            require(checksum.matches("[a-f0-9]{64}") && row.getAsJsonPrimitive("length").isNumber());
            length = Integer.parseInt(row.get("length").getAsString());
            size(mime, length);
        }
    }

    public List<File> metadata(UUID message) throws IOException {
        require(message != null);
        JsonArray array = lab.result(lab.route("history/" + message + "/media"), 200).getAsJsonArray();
        require(array.size() <= 8);
        Set<UUID> distinct = new HashSet<>();
        List<File> rows = new ArrayList<>();
        for (JsonElement element : array) {
            File file = new File(element.getAsJsonObject());
            require(distinct.add(file.attachment));
            rows.add(file);
        }
        lab.check();
        return rows;
    }

    public byte[] download(UUID message, UUID attachment) throws IOException {
        File file = metadata(message).stream().filter(f -> f.attachment.equals(attachment))
                .findFirst().orElseThrow(() -> new IOException("Unavailable attachment"));
        byte[] bytes = new byte[file.length];
        boolean verified = false;
        try {
            for (int offset = 0; offset < bytes.length; offset += 65536) {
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
