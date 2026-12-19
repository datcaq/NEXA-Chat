package com.nexa.chat.lab;

import static com.nexa.chat.lab.LabTransport.*;
import com.google.gson.*;
import java.io.IOException;
import java.nio.*;
import java.util.*;
import java.util.function.BooleanSupplier;

public final class LabTyped {
    final LabTransport lab;
    private final Map<UUID, String> staged = new java.util.concurrent.ConcurrentHashMap<>();

    public LabTyped(LabTransport lab) {
        this.lab = lab;
        lab.onClose(staged::clear);
    }

    public static byte[] wav(byte[] pcm) {
        require(pcm.length > 0 && pcm.length <= 60 * 32000 && pcm.length % 2 == 0);
        return ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x46464952).putInt(36 + pcm.length).putInt(0x45564157)
                .putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16)
                .putInt(0x61746164).putInt(pcm.length).put(pcm).array();
    }

    static void validate(byte[] audio) {
        require(audio.length > 44 && audio.length <= 2000000 && audio.length <= 44 + 60 * 32000
                && audio.length % 2 == 0);
        ByteBuffer b = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN);
        require(b.getInt() == 0x46464952 && b.getInt() == audio.length - 8 && b.getInt() == 0x45564157
                && b.getInt() == 0x20746d66 && b.getInt() == 16 && b.getShort() == 1 && b.getShort() == 1
                && b.getInt() == 16000 && b.getInt() == 32000 && b.getShort() == 2 && b.getShort() == 16
                && b.getInt() == 0x61746164 && b.getInt() == audio.length - 44);
    }

    private static void number(JsonObject obj, String key, int expected) {
        require(obj.getAsJsonPrimitive(key).isNumber() && Integer.toString(expected).equals(obj.get(key).getAsString()));
    }

    public synchronized void stage(UUID operation, byte[] source) throws IOException {
        require(operation != null);
        validate(source);
        byte[] audio = source.clone();
        String sha = LabMedia.sha(audio);
        JsonObject result = lab.object(LabMedia.raw((lab.trial ? lab.resource("voice-uploads/" + operation) : lab.route("voice/" + operation)), "audio/wav", audio));
        fields(result, "mime", "codec", "rate", "samples", "millis", "bytes", "sha256");
        require("audio/wav".equals(string(result, "mime")) && "PCM_S16LE".equals(string(result, "codec"))
                && sha.equals(string(result, "sha256")));
        int samples = (audio.length - 44) / 2;
        number(result, "rate", 16000);
        number(result, "samples", samples);
        number(result, "millis", (samples + 15) / 16);
        number(result, "bytes", audio.length);
        lab.check();
        staged.put(operation, sha);
        if (!lab.current()) { staged.clear(); lab.check(); }
    }

    public synchronized void cancel(UUID operation) throws IOException {
        require(operation != null);
        lab.execute((lab.trial ? lab.resource("voice-uploads/" + operation) : lab.route("voice/" + operation)).delete(), 204, null, 0);
        staged.remove(operation);
    }

    private static UUID detail(JsonObject obj, String kind) {
        fields(obj, "id", "seq", "created_at", "kind", "latitude", "longitude", "accuracy", "sha256");
        require(kind.equals(string(obj, "kind")) && timestamp(obj, "created_at") != null);
        decimal(obj, "seq");
        if ("VOICE".equals(kind)) {
            require(obj.get("latitude").isJsonNull() && obj.get("longitude").isJsonNull()
                    && obj.get("accuracy").isJsonNull() && string(obj, "sha256").matches("[a-f0-9]{64}"));
        }
        return id(obj, "id");
    }

    public synchronized UUID sendVoice(UUID operation) throws IOException {
        require(staged.containsKey(operation));
        JsonObject result = lab.object(lab.route("typed/" + operation + "/VOICE").post(EMPTY));
        UUID message = detail(result, "VOICE");
        require(string(result, "sha256").equals(staged.get(operation)));
        lab.check();
        staged.remove(operation);
        return message;
    }

    static UUID canonical(JsonObject data, String kind) {
        fields(data, "messageId", "serverSequence", "createdAt", "kind", "latitude", "longitude",
                "accuracyMeters", "sha256");
        WireTrial.sequence(data, "serverSequence");
        require(kind.equals(string(data, "kind")) && WireTrial.utc(data));
        if ("VOICE".equals(kind)) {
            require(data.get("latitude").isJsonNull() && data.get("longitude").isJsonNull()
                    && data.get("accuracyMeters").isJsonNull() && string(data, "sha256").matches("[a-f0-9]{64}"));
        } else {
            require("LOCATION".equals(kind) && data.get("sha256").isJsonNull()
                    && Math.abs(coordinate(data, "latitude")) <= 90 && Math.abs(coordinate(data, "longitude")) <= 180
                    && (data.get("accuracyMeters").isJsonNull() || coordinate(data,"accuracyMeters") >= 0));
        }
        return id(data, "messageId");
    }

    public byte[] playback(UUID message) throws IOException {
        require(message != null);
        JsonObject result = lab.object(lab.projection(message, "typed", "typed/" + message));
        require(message.equals(lab.trial ? canonical(result, "VOICE") : detail(result, "VOICE")));
        byte[] audio = lab.execute(lab.projection(message, "audio", "typed/" + message + "/audio"), 200, "audio/wav", 2000000);
        validate(audio);
        require(LabMedia.sha(audio).equals(string(result, "sha256")));
        lab.check();
        return audio;
    }

    String mapUri(UUID message) throws IOException {
        JsonObject data = lab.object(lab.projection(message, "typed", "typed/" + message));
        require(message.equals(lab.trial ? canonical(data, "LOCATION") : detail(data, "LOCATION")) && data.get("sha256").isJsonNull());
        double lat = coordinate(data, "latitude"), lon = coordinate(data, "longitude");
        require(Math.abs(lat) <= 90 && Math.abs(lon) <= 180);
        String accuracy = lab.trial ? "accuracyMeters" : "accuracy";
        require(data.get(accuracy).isJsonNull() || coordinate(data, accuracy) >= 0);
        lab.check();
        String point = lat + "," + lon;
        return "geo:" + point + "?q=" + point;
    }

    private static double coordinate(JsonObject obj, String key) {
        require(obj.get(key).isJsonPrimitive() && obj.getAsJsonPrimitive(key).isNumber());
        double value = obj.get(key).getAsDouble();
        require(Double.isFinite(value));
        return value;
    }

    /** No stored permission. The caller presents a fresh consent decision for this exact send. */
    public UUID sendLocation(double latitude, double longitude, Double accuracy,
            BooleanSupplier confirmOnce) throws IOException {
        lab.check();
        require(Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180
                && (accuracy == null || Double.isFinite(accuracy) && accuracy >= 0));
        if (!confirmOnce.getAsBoolean()) throw new SecurityException("Consent required");
        JsonObject point = new JsonObject();
        point.addProperty("latitude", latitude);
        point.addProperty("longitude", longitude);
        if (accuracy != null) point.addProperty("accuracyMeters", accuracy);
        JsonObject body = new JsonObject();
        body.addProperty("consent", true);
        body.add("point", point);
        JsonObject result = lab.object(lab.route("typed/" + UUID.randomUUID() + "/LOCATION").post(json(body)));
        UUID message = detail(result, "LOCATION");
        require(result.get("sha256").isJsonNull());
        match(result, "latitude", latitude);
        match(result, "longitude", longitude);
        match(result, "accuracy", accuracy);
        lab.check();
        return message;
    }

    private static void match(JsonObject obj, String key, Double expected) {
        require(expected == null ? obj.get(key).isJsonNull()
                : obj.getAsJsonPrimitive(key).isNumber() && obj.get(key).getAsDouble() == expected);
    }
}
