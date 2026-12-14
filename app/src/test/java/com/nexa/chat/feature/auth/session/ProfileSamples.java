package com.nexa.chat.feature.auth.session;

import java.io.IOException;
import java.util.UUID;

public final class ProfileSamples {
    public static ForegroundAuthSession.SelfProfile read(UUID user) throws IOException {
        return ForegroundAuthSession.SelfProfile.parse("{\"id\":\"" + user
                + "\",\"displayName\":null,\"bio\":\"Bio\",\"avatarUrl\":\"https://example.invalid/photo\","
                + "\"profileComplete\":false,\"version\":9007199254740993}", user);
    }
}
