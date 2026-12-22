package com.nexa.chat.feature.messaging.v4;

import com.google.gson.JsonElement;
import java.io.IOException;

/** Equality-only token. Absent on legacy contacts and DIRECT lists. */
public final class PeerAvatar {
    private PeerAvatar() {}
    public static String reference(JsonElement value) throws IOException {
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || !value.getAsString().matches("[A-Za-z0-9_-]{64}"))
            throw new IOException("Invalid avatar metadata");
        return value.getAsString();
    }
}
