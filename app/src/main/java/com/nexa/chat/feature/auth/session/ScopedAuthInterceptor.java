package com.nexa.chat.feature.auth.session;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import okhttp3.Authenticator;
import okhttp3.CacheControl;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Response;

/** Adds the bearer only to requests for the verified session's configured origin. */
final class ScopedAuthInterceptor implements Interceptor {
    private final HttpUrl origin;
    private final Supplier<String> currentBearer;
    private final Runnable onUnauthorized;

    private ScopedAuthInterceptor(HttpUrl origin, Supplier<String> currentBearer, Runnable onUnauthorized) {
        this.origin = origin;
        this.currentBearer = currentBearer;
        this.onUnauthorized = onUnauthorized;
    }

    static OkHttpClient bind(OkHttpClient template, HttpUrl origin, Supplier<String> currentBearer) {
        return bind(template, origin, currentBearer, () -> {});
    }

    static OkHttpClient bind(OkHttpClient template, HttpUrl origin, Supplier<String> currentBearer,
                             Runnable onUnauthorized) {
        return template.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE)
                .cache(null)
                .addInterceptor(new ScopedAuthInterceptor(origin, currentBearer, onUnauthorized))
                .addNetworkInterceptor(chain -> {
                    var request = chain.request();
                    Dispatch dispatch = request.tag(Dispatch.class);
                    // OkHttp can still follow up specific HTTP responses, such as 503 + Retry-After: 0.
                    if (dispatch == null || !dispatch.attempted.compareAndSet(false, true)) {
                        throw new IOException("Authenticated request replay refused");
                    }
                    String bearer = currentBearer.get();
                    if (bearer == null || !("Bearer " + bearer).equals(request.header("Authorization"))) {
                        throw new ForegroundAuthSession.ScopeExpired();
                    }
                    return chain.proceed(request);
                })
                .build();
    }

    @Override public Response intercept(Chain chain) throws IOException {
        var request = chain.request();
        var target = request.url();
        if (!origin.scheme().equals(target.scheme()) || !origin.host().equals(target.host())
                || origin.port() != target.port()) {
            throw new IOException("Unapproved authenticated request origin");
        }

        String bearer = currentBearer.get();
        if (bearer == null) throw new ForegroundAuthSession.ScopeExpired();
        if (!Objects.equals(bearer, currentBearer.get())) throw new ForegroundAuthSession.ScopeExpired();
        var reply = chain.proceed(request.newBuilder()
                .tag(Dispatch.class, new Dispatch())
                .header("Authorization", "Bearer " + bearer)
                .cacheControl(new CacheControl.Builder().noStore().build())
                .build());
        if (!Objects.equals(bearer, currentBearer.get())) {
            reply.close();
            throw new ForegroundAuthSession.ScopeExpired();
        }
        if (reply.code() == 401) onUnauthorized.run();
        return reply;
    }

    private static final class Dispatch {
        final AtomicBoolean attempted = new AtomicBoolean();
    }
}
