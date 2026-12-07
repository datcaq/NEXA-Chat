package com.nexa.chat.feature.auth.session;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;

public class ScopedAuthInterceptorTest {
    @Test public void onlyConfiguredOriginGetsCurrentBearerAndNoRedirectIsFollowed() throws Exception {
        try (var server = new MockWebServer(); var foreign = new MockWebServer()) {
            var auth = new AtomicReference<>("fixture-a");
            var client = ScopedAuthInterceptor.bind(new OkHttpClient(), server.url("/"), auth::get);
            server.enqueue(new MockResponse().setResponseCode(302)
                    .setHeader("Location", foreign.url("/different-origin")));
            try (var response = client.newCall(new Request.Builder().url(server.url("/fixture"))
                    .header("Authorization", "Bearer caller-input").build()).execute()) {
                assertEquals(302, response.code());
            }
            var request = server.takeRequest();
            assertEquals("Bearer fixture-a", request.getHeader("Authorization"));
            assertEquals("no-store", request.getHeader("Cache-Control"));
            assertEquals(0, foreign.getRequestCount());
            assertThrows(IOException.class, () -> client.newCall(
                    new Request.Builder().url(foreign.url("/fixture")).build()).execute());
            assertEquals(0, foreign.getRequestCount());
        }
    }

    @Test public void lateResponseIsDroppedAndRetiredClientCannotAttachReplacementCredential()
            throws Exception {
        try (var server = new MockWebServer()) {
            var account = new AtomicReference<>("fixture-a");
            var client = ScopedAuthInterceptor.bind(new OkHttpClient(), server.url("/"),
                    () -> "fixture-a".equals(account.get()) ? "fixture-a" : null);
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) {
                    account.set("fixture-b");
                    return new MockResponse().setBody("old private result");
                }
            });
            var request = new Request.Builder().url(server.url("/fixture")).build();
            assertThrows(ForegroundAuthSession.ScopeExpired.class,
                    () -> client.newCall(request).execute());
            assertEquals(1, server.getRequestCount());
            assertEquals("Bearer fixture-a", server.takeRequest().getHeader("Authorization"));
            assertThrows(ForegroundAuthSession.ScopeExpired.class,
                    () -> client.newCall(request).execute());
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test public void evenServerRequestedImmediateFollowUpDoesNotRepeatMutation() throws Exception {
        try (var server = new MockWebServer()) {
            var client = ScopedAuthInterceptor.bind(new OkHttpClient(), server.url("/"), () -> "fixture-a");
            server.enqueue(new MockResponse().setResponseCode(503).setHeader("Retry-After", "0"));
            server.enqueue(new MockResponse().setResponseCode(200));
            var body = okhttp3.RequestBody.create("fixture-body", okhttp3.MediaType.get("text/plain"));
            var request = new Request.Builder().url(server.url("/fixture")).post(body).build();
            assertThrows(IOException.class, () -> client.newCall(request).execute());
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test public void currentUnauthorizedResponseRetiresClientWithoutReplay() throws Exception {
        try (var server = new MockWebServer()) {
            var account = new AtomicReference<>("fixture-a");
            var client = ScopedAuthInterceptor.bind(new OkHttpClient(), server.url("/"),
                    account::get, () -> account.set(null));
            server.enqueue(new MockResponse().setResponseCode(401));
            var request = new Request.Builder().url(server.url("/fixture")).build();
            try (var response = client.newCall(request).execute()) {
                assertEquals(401, response.code());
                assertNull(account.get());
            }
            assertThrows(ForegroundAuthSession.ScopeExpired.class, () -> client.newCall(request).execute());
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test public void rejectedCredentialDoesNotInvokeConfiguredAuthenticatorOrReplay()
            throws Exception {
        try (var server = new MockWebServer()) {
            var template = new OkHttpClient.Builder().authenticator((route, response) -> {
                fail("Contacts authentication must not automatically replay");
                return null;
            }).build();
            var client = ScopedAuthInterceptor.bind(template, server.url("/"), () -> "fixture-a");
            server.enqueue(new MockResponse().setResponseCode(401));
            try (var response = client.newCall(
                    new Request.Builder().url(server.url("/fixture")).build()).execute()) {
                assertEquals(401, response.code());
            }
            assertEquals(1, server.getRequestCount());
        }
    }
}
