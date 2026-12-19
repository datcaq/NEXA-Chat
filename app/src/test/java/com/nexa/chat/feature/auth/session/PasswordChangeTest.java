package com.nexa.chat.feature.auth.session;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.*;
import static org.junit.Assert.*;
import static com.nexa.chat.feature.auth.session.PasswordChange.Result.*;

public class PasswordChangeTest {
    private final MockWebServer server = new MockWebServer();
    private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
    private final List<PasswordChange.Result> outcomes = new ArrayList<>();
    private final JsonObject vectors = JsonParser.parseReader(new InputStreamReader(
            getClass().getResourceAsStream("/tv3-policy-vectors.json"),StandardCharsets.UTF_8)).getAsJsonObject();
    private final Instant now = Instant.parse("2026-12-21T12:00:00Z");
    private Instant reading = now;
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(reading,zone); }
        @Override public Instant instant() { return reading; }
    };
    private Runnable waiting;
    private long waitMillis;
    private volatile boolean offlineForChange;
    private boolean live = true;
    private int logout;
    private PasswordChange adapter;
    private PremiumInboxWire.Capabilities caps;

    @Before public void start() throws Exception {
        server.start();
        var origin = HttpUrl.get("https://example.invalid");
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            var r=chain.request();
            if (offlineForChange && r.url().encodedPath().equals("/api/v1/users/me/password"))
                throw new java.io.IOException("connection unavailable before request body");
            return chain.proceed(r.newBuilder().url(server.url(r.url().encodedPath())).build());
        }).followRedirects(false).retryOnConnectionFailure(false).build();
        adapter = new PasswordChange(client,origin,()->live,tasks::add,
                ()->{ logout++; live=false; },clock,(task,millis)->{
                    assertNull(waiting);
                    waiting=task;
                    waitMillis=millis;
                    return true;
                });
        caps = PremiumInboxWire.capabilities("{\"capabilities\":{\"password-change.v1\":true}}");
    }
    @After public void stop() throws Exception { adapter.retire(); server.shutdown(); }
    private void step() throws Exception {
        var run=tasks.poll(5,TimeUnit.SECONDS);
        assertNotNull(run);
        run.run();
    }
    private void issue() { server.enqueue(new MockResponse().setBody(vectors.get("issued").toString())); }
    private boolean submit() {
        return adapter.submit(caps,"<current>".toCharArray(),"<replacement>".toCharArray(),outcomes::add);
    }
    @Test public void policyVectorsAndRetirement() throws Exception {
        issue();
        server.enqueue(new MockResponse().setResponseCode(vectors.get("successHttp").getAsInt()));
        assertTrue(submit());
        assertFalse(submit());
        step();
        assertFalse(submit());
        step();
        assertEquals(List.of(CHANGED),outcomes);
        assertEquals(1,logout);
        assertFalse(submit());
        for(String key:List.of("reauth","change")) {
            var request=server.takeRequest(3,TimeUnit.SECONDS);
            assertNotNull(request);
            assertEquals("POST",request.getMethod());
            assertEquals(key.equals("reauth")?"/api/v1/auth/reauth":"/api/v1/users/me/password",request.getPath());
            assertTrue(vectors.get(key).equals(JsonParser.parseString(request.getBody().readUtf8())));
        }
    }
    private void earlyProof(long aheadNanos) throws Exception {
        var proof=vectors.getAsJsonObject("issued").deepCopy();
        proof.addProperty("expiresAt",now.plusSeconds(300).plusNanos(aheadNanos).toString());
        assertFalse(PasswordChange.issued(proof,now));
        server.enqueue(new MockResponse().setBody(proof.toString()));
        assertTrue(submit());
        step();
        assertNotNull(waiting);
        assertEquals(1,server.getRequestCount());
        assertTrue(outcomes.isEmpty());
        assertFalse(submit());
    }
    @Test public void databaseClockLeadWaitsForOriginalWindowWithoutReauthReplay() throws Exception {
        earlyProof(168_000_001L);
        assertEquals(169,waitMillis);
        server.enqueue(new MockResponse().setResponseCode(204));
        reading=now.plusMillis(waitMillis);
        waiting.run();
        step();
        assertEquals(List.of(CHANGED),outcomes);
        assertEquals(1,logout);
        assertEquals(2,server.getRequestCount());
        assertEquals("/api/v1/auth/reauth",server.takeRequest().getPath());
        assertEquals("/api/v1/users/me/password",server.takeRequest().getPath());
    }
    @Test public void clockStillBehindFailsClosedAfterOneCheck() throws Exception {
        earlyProof(149_000_000L);
        waiting.run();
        assertEquals(List.of(UNAVAILABLE),outcomes);
        assertEquals(0,logout);
        assertEquals(1,server.getRequestCount());
    }
    @Test public void expiredProofAfterSuspensionCannotMutate() throws Exception {
        earlyProof(800_000_000L);
        reading=now.plusSeconds(301);
        waiting.run();
        assertEquals(List.of(UNAVAILABLE),outcomes);
        assertEquals(1,server.getRequestCount());
    }
    @Test public void accountReplacedDuringClockWaitSuppressesCallbackAndMutation() throws Exception {
        earlyProof(150_000_000L);
        live=false;
        reading=now.plusMillis(waitMillis);
        waiting.run();
        assertTrue(outcomes.isEmpty());
        assertEquals(0,logout);
        assertEquals(1,server.getRequestCount());
    }
    @Test public void connectionFailureBeforeChangeBodyRequiresNewExplicitSubmission() throws Exception {
        offlineForChange=true;
        issue();
        assertTrue(submit());
        step(); step();
        assertEquals(List.of(UNAVAILABLE),outcomes);
        assertEquals(1,server.getRequestCount());
        assertEquals(0,logout);
        offlineForChange=false;
        issue();
        server.enqueue(new MockResponse().setResponseCode(204));
        assertTrue(submit());
        step(); step();
        assertEquals(List.of(UNAVAILABLE,CHANGED),outcomes);
        assertEquals(3,server.getRequestCount());
        assertEquals("/api/v1/auth/reauth",server.takeRequest().getPath());
        assertEquals("/api/v1/auth/reauth",server.takeRequest().getPath());
        assertEquals("/api/v1/users/me/password",server.takeRequest().getPath());
    }
    @Test public void byteLimitAndNoNormalization() throws Exception {
        assertTrue(PasswordChange.valid("界".repeat(24).toCharArray()));
        for (String s : List.of(""," \t","界".repeat(24)+"a","\ud800","a".repeat(73)))
            assertFalse(PasswordChange.valid(s.toCharArray()));
        var a="e\u0301".toCharArray();
        var b="é".toCharArray();
        issue();
        server.enqueue(new MockResponse().setResponseCode(400));
        assertTrue(adapter.submit(caps,a,b,outcomes::add));
        assertArrayEquals(new char[2],a);
        assertArrayEquals(new char[1],b);
        step(); step();
        assertTrue(JsonParser.parseString(server.takeRequest().getBody().readUtf8())
                .getAsJsonObject().get("password").getAsString().equals("e\u0301"));
        assertTrue(JsonParser.parseString(server.takeRequest().getBody().readUtf8())
                .getAsJsonObject().get("newPassword").getAsString().equals("é"));
        assertEquals(List.of(INVALID),outcomes);
    }
    @Test public void invalidProofCannotReachMutation() throws Exception {
        var ok=vectors.getAsJsonObject("issued");
        for(String bad:List.of("{}",ok.toString().replace("pc1_","pc2_"),
                ok.toString().replace("12:05:00","12:05:01"),ok.toString().replace("12:05:00","12:00:00"),
                ok.toString().replace("}",",\"extra\":0}"))) {
            server.enqueue(new MockResponse().setBody(bad));
            assertTrue(submit()); step();
            assertEquals(UNAVAILABLE,outcomes.remove(0));
        }
        assertEquals(5,server.getRequestCount());
    }
    @Test public void wrongPasswordAndRateLimitDoNotRetireOrReplay() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(401).setBody("{\"code\":\"INVALID_CREDENTIALS\"}"));
        assertTrue(submit()); step();
        for(int code:List.of(429,503)){
            issue();
            server.enqueue(new MockResponse().setResponseCode(code).setHeader("Retry-After","0"));
            assertTrue(submit()); step(); step();
        }
        assertEquals(List.of(REJECTED,RATE_LIMITED,UNAVAILABLE),outcomes);
        assertEquals(0,logout);
        assertEquals(5,server.getRequestCount());
        server.enqueue(new MockResponse().setResponseCode(401).setBody("{\"code\":\"UNAUTHENTICATED\"}"));
        assertTrue(submit()); step();
        assertEquals(1,logout);
        assertEquals(SIGN_IN_REQUIRED,outcomes.get(3));
    }
    @Test public void ambiguousChangeDoesNotRetry() throws Exception {
        issue();
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        assertTrue(submit()); step(); step();
        assertEquals(List.of(UNKNOWN),outcomes);
        assertEquals(1,logout);
        assertFalse(submit());
        assertEquals(2,server.getRequestCount());
    }
    @Test public void disabledAndAccountSwitch() throws Exception {
        assertFalse(adapter.submit(PremiumInboxWire.capabilities("{\"capabilities\":{}}"),
                "a".toCharArray(),"b".toCharArray(),outcomes::add));
        assertEquals(0,server.getRequestCount());
        issue(); assertTrue(submit()); live=false; step();
        assertEquals(1,server.getRequestCount());
        assertTrue(outcomes.isEmpty());
    }
    @Test public void lateSuccessCannotRetireReplacement() throws Exception {
        issue(); server.enqueue(new MockResponse().setResponseCode(204));
        assertTrue(submit()); step(); live=false; step();
        assertTrue(outcomes.isEmpty());
        assertEquals(0,logout);
    }
}
