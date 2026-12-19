package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import static org.junit.Assert.*;

public class GlobalUnreadTest {
    private final Scope scope = new Scope(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
    private Scope live=scope;
    private final MockWebServer server=new MockWebServer();
    private final BlockingQueue<Runnable> tasks=new LinkedBlockingQueue<>();
    private final List<Long> updates=new ArrayList<>();
    private PremiumInboxWire.Capabilities caps;
    private GlobalUnread badge;

    @Before public void start() throws Exception {
        server.start();
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            var r=chain.request();
            assertNull(r.url().encodedQuery());
            return chain.proceed(r.newBuilder().url(server.url(r.url().encodedPath())).build());
        }).build();
        badge = new GlobalUnread(client,HttpUrl.get("https://example.invalid"),scope,()->live,tasks::add);
        badge.observe(updates::add);
        caps=PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true,\"global-unread.v1\":true}}");
    }
    @After public void stop() throws Exception { badge.close(); server.shutdown(); }
    private void enqueue(String value) { server.enqueue(new MockResponse().setBody("{\"unreadCount\":"+value+"}")); }
    private Runnable take() throws Exception {
        var next=tasks.poll(5,TimeUnit.SECONDS);
        assertNotNull(next);
        return next;
    }
    @Test public void officialPolicyVectors() throws Exception {
        var data=JsonParser.parseReader(new InputStreamReader(
                getClass().getResourceAsStream("/tv3-policy-vectors.json"),StandardCharsets.UTF_8)).getAsJsonObject();
        List<Long> got=new ArrayList<>();
        for(var row:data.getAsJsonArray("badge")) got.add(GlobalUnread.parse(row.toString()));
        assertEquals(Arrays.asList(null,0L,3L,2147483648L),got);
        for(var bad:data.getAsJsonArray("invalidBadge"))
            assertThrows(IOException.class,()->GlobalUnread.parse(bad.toString()));
        for(String invalid:List.of("9223372036854775808","true","1.0","1e3","0,\"unreadCount\":2"))
            assertThrows(IOException.class,()->GlobalUnread.parse("{\"unreadCount\":"+invalid+"}"));
        assertEquals(Long.valueOf(Long.MAX_VALUE),GlobalUnread.parse("{\"unreadCount\":9223372036854775807}"));
    }
    @Test public void independentRefreshAndFreshestOnly() throws Exception {
        badge.bind(PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true}}"));
        badge.refresh();
        assertEquals(0,server.getRequestCount());
        enqueue("3"); badge.bind(caps);
        Runnable late=take();
        enqueue("2147483648"); badge.refresh(); take().run(); late.run();
        assertEquals(Long.valueOf(2147483648L),badge.value());
        enqueue("0"); badge.refresh(); take().run();
        assertEquals(Long.valueOf(0),badge.value());
        enqueue("null"); badge.refresh(); take().run();
        assertNull(badge.value());
        for(int i=0;i<4;i++){
            var req=server.takeRequest();
            assertEquals("GET",req.getMethod());
            assertEquals("/api/v1/inbox/global-unread",req.getPath());
        }
    }
    @Test public void staleAccountAndInvalidation() throws Exception {
        enqueue("3"); badge.bind(caps);
        var old=take(); badge.invalidate(); old.run();
        assertNull(badge.value());
        enqueue("4"); badge.bind(caps);
        var late=take(); live=new Scope(scope.account(),UUID.randomUUID(),UUID.randomUUID());
        late.run(); assertNull(badge.value());
        assertFalse(updates.contains(4L));
        live=scope; badge.refresh();
        assertEquals(2,server.getRequestCount());
    }
    @Test public void failureClearsCachedValue() throws Exception {
        for(int status:List.of(401,404,503)){
            enqueue("3"); badge.bind(caps); take().run();
            server.enqueue(new MockResponse().setResponseCode(status)); badge.refresh(); take().run();
            assertNull(badge.value());
        }
    }
}
