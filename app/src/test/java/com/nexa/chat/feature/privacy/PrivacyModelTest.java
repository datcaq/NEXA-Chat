package com.nexa.chat.feature.privacy;

import static org.junit.Assert.*;
import androidx.arch.core.executor.testing.InstantTaskExecutorRule;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.*;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.*;
import org.junit.*;

public class PrivacyModelTest {
    @Rule public final InstantTaskExecutorRule main = new InstantTaskExecutorRule();
    private final MockWebServer server = new MockWebServer();
    private final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
    private final UUID epoch = UUID.randomUUID(), user = UUID.randomUUID(), peer = UUID.randomUUID();
    private boolean current = true;
    private PrivacyModel model;

    @Before public void setup() throws Exception {
        server.start();
        model = new PrivacyModel(user, epoch, () -> current, new OkHttpClient.Builder()
                .readTimeout(1, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(), server.url("/"), queue::add);
    }

    @After public void close() throws Exception {
        model.onCleared();
        server.shutdown();
    }

    private void finish() throws Exception {
        var delivery = queue.poll(5, TimeUnit.SECONDS);
        assertNotNull(delivery);
        delivery.run();
    }

    private RecordedRequest expect(String method, String path) throws Exception {
        var request = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(method, request.getMethod());
        assertEquals("/api/v1/users/me/" + path, request.getPath());
        return request;
    }

    private void respond(String json) { server.enqueue(new MockResponse().setBody(json)); }
    private void code(int status) { server.enqueue(new MockResponse().setResponseCode(status)); }

    @Test public void strictWireNoInventedDefaults() throws Exception {
        assertEquals(Long.MAX_VALUE, PrivacyHttp.parse(
                "{\"discoverable\":false,\"version\":9223372036854775807}", true).version);
        for (String version : new String[]{"-1","1.0","1e2","null","\"1\"","9223372036854775808"}) {
            assertThrows(IOException.class, () -> PrivacyHttp.parse(
                    "{\"discoverable\":true,\"version\":" + version + "}", true));
        }
        for (String body : new String[]{"{}","{\"version\":0}","{\"discoverable\":\"false\",\"version\":0}",
                "{\"discoverable\":false,\"version\":0,\"version\":1}"})
            assertThrows(IOException.class, () -> PrivacyHttp.parse(body, true));
        assertThrows(IOException.class, () -> PrivacyHttp.parse("{\"blocked\":1}", false));
        assertNull(model.friend(user, "self"));
        assertThrows(IllegalArgumentException.class,
                () -> PrivacyHttp.request(server.url("/"), user, user, true, -1));
    }

    @Test public void outgoingOnlyEmptyBodyIdempotentNoDirectOrHistoryCall() throws Exception {
        String path = "blocks/" + peer;
        var s = model.friend(peer, "friend");
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        expect("GET", path);
        for (boolean target : new boolean[]{true, false}) {
            code(204);
            s.change(target);
            s.change(target);
            assertEquals(!target, s.value().booleanValue());
            finish();
            assertEquals(0, expect(target ? "PUT" : "DELETE", path).getBodySize());
            s.change(target);
            assertEquals(target, s.value().booleanValue());
            assertEquals(target ? 1 : 0, model.outgoing().size());
        }
        assertEquals(3, server.getRequestCount());
    }

    @Test public void concealedNotFoundRevealsNoReverseState() throws Exception {
        var s = model.friend(peer, "friend");
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        code(404);
        s.change(true);
        finish();
        assertNull(s.value());
        assertEquals(PrivacyModel.State.HIDDEN, s.events().getValue());
        s.change(true);
        assertEquals(2, server.getRequestCount());
    }

    @Test public void lostPutResponseReconcilesOnlyByRead() throws Exception {
        var s = model.friend(peer, "friend");
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        respond("{\"blocked\":true}");
        s.change(true);
        finish();
        finish();
        assertEquals(Boolean.TRUE, s.value());
        for (String method : new String[]{"GET","PUT","GET"}) expect(method, "blocks/" + peer);
        assertEquals(3, server.getRequestCount());
    }

    @Test public void conflictPreservesIntentRequiresExplicitNewWrite() throws Exception {
        var s = model.discovery;
        respond("{\"discoverable\":false,\"version\":8}");
        s.reload();
        finish();
        expect("GET","privacy");
        code(409);
        respond("{\"discoverable\":false,\"version\":10}");
        s.change(true);
        s.change(true);
        finish();
        finish();
        assertEquals("{\"expectedVersion\":8,\"discoverable\":true}", expect("PATCH","privacy").getBody().readUtf8());
        expect("GET","privacy");
        assertEquals(Boolean.TRUE, s.intent());
        assertEquals(PrivacyModel.State.REVIEW, s.events().getValue());
        assertEquals(3, server.getRequestCount());
        respond("{\"discoverable\":true,\"version\":11}");
        s.change(true);
        finish();
        assertEquals("{\"expectedVersion\":10,\"discoverable\":true}", expect("PATCH","privacy").getBody().readUtf8());
        assertEquals(Boolean.TRUE, s.value());
        assertNull(s.intent());
    }

    @Test public void failureDoesNotPublishFalseZero() throws Exception {
        code(503);
        var s = model.discovery;
        s.reload();
        finish();
        s.change(true);
        assertNull(s.value());
        assertEquals(PrivacyModel.State.ERROR, s.events().getValue());
        assertEquals(1, server.getRequestCount());
    }

    @Test public void retiredCallbackAndAccountReplacement() throws Exception {
        respond("{\"discoverable\":true,\"version\":2}");
        model.discovery.reload();
        current = false;
        finish();
        assertNull(model.discovery.value());
        model.onCleared();
        var replacement = new PrivacyModel(UUID.randomUUID(), UUID.randomUUID(), () -> true, new OkHttpClient(),
                server.url("/"), queue::add);
        assertNull(replacement.discovery.value());
        assertTrue(replacement.outgoing().isEmpty());
        assertEquals(PrivacyModel.State.RETIRED, model.discovery.events().getValue());
    }

    private void timeout() {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
    }

    private PrivacyModel.Setting confirmed(boolean blocked) throws Exception {
        var s = model.friend(peer, "Friend");
        respond("{\"blocked\":" + blocked + "}");
        s.reload();
        finish();
        assertEquals(Boolean.valueOf(blocked), s.value());
        return s;
    }

    @Test public void confirmedBlockReadFailureKeepsRecoveryWithoutClaimingCurrentState() throws Exception {
        var s = confirmed(true);
        code(503);
        s.reload();
        finish();
        assertNull(s.value());
        assertEquals(PrivacyModel.State.ERROR, s.events().getValue());
        assertTrue("Owner must still have a reload path when friend is filtered", model.outgoing().contains(s));
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        assertEquals(Boolean.FALSE, s.value());
        assertTrue(model.outgoing().isEmpty());
    }

    @Test public void unblockedThenReadTimeoutDoesNotKeepPermission() throws Exception {
        var s = confirmed(false);
        timeout();
        s.reload();
        finish();
        assertNull(s.value());
        s.change(true);
        assertEquals(2, server.getRequestCount());
        respond("{\"blocked\":true}");
        s.reload();
        finish();
        assertEquals(Boolean.TRUE, s.value());
    }

    @Test public void putTimeoutThenGetFailureKeepsIntentAndNoReplay() throws Exception {
        var s = confirmed(false);
        timeout();
        code(503);
        s.change(true);
        finish();
        assertTrue(s.busy());
        assertNull(s.value());
        finish();
        assertNull(s.value());
        assertTrue(s.intent());
        assertTrue(model.outgoing().contains(s));
        s.change(true);
        assertEquals(3, server.getRequestCount());
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        assertEquals(PrivacyModel.State.REVIEW, s.events().getValue());
        assertEquals(Boolean.TRUE, s.intent());
        assertEquals(4, server.getRequestCount());
    }

    @Test public void putTimeoutThenGetSuccessDoesNotWriteTwice() throws Exception {
        var s = confirmed(false);
        timeout();
        respond("{\"blocked\":true}");
        s.change(true);
        finish();
        finish();
        assertTrue(s.value());
        assertNull(s.intent());
        for (String verb : new String[]{"GET","PUT","GET"}) expect(verb,"blocks/" + peer);
        assertEquals(3, server.getRequestCount());
    }

    @Test public void reauthenticationRequiresFreshReadAndRejectsOldEpochDelivery() throws Exception {
        var s = confirmed(false);
        code(204);
        s.change(true);
        var late = queue.poll(5, TimeUnit.SECONDS);
        assertNotNull(late);
        current = false;
        model.onCleared();
        var fresh = new PrivacyModel(user, UUID.randomUUID(), () -> true, new OkHttpClient(), server.url("/"), queue::add);
        var next = fresh.friend(peer, "Friend");
        late.run();
        assertNull(s.value());
        assertNull(next.value());
        next.change(true);
        assertEquals(2, server.getRequestCount());
        respond("{\"blocked\":false}");
        next.reload();
        finish();
        assertEquals(Boolean.FALSE, next.value());
        fresh.onCleared();
    }

    @Test public void requestShapesAndNullSentinels() throws Exception {
        var origin = server.url("/?ignored=true");
        assertThrows(NullPointerException.class, () -> PrivacyHttp.request(null, user, peer, null, -1));
        assertThrows(NullPointerException.class, () -> PrivacyHttp.request(origin, null, peer, null, -1));
        assertNull(model.friend(null, "Invalid"));
        assertThrows(IllegalArgumentException.class, () -> PrivacyHttp.request(origin, user, null, true, -1));
        assertEquals("/api/v1/users/me/privacy", PrivacyHttp.request(origin,user,null,null,-1).url().encodedPath());
        for (Boolean target : new Boolean[]{null, true, false}) {
            var req = PrivacyHttp.request(origin,user,peer,target,-1);
            assertEquals("/api/v1/users/me/blocks/" + peer, req.url().encodedPath());
            assertNull(req.url().query());
            assertEquals(target == null ? "GET" : target ? "PUT" : "DELETE", req.method());
            if (target == null || !target) assertNull(req.body());
            else assertEquals(0, req.body().contentLength());
        }
    }

    @Test public void ownerReceivesScopedTransitionsOnlyAfterConfirmation() throws Exception {
        var notices = new java.util.ArrayList<PrivacyModel.Notice>();
        var old = model.listen(notices::add);
        var binding = model.listen(notices::add);
        old.close();
        var s = model.friend(peer, "friend");
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        code(204);
        s.change(true);
        s.change(true);
        assertTrue(notices.isEmpty());
        finish();
        respond("{\"blocked\":true}");
        s.reload();
        finish();
        assertEquals(1, notices.size());
        var block = notices.get(0);
        assertEquals(PrivacyModel.Kind.BLOCK_CONFIRMED, block.kind);
        assertEquals(user, block.account);
        assertEquals(epoch, block.epoch);
        assertEquals(peer, block.peer);
        code(204);
        s.change(false);
        finish();
        assertEquals(PrivacyModel.Kind.UNBLOCK_CONFIRMED, notices.get(1).kind);
        binding.close();
        code(204);
        s.change(true);
        finish();
        assertEquals(2, notices.size());
    }

    @Test public void ambiguousWriteAndFailedReadDoNotInventConfirmation() throws Exception {
        var notices = new java.util.ArrayList<PrivacyModel.Kind>();
        model.listen(n -> notices.add(n.kind));
        var s = model.friend(peer, "friend");
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        code(503);
        code(503);
        s.change(true);
        finish();
        finish();
        assertNull(s.value());
        assertEquals(java.util.List.of(PrivacyModel.Kind.BLOCK_UNCERTAIN), notices);
        respond("{\"blocked\":true}");
        s.reload();
        finish();
        assertEquals(java.util.List.of(PrivacyModel.Kind.BLOCK_UNCERTAIN,
                PrivacyModel.Kind.BLOCK_CONFIRMED), notices);
    }

    @Test public void discoveryOptOutHasNoPeerAndDoesNotSignalBlock() throws Exception {
        var notices = new java.util.ArrayList<PrivacyModel.Notice>();
        model.listen(notices::add);
        respond("{\"discoverable\":true,\"version\":1}");
        model.discovery.reload();
        finish();
        respond("{\"discoverable\":false,\"version\":2}");
        model.discovery.change(false);
        finish();
        assertEquals(1, notices.size());
        assertNull(notices.get(0).peer);
        assertEquals(PrivacyModel.Kind.DISCOVERY_CHANGED, notices.get(0).kind);
    }

    @Test public void lateMutationCannotNotifyRetiredEpoch() throws Exception {
        var s = model.friend(peer, "friend");
        model.listen(n -> fail("retired notification"));
        respond("{\"blocked\":false}");
        s.reload();
        finish();
        code(204);
        s.change(true);
        current = false;
        finish();
        model.onCleared();
        assertFalse(model.active());
        assertTrue(model.outgoing().isEmpty());
    }

    @Test public void failedReadAndRepeatedConfirmationDoNotDuplicateRetirement() throws Exception {
        var notices = new java.util.ArrayList<PrivacyModel.Kind>();
        model.listen(n -> notices.add(n.kind));
        var s = model.friend(peer, "friend");
        respond("{\"blocked\":true}");
        s.reload();
        finish();
        code(503);
        s.reload();
        finish();
        assertNull(s.value());
        assertTrue(model.outgoing().contains(s));
        respond("{\"blocked\":true}");
        s.reload();
        finish();
        assertEquals(java.util.List.of(PrivacyModel.Kind.BLOCK_CONFIRMED,
                PrivacyModel.Kind.BLOCK_READ_UNKNOWN), notices);
    }

    @Test public void retainedGuardClosesOnlyMatchingPeerOnceAndUnblockRequiresFreshOpen() throws Exception {
        int[] retired = {0};
        var guard = new DirectPrivacyGuard(model, user, epoch, peer, () -> retired[0]++);
        assertTrue(guard.current(model, user, epoch));
        assertFalse(guard.current(model, user, UUID.randomUUID()));
        assertFalse(guard.current(model, UUID.randomUUID(), epoch));
        var other = model.friend(UUID.randomUUID(), "other");
        respond("{\"blocked\":true}");
        other.reload();
        finish();
        respond("{\"discoverable\":true,\"version\":1}");
        model.discovery.reload();
        finish();
        respond("{\"discoverable\":false,\"version\":2}");
        model.discovery.change(false);
        finish();
        assertEquals(0, retired[0]);
        var setting = model.friend(peer, "peer");
        respond("{\"blocked\":false}");
        setting.reload();
        finish();
        code(204);
        setting.change(true);
        assertEquals(0, retired[0]);
        finish();
        assertEquals(1, retired[0]);
        assertFalse(model.permitsOpenAttempt(user, epoch, peer));
        code(204);
        setting.change(false);
        finish();
        assertTrue(model.permitsOpenAttempt(user, epoch, peer));
        assertFalse(guard.current(model, user, epoch));
        assertEquals(1, retired[0]);
    }

    @Test public void ambiguousPutRetiresBeforeReadAndCannotRestoreOldChat() throws Exception {
        var setting = model.friend(peer, "peer");
        respond("{\"blocked\":false}");
        setting.reload();
        finish();
        int[] retired = {0};
        var guard = new DirectPrivacyGuard(model, user, epoch, peer, () -> retired[0]++);
        code(503);
        respond("{\"blocked\":false}");
        setting.change(true);
        finish();
        assertEquals(1, retired[0]);
        finish();
        assertFalse(guard.current(model, user, epoch));
        assertFalse(model.permitsOpenAttempt(user, epoch, peer));
        assertEquals(1, retired[0]);
    }

    private static final class Window implements androidx.lifecycle.LifecycleOwner {
        final androidx.lifecycle.LifecycleRegistry life = new androidx.lifecycle.LifecycleRegistry(this);
        @Override public androidx.lifecycle.Lifecycle getLifecycle() { return life; }
        Window() { life.setCurrentState(androidx.lifecycle.Lifecycle.State.STARTED); }
    }

    @Test public void noLateReattachAfterRotationAndUnknownReadClosesChat() throws Exception {
        int[] retired = {0}, shown = {0};
        var guard = new DirectPrivacyGuard(model, user, epoch, peer, () -> retired[0]++);
        var old = new Window();
        respond("{\"blocked\":false}");
        guard.recheck(old, () -> fail("old Activity"));
        old.life.setCurrentState(androidx.lifecycle.Lifecycle.State.DESTROYED);
        finish();
        var host = new Window();
        respond("{\"blocked\":false}");
        guard.recheck(host, () -> shown[0]++);
        finish();
        assertEquals(1, shown[0]);
        code(404);
        guard.recheck(host, () -> fail("concealed"));
        finish();
        assertEquals(1, retired[0]);
        assertFalse(guard.current(model, user, epoch));
    }
}
