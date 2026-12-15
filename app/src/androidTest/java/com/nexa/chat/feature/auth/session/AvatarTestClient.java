package com.nexa.chat.feature.auth.session;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;

/** Exercises the real session interceptor, terminating requests before network I/O. */
public final class AvatarTestClient {
    public static OkHttpClient scoped(HttpUrl origin, AtomicBoolean active, Interceptor replies) {
        String ephemeral = UUID.randomUUID().toString();
        return ScopedAuthInterceptor.bind(new OkHttpClient(), origin,
                () -> active.get() ? ephemeral : null, () -> active.set(false))
                .newBuilder().addInterceptor(replies).build();
    }
}
