package com.nexa.chat.feature.auth.session;

import static org.junit.Assert.*;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

public class ServerSessionIdentityTest {
    private final UUID sid = UUID.randomUUID();
    private final String login = "{\"sessionId\":\"" + sid + "\"}";
    private final String jwt = "{\"sid\":\"" + sid + "\"}";

    @Test public void sameSessionAcrossChangedClaimsAndNewLogin() throws Exception {
        assertEquals(sid, ForegroundAuthSession.correlatedSessionId(login, jwt));
        assertEquals(sid, ForegroundAuthSession.correlatedSessionId(login,
                "{\"exp\":123,\"sid\":\"" + sid + "\"}"));
        UUID next = UUID.randomUUID();
        assertEquals(next, ForegroundAuthSession.correlatedSessionId(
                "{\"sessionId\":\"" + next + "\"}", "{\"sid\":\"" + next + "\"}"));
    }

    @Test public void rejectsMismatchAndAbsentOrNonCanonicalIdentityOnEitherSide() {
        for (String bad : new String[]{"{}", "{\"sid\":null}", "{\"sid\":1}",
                "{\"sid\":\"1-2-3-4-5\"}", "{\"sid\":\"" + UUID.randomUUID() + "\"}",
                "{\"sid\":\"" + sid + "\",\"sid\":\"" + sid + "\"}"}) {
            assertThrows(IOException.class, () -> ForegroundAuthSession.correlatedSessionId(login, bad));
            assertThrows(IOException.class, () -> ForegroundAuthSession.correlatedSessionId(
                    bad.replace("\"sid\"", "\"sessionId\""), jwt));
        }
    }
}
