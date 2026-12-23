package com.nexa.chat.feature.messaging.media;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.junit.Test;

/** Published ASCII examples only. No production canonicalization or wire format implied. */
public class OrderedMediaVectorTest {
    private String attachment(int id, char digest) {
        return "[\"" + new UUID(0x4000L, Long.MIN_VALUE + id) + "\",\""
                + String.valueOf(digest).repeat(64) + "\"]";
    }

    private String hash(String body, String first, String second) throws Exception {
        StringBuilder bytes = new StringBuilder("[\"nexa-direct-media-r1\"");
        for (int id = 1; id <= 4; id++) {
            bytes.append(",\"").append(new UUID(0x4000L, Long.MIN_VALUE + id)).append("\"");
        }
        bytes.append(",\"MEDIA\",\"").append(body).append("\",[").append(first)
                .append(",").append(second).append("]]");
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(bytes.toString().getBytes(StandardCharsets.US_ASCII));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    @Test public void exactOrderAndBodyRemainSignificant() throws Exception {
        String a = attachment(5, 'a'), b = attachment(6, 'b');
        assertEquals("adfcdbbe10d1d322c7036c32d63fabe66517fd791fe5c8643bf56250a8d2eb83", hash("", a, b));
        assertEquals("ed13a9c397df03545744bdd454d4d122c6068a7961714c46b67aff1ee423c8f0", hash("", b, a));
        assertEquals("efd160823709f806445e9f6581d4dab0ac9db4e323a7ba7035d03b02532613b1", hash("Hello", a, b));
    }
}
