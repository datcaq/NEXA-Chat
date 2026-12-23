package com.nexa.chat.feature.messaging;

import static org.junit.Assert.*;

import android.os.Looper;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.realtime.DirectChatViewModel;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.UUID;
import java.util.concurrent.*;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.Test;

public class DirectCloseTest {
    @Test public void privatePoolEvictionWaitsForDispatcherWhileUiClosesSynchronously() throws Exception {
        // Use only the debug build's existing loopback exception, never change TLS policy.
        org.junit.Assume.assumeTrue(android.security.NetworkSecurityPolicy.getInstance()
                .isCleartextTrafficPermitted("127.0.0.1"));
        var release = new CountDownLatch(1);
        var io = Executors.newSingleThreadExecutor();
        var peer = Executors.newSingleThreadExecutor();
        var client = new OkHttpClient.Builder().dispatcher(new Dispatcher(io)).build();
        try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(5000);
            var served = peer.submit(() -> {
                try (var socket = server.accept()) {
                    socket.setSoTimeout(10000);
                    var in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                    while (!in.readLine().isEmpty()) { }
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n"
                            .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    assertEquals(-1, in.read());
                }
                return true;
            });
            try (var response = client.newCall(new Request.Builder()
                    .url("http://127.0.0.1:" + server.getLocalPort()).build()).execute()) {
                assertEquals(200, response.code());
            }
            assertEquals(1, client.connectionPool().idleConnectionCount());
            io.submit(() -> release.await(10, TimeUnit.SECONDS));
            var template = DirectChatViewModel.class.getDeclaredField("template");
            template.setAccessible(true);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                assertSame(Looper.getMainLooper(), Looper.myLooper());
                try (var auth = new ForegroundAuthSession("https://example.invalid")) {
                    var model = new DirectChatViewModel(auth, "https://example.invalid",
                            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
                    try { template.set(model, client); }
                    catch (IllegalAccessException error) { throw new AssertionError(error); }
                    model.close();
                    model.close();
                    assertEquals(1, client.connectionPool().idleConnectionCount());
                }
            });
            release.countDown();
            io.submit(() -> assertNotSame(Looper.getMainLooper(), Looper.myLooper())).get(5, TimeUnit.SECONDS);
            assertEquals(0, client.connectionPool().connectionCount());
            assertTrue(served.get(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            client.connectionPool().evictAll();
            io.shutdownNow();
            peer.shutdownNow();
        }
    }
}
