package com.nexa.chat.feature.profile;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import androidx.exifinterface.media.ExifInterface;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStore;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.gson.JsonObject;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import org.junit.Test;

public class AvatarBindingTest {
    private final UUID user = UUID.randomUUID();
    private final ViewModelStore store = new ViewModelStore();
    private final Bitmap photo = Bitmap.createBitmap(3, 7, Bitmap.Config.ARGB_8888);
    private final CountDownLatch sent = new CountDownLatch(1);
    private final SelfProfile original = profile(1, null);
    private ProfileViewModel model;
    private final Fake api = new Fake();

    private SelfProfile profile(int version, String path) {
        try {
            return SelfProfile.parse("{\"id\":\"" + user + "\",\"displayName\":\"An\",\"bio\":null,"
                    + "\"avatarUrl\":" + (path == null ? "null" : "\"" + path + "\"")
                    + ",\"profileComplete\":true,\"version\":" + version + "}", user);
        } catch (IOException e) { throw new AssertionError(e); }
    }

    private final class Fake implements AvatarRemote {
        int uploads, reads;
        boolean live = true, cancelled;
        Completion reply;
        long version;

        public boolean current(UUID id) { return live && id.equals(user); }
        public Runnable upload(SelfProfile base, AvatarUpload file, Completion done) {
            uploads++;
            version = base.version;
            reply = done;
            sent.countDown();
            return () -> cancelled = true;
        }
        public Runnable retrieve(SelfProfile base, ImageResult result) {
            reads++;
            result.finish(true, photo.copy(Bitmap.Config.ARGB_8888, false));
            return () -> {};
        }
        public Runnable submit(JsonObject edit, Completion done) {
            if (edit == null) done.finish(Result.OK, profile(5, null));
            else {
                assertEquals(1, edit.get("expectedVersion").getAsLong());
                done.finish(Result.OK, profile(2, null));
            }
            return () -> {};
        }
    }

    private void mount(MainActivity a) {
        a.getSupportFragmentManager().beginTransaction().replace(R.id.main_content,
                ProfileFragment.editable(original, store, api)).commitNow();
        model = new ViewModelProvider((androidx.lifecycle.ViewModelStoreOwner) () -> store, new ViewModelProvider.NewInstanceFactory())
                .get(ProfileViewModel.class);
    }

    private void start(MainActivity a) {
        mount(a);
        model.edit();
        model.finishPreview(model.beginPreview(), photo);
        model.updateDraft("An", "Edited");
        model.submit();
        assertSame(photo, model.preview());
        assertTrue(a.findViewById(R.id.profile_upload_avatar).performClick());
        model.uploadAvatar();
    }

