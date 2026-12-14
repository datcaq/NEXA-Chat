package com.nexa.chat.feature.auth.session;

import static org.junit.Assert.*;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

public class SelfProfileTest {
    private final UUID user = UUID.randomUUID();
    private final String json = "{\"id\":\"" + user + "\",\"displayName\":null,\"bio\":null,"
            + "\"avatarUrl\":null,\"profileComplete\":false,\"version\":0}";

    @Test public void preservesExactLongAndOpaqueMetadata() throws IOException {
        var profile = SelfProfile.parse(json.replace("null", "\"metadata\"")
                .replace("false", "true").replace(":0}", ":" + Long.MAX_VALUE + "}"), user);
        assertEquals(user, profile.id);
        assertEquals("metadata", profile.displayName);
        assertEquals("metadata", profile.bio);
        assertEquals("metadata", profile.avatarUrl);
        assertTrue(profile.profileComplete);
        assertEquals(Long.MAX_VALUE, profile.version);
    }

    @Test public void explicitNullsAreNotMissingFields() throws IOException {
        var profile = SelfProfile.parse(json, user);
        assertNull(profile.displayName);
        assertNull(profile.bio);
        assertNull(profile.avatarUrl);
        assertFalse(profile.profileComplete);
        assertEquals(0, profile.version);
        for (String field : new String[]{"displayName", "bio", "avatarUrl"}) {
            String key = "\"" + field + "\":null";
            reject(json.replace(key + ",", ""));
            for (String invalid : new String[]{"true", "7", "[]", "{}"})
                reject(json.replace(key, key.replace("null", invalid)));
        }
    }

    @Test public void rejectsCoercionsOverflowAndAmbiguity() {
        for (String bad : new String[]{"-1", "0.0", "1e2", "9223372036854775808",
                "\"1\"", "true", "null", "[]", "01", "NaN"})
            reject(json.replace(":0}", ":" + bad + "}"));
        for (String bad : new String[]{"0", "null", "\"true\"", "{}"})
            reject(json.replace("false", bad));
        reject(json.replace(",\"version\":0", ""));
        reject(json.replace("\"profileComplete\":false,", ""));
        reject(json.replace(":0}", ":0,\"version\":1}"));
        reject(json + "{}");
    }

    @Test public void deniesMissingMalformedAndForeignIdentity() {
        reject(json.replace(user.toString(), UUID.randomUUID().toString()));
        reject(json.replace(user.toString(), "1-2-3-4-5"));
        reject(json.replace("\"id\"", "\"other\""));
        reject(json.replace("\"" + user + "\"", "null"));
    }

    private void reject(String body) {
        assertThrows(IOException.class, () -> SelfProfile.parse(body, user));
    }
}
