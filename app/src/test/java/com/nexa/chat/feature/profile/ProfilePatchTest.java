package com.nexa.chat.feature.profile;

import static org.junit.Assert.*;

import androidx.arch.core.executor.testing.InstantTaskExecutorRule;
import com.google.gson.JsonObject;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Rule;
import org.junit.Test;

public class ProfilePatchTest {
    @Rule public final InstantTaskExecutorRule main = new InstantTaskExecutorRule();
    private final UUID id = UUID.randomUUID();
    private final ProfileViewModel model = new ProfileViewModel(Runnable::run, () -> false);
    private final Pending server = new Pending();

    private static final class Pending implements ProfileMutation {
        boolean active = true, cancelled;
        int calls;
        JsonObject body;
        Completion callback;
        public boolean current(UUID user) { return active; }
        public Runnable submit(JsonObject edit, Completion done) {
            calls++;
            body = edit;
            callback = done;
            return () -> cancelled = true;
        }
    }

    private String json(UUID user, long version) {
        return "{\"id\":\"" + user + "\",\"displayName\":\"An\",\"bio\":\"Bio\","
                + "\"avatarUrl\":null,\"profileComplete\":false,\"version\":" + version + "}";
    }

    private SelfProfile profile(long version) throws Exception {
        return SelfProfile.parse(json(id, version), id);
    }

    private void start() throws Exception {
        model.bind(profile(3), server);
        model.edit();
        model.updateDraft("Changed", "Bio");
        model.submit();
    }

    @Test public void supplementaryCharactersAndMalformedUnicode() {
        String emoji = "😀";
        assertTrue(ProfileMutation.valid(emoji.repeat(80), true));
        assertFalse(ProfileMutation.valid(emoji.repeat(81), true));
        assertTrue(ProfileMutation.valid(emoji.repeat(500), false));
        assertFalse(ProfileMutation.valid(emoji.repeat(501), false));
        assertFalse(ProfileMutation.valid("\ud800", false));
        assertFalse(ProfileMutation.valid("a\nb", true));
        assertFalse(ProfileMutation.valid("\0", false));
        assertFalse(ProfileMutation.valid(ProfileMutation.stripName("\u2003 "), true));
    }

    @Test public void clearVersusOmit() throws Exception {
        var edit = ProfileMutation.changes(profile(9), "An", "");
        assertFalse(edit.has("displayName"));
        assertTrue(edit.get("bio").isJsonNull());
        assertFalse(ProfileMutation.changes(profile(9), " Bob ", "Bio").has("bio"));
    }

    @Test public void recreationKeepsSinglePendingSaveAndNewVersion() throws Exception {
        start();
        model.bind(profile(3), new Pending());
        model.submit();
        assertEquals(1, server.calls);
        assertEquals(3, server.body.get("expectedVersion").getAsLong());
        assertEquals("Changed", model.visibleName());
        server.callback.finish(ProfileMutation.Result.OK, profile(4));
        model.bind(profile(3), server);
        assertEquals(4, model.selfProfile().version);
        assertEquals(ProfileViewModel.Phase.SAVED, model.phase().getValue());
    }

    @Test public void conflictAndNetworkFailureRequireGetBeforeExplicitResubmit() throws Exception {
        start();
        server.callback.finish(ProfileMutation.Result.CONFLICT, null);
        assertEquals(ProfileViewModel.Phase.CONFLICT, model.phase().getValue());
        model.submit();
        assertNull(server.body);
        server.callback.finish(ProfileMutation.Result.UNAVAILABLE, null);
        assertEquals("Changed", model.visibleName());
        model.submit();
        server.callback.finish(ProfileMutation.Result.OK, profile(6));
        assertEquals(3, server.calls);
        assertEquals("Changed", model.visibleName());
        model.submit();
        assertEquals(6, server.body.get("expectedVersion").getAsLong());
    }

    @Test public void logoutCancelsAndFencesAdmittedCompletion() throws Exception {
        start();
        model.onCleared();
        server.callback.finish(ProfileMutation.Result.OK, profile(4));
        assertTrue(server.cancelled);
        assertNull(model.selfProfile());
        assertNull(model.visibleName());
    }

    @Test public void retiredEpochCannotPublishIntoNextAccount() throws Exception {
        start();
        server.active = false;
        server.callback.finish(ProfileMutation.Result.OK, profile(4));
        assertEquals(3, model.selfProfile().version);
        UUID other = UUID.randomUUID();
        model.bind(SelfProfile.parse(json(other, 1), other), new Pending());
        server.callback.finish(ProfileMutation.Result.OK, profile(4));
        assertEquals(other, model.selfProfile().id);
        assertEquals("An", model.visibleName());
    }

    @Test public void patchWireAndIdentityFailure() throws Exception {
        try (var http = new MockWebServer()) {
            http.start();
            var adapter = new ProfileHttp(id, () -> true, new OkHttpClient(), http.url("/"), Runnable::run);
            var results = new ArrayBlockingQueue<ProfileMutation.Result>(1);
            http.enqueue(new MockResponse().setBody(json(UUID.randomUUID(), 4)));
            adapter.submit(ProfileMutation.changes(profile(3), "An", ""), (result, data) -> results.add(result));
            assertEquals(ProfileMutation.Result.UNAVAILABLE, results.poll(5, TimeUnit.SECONDS));
            var request = http.takeRequest();
            assertEquals("PATCH", request.getMethod());
            assertEquals("/api/v1/users/me", request.getPath());
            assertEquals("{\"expectedVersion\":3,\"bio\":null}", request.getBody().readUtf8());
        }
    }
}
