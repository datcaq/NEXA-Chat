package com.nexa.chat.fixture;

import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.BuildConfig;

public final class DisposableAuthFixture {
    private DisposableAuthFixture() {}

    public static boolean enabled() {
        String base = BuildConfig.AUTH_BASE_URL;
        return base.startsWith("http://127.0.0.1:")
                || (base.startsWith("https://") && "true".equals(InstrumentationRegistry.getArguments()
                .getString("nexaDisposableHttpsFixture")));
    }
    public static String argument(String name) {
        var arguments = InstrumentationRegistry.getArguments();
        String encoded = arguments.getString(name + "Base64");
        if (encoded != null) {
            return new String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
        return arguments.getString(name);
    }
}