    @org.junit.After public void cleanup() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(store::clear);
    }

    @Test public void rotationAndPatchThenUploadRefreshesOwnerOnce() {
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(this::start);
            awaitSend();
            host.recreate();
            host.onActivity(a -> {
                mount(a);
                assertSame(photo, model.preview());
                assertNull(model.storedAvatar());
                assertEquals(2, api.version);
                assertEquals(1, api.uploads);
                api.reply.finish(ProfileMutation.Result.OK, profile(3, AvatarRemote.PATH));
                assertEquals(3, model.selfProfile().version);
                assertNull(model.preview());
                assertEquals(1, api.reads);
                assertNotNull(model.storedAvatar());
                assertEquals(ProfileViewModel.Phase.UPLOADED, model.phase().getValue());
                store.clear();
                assertNull(model.storedAvatar());
            });
        }
    }

    private void awaitSend() {
        try { assertTrue(sent.await(10, TimeUnit.SECONDS)); }
        catch (InterruptedException e) { throw new AssertionError(e); }
    }

    @Test public void conflictRequiresReload() { failure(ProfileMutation.Result.CONFLICT); }
    @Test public void ambiguousUploadRequiresReload() { failure(ProfileMutation.Result.UNAVAILABLE); }
    private void failure(ProfileMutation.Result result) {
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(this::start);
            awaitSend();
            host.onActivity(a -> {
                api.reply.finish(result, null);
                assertFalse(model.canUpload());
                model.uploadAvatar();
                assertEquals(1, api.uploads);
                assertEquals(2, model.selfProfile().version);
                model.submit();
                assertEquals(5, model.selfProfile().version);
                assertSame(photo, model.preview());
                assertTrue(model.canUpload());
                assertEquals(1, api.uploads);
            });
        }
    }

    @Test public void retiredScopeCannotReadOrPublish() {
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(this::start);
            awaitSend();
            host.onActivity(a -> {
                api.live = false;
                store.clear();
                assertTrue(api.cancelled);
                api.reply.finish(ProfileMutation.Result.OK, profile(3, AvatarRemote.PATH));
                assertNull(model.preview());
                assertNull(model.selfProfile());
                assertEquals(0, api.reads);
            });
        }
    }

    @Test public void ownerGetUsesOnlyFixedPathAndRejectsBadImages() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        var images = new ArrayBlockingQueue<String>(1);
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            if (!request.url().toString().equals("https://example.invalid" + AvatarRemote.PATH))
                throw new IOException();
            int n = requests.incrementAndGet();
            if (n == 4) throw new java.net.SocketTimeoutException();
            var bytes = new ByteArrayOutputStream();
            if (n == 1) photo.compress(Bitmap.CompressFormat.PNG, 100, bytes);
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(n == 2 ? 404 : n == 3 ? 503 : 200).message("test")
                    .body(ResponseBody.create(bytes.toByteArray(), MediaType.get("image/png"))).build();
        }).build();
        var http = new ProfileHttp(user, () -> true, client, HttpUrl.get("https://example.invalid"), Runnable::run);
        AvatarRemote.ImageResult result = (ok, image) -> images.add(!ok ? "error" : image == null ? "empty" : "ok");
        http.retrieve(profile(1, "https://other.invalid/image"), result);
        assertEquals("error", images.poll());
        assertEquals(0, requests.get());
        for (String expected : new String[]{"ok","empty","error","error","error"}) {
            http.retrieve(profile(2, AvatarRemote.PATH), result);
            assertEquals(expected, images.poll(5, TimeUnit.SECONDS));
        }
        assertEquals(5, requests.get());
    }

    @Test public void authenticatedPostChecksVersionAndRetiresOn401() throws Exception {
        var active = new java.util.concurrent.atomic.AtomicBoolean(true);
        var origin = HttpUrl.get("https://example.invalid");
        var calls = new AtomicInteger();
        var client = com.nexa.chat.feature.auth.session.AvatarTestClient.scoped(origin, active, chain -> {
            Request r = chain.request();
            if (!"POST".equals(r.method()) || !AvatarRemote.PATH.equals(r.url().encodedPath())
                    || r.header("Authorization") == null || !(r.body() instanceof MultipartBody))
                throw new IOException("Unexpected upload");
            int n = calls.incrementAndGet();
            if (n == 4) throw new java.net.SocketTimeoutException();
            String json = "{\"id\":\"" + user + "\",\"displayName\":\"An\",\"bio\":null,"
                    + "\"avatarUrl\":\"/api/v1/users/me/avatar\",\"profileComplete\":true,"
                    + "\"version\":" + (n == 2 ? 7 : 2) + "}";
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
                    .code(n == 5 ? 401 : n == 3 ? 409 : 200).message("test")
                    .body(ResponseBody.create(json, MediaType.get("application/json"))).build();
        });
        var responses = new ArrayBlockingQueue<ProfileMutation.Result>(1);
        var delivered = new CountDownLatch(1);
        var adapter = new ProfileHttp(user, active::get, client, origin, task -> {
            task.run();
            if (!active.get()) delivered.countDown();
        });
        var image = AvatarUpload.encode(photo);
        for (var expected : new ProfileMutation.Result[]{ProfileMutation.Result.OK,
                ProfileMutation.Result.UNAVAILABLE, ProfileMutation.Result.CONFLICT,
                ProfileMutation.Result.UNAVAILABLE}) {
            adapter.upload(original, image, (status, updated) -> responses.add(status));
            assertEquals(expected, responses.poll(5, TimeUnit.SECONDS));
        }
        adapter.upload(original, image, (status, updated) -> responses.add(status));
        assertTrue(delivered.await(5, TimeUnit.SECONDS));
        assertFalse(active.get());
        assertTrue(responses.isEmpty());
        assertEquals(5, calls.get());
    }

    @Test public void exifRotationAndOversize() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File image = File.createTempFile("orientation", ".jpg", context.getCacheDir());
        try {
            try (var stream = new FileOutputStream(image)) {
                assertTrue(photo.compress(Bitmap.CompressFormat.JPEG, 95, stream));
            }
            var exif = new ExifInterface(image);
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, "6");
            exif.saveAttributes();
            try (var stream = new FileInputStream(image)) {
                Bitmap rotated = AvatarPreview.decode(stream);
                assertEquals(7, rotated.getWidth());
                assertEquals(3, rotated.getHeight());
            }
        } finally { image.delete(); }
        assertThrows(IOException.class, () -> AvatarPreview.fromServer(
                new ByteArrayInputStream(new byte[2097153]), "image/png"));
    }
}
