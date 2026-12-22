package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import static org.junit.Assert.*;

public final class PrivateProjectionTest {
    private final MockWebServer server = new MockWebServer();
    private final BlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    private final UUID group = UUID.randomUUID(), invite = UUID.randomUUID(), period = UUID.randomUUID();
    private final String code = UUID.randomUUID().toString();
    private PrivateProjection port;
    private int error, hits;
    private boolean live = true;
    private PrivateProjection.Preview preview;

    @Before public void start() throws Exception {
        server.start();
        var http = new OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            return chain.proceed(request.newBuilder().url(server.url(request.url().encodedPath())).build());
        }).build();
        port = new PrivateProjection(http,HttpUrl.get("https://example.test/"),() -> live,main::add,
                () -> preview = null,status -> error = status,true,true);
    }
    @After public void end() throws Exception { port.close(); server.shutdown(); }
    private Runnable next() throws Exception { return Objects.requireNonNull(main.poll(5,TimeUnit.SECONDS)); }
    private void image() {
        server.enqueue(new MockResponse().setHeader("Cache-Control","no-store")
                .setHeader("Content-Type","image/jpeg").setBody("fixture"));
        port.avatar("a".repeat(64),bytes -> hits++);
    }
    @Test public void staleAndRetiredImagesCannotReappear() throws Exception {
        image(); next().run();
        var request = server.takeRequest();
        assertEquals("1",request.getHeader("X-Nexa-Peer-Avatar"));
        assertEquals("/api/v1/contacts/avatars/"+"a".repeat(64),request.getPath());
        image(); Runnable delayed = next(); port.avatar(null,b -> fail()); delayed.run();
        image(); live = false; next().run();
        assertEquals(1,hits);
    }
    @Test public void deniedImageClearsAndNeverRetries() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404));
        port.avatar("x".repeat(64),b -> fail()); next().run();
        assertEquals(404,error); assertEquals(1,server.getRequestCount());
    }
    private void scan(String expires) throws Exception {
        var body = new JsonObject();
        body.addProperty("groupId",group.toString()); body.addProperty("title","group");
        body.addProperty("expiresAt",expires);
        server.enqueue(new MockResponse().setBody(body.toString()));
        port.preview(code,p -> preview = p); next().run();
    }
    @Test public void explicitSingleConfirm() throws Exception {
        scan("2099-01-01T00:00:00Z");
        assertEquals(1,server.getRequestCount());
        assertEquals("/api/v1/group-invitations/qr/preview",server.takeRequest().getPath());
        var original = preview;
        var body = new JsonObject();
        body.addProperty("groupId",group.toString()); body.addProperty("invitationId",invite.toString());
        server.enqueue(new MockResponse().setBody(body.toString()));
        port.confirm(original,(g,i) -> {assertEquals(group,g);assertEquals(invite,i);hits++;});
        next().run();
        assertEquals(1,hits);
        assertEquals("/api/v1/group-invitations/qr/confirm",server.takeRequest().getPath());
        assertThrows(IllegalStateException.class,() -> port.confirm(original,(g,i) -> fail()));
    }
    @Test public void expiryRetirementAndWrongRecipient() throws Exception {
        scan("2000-01-01T00:00:00Z");
        assertThrows(IllegalStateException.class,() -> port.confirm(preview,(g,i) -> fail()));
        server.enqueue(new MockResponse().setResponseCode(404));
        port.preview(code,p -> fail()); next().run();
        assertNull(preview); assertEquals(404,error);
        scan("2099-01-01T00:00:00Z"); var old = preview;
        port.invalidate();
        assertThrows(IllegalStateException.class,() -> port.confirm(old,(g,i) -> fail()));
        assertEquals(3,server.getRequestCount());
    }
    @Test public void malformedScanRetiresThePreviousChoiceWithoutEchoingInput() throws Exception {
        scan("2099-01-01T00:00:00Z");
        var old = preview;
        var failure = assertThrows(IllegalArgumentException.class, () -> port.preview("private-input",p -> fail()));
        assertFalse(failure.getMessage().contains("private-input"));
        assertNull(preview);
        assertThrows(IllegalStateException.class, () -> port.confirm(old,(g,i) -> fail()));
        assertEquals(1,server.getRequestCount());
    }
    @Test public void ownerWrites() throws Exception {
        var operation = UUID.randomUUID();
        for (String action : List.of("issue","refresh","revoke")) {
            if (action.equals("revoke")) {
                server.enqueue(new MockResponse().setResponseCode(204));
                port.revoke(group,invite,period,code,() -> hits++);
            } else {
                server.enqueue(new MockResponse().setResponseCode(409));
                port.issueOrRefresh(group,invite,period,operation,action.equals("issue")?null:code,(s,t)->fail());
            }
            next().run();
            var request = server.takeRequest();
            assertEquals("POST",request.getMethod());
            assertEquals("/api/v1/groups/"+group+"/invitations/"+invite+"/qr/"+action,request.getPath());
            assertEquals(period.toString(),request.getHeader("X-Membership-Period"));
            var json = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
            assertEquals(!action.equals("issue"),json.has("opaque"));
            assertEquals(!action.equals("revoke"),json.has("operationId"));
        }
        assertEquals(409,error); assertEquals(1,hits);
    }
}
