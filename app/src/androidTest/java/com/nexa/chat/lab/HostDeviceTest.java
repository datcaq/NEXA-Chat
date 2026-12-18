package com.nexa.chat.lab;

import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.lifecycle.Lifecycle;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.nexa.chat.ui.MessageColumn;
import com.nexa.chat.ui.MessageDecorations;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class HostDeviceTest {
    @Test public void sharedInlineViewerGalleryAndRetirement() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            for (boolean group : new boolean[]{false, true}) {
                var loaded = new CountDownLatch(1);
                var verify = new AtomicReference<Runnable>();
                scenario.onActivity(activity -> {
                    var scroll = new ScrollView(activity);
                    var column = new MessageColumn(activity);
                    scroll.addView(column);
                    var body = new LinearLayout(activity);
                    body.setOrientation(LinearLayout.VERTICAL);
                    body.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));
                    var screen = new com.nexa.chat.ui.ConversationScreen(activity, group, "Fixture", scroll, body, null);
                    screen.bind(() -> true, list -> {});
                    screen.show();
                    var images = new com.nexa.chat.feature.messaging.realtime.ConversationImages(activity, screen, () -> true);
                    var bitmap = android.graphics.Bitmap.createBitmap(100,100,android.graphics.Bitmap.Config.ARGB_8888);
                    var output = new java.io.ByteArrayOutputStream();
                    bitmap.compress(group ? android.graphics.Bitmap.CompressFormat.PNG :
                            android.graphics.Bitmap.CompressFormat.JPEG, 95, output);
                    bitmap.recycle();
                    var file = new com.nexa.chat.feature.messaging.realtime.ConversationImages.Entry(
                            UUID.randomUUID(), group ? "image/png" : "image/jpeg", "Fixture",
                            sink -> sink.accept(output.toByteArray()), () -> {});
                    var stub = new TextView(activity);
                    column.addView(stub, -2, -2);
                    images.inline(column, stub, file, loaded::countDown);
                    verify.set(() -> {
                        var tile = column.getChildAt(0);
                        assertTrue(tile.performClick());
                        screen.pop();
                        assertTrue(screen.isShowing());
                        images.showGallery(Collections.singletonList(file));
                        screen.pop();
                        assertTrue(screen.isShowing());
                        images.close();
                        assertFalse(tile.hasOnClickListeners());
                        screen.dismiss();
                    });
                });
                assertTrue(loaded.await(10, TimeUnit.SECONDS));
                scenario.onActivity(activity -> verify.get().run());
            }
        }
    }

    final UUID room = UUID.randomUUID(), lineage = UUID.randomUUID(), id = UUID.randomUUID();
    final Scope scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

    @Test public void groupFirstDownloadRendersVerifiedBytesOnceBeforeObservation() throws Exception {
        var bitmap = android.graphics.Bitmap.createBitmap(90, 90, android.graphics.Bitmap.Config.ARGB_8888);
        var output = new java.io.ByteArrayOutputStream();
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output);
        bitmap.recycle();
        byte[] png = output.toByteArray();
        UUID attachment = UUID.randomUUID();
        var metadata = new com.google.gson.JsonObject();
        metadata.addProperty("id", attachment.toString());
        metadata.addProperty("mime", "image/png");
        metadata.addProperty("length", png.length);
        metadata.addProperty("sha", LabMedia.sha(png));
        String path = "/api/lab/v3/" + room + "/" + lineage + "/4/history/" + id + "/media";
        var downloads = new AtomicInteger();
        var checks = new AtomicInteger();
        var http = new OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            var url = request.url();
            var response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK");
            if (url.encodedPath().equals(path + "/" + attachment) && "offset=0".equals(url.query())) {
                downloads.incrementAndGet();
                return response.body(ResponseBody.create(png, MediaType.get("application/octet-stream"))).build();
            }
            String json = aggregate(false);
            if (url.encodedPath().equals(path)) {
                checks.incrementAndGet();
                json = "[" + metadata + "]";
            }
            return response.body(ResponseBody.create(json, MediaType.get("application/json"))).build();
        }).build();
        var observed = new CountDownLatch(1);
        var close = new AtomicReference<Runnable>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var lab = new LabTransport(HttpUrl.get("https://localhost/"), http,
                        new ChatAdmission(scope, Type.GROUP, room, lineage, 4), () -> true);
                var host = new ChatHost(activity, lab, () -> {});
                var scroll = new ScrollView(activity);
                var column = new MessageColumn(activity);
                scroll.addView(column);
                var body = new LinearLayout(activity);
                body.setOrientation(LinearLayout.VERTICAL);
                body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
                var extras = new MessageDecorations(column, host.actions(), null);
                host.mount(body, new EditText(activity), extras, () -> true);
                var screen = new com.nexa.chat.ui.ConversationScreen(activity, true, "Fixture", scroll, body, null);
                host.groupScreen(screen, new LinearLayout(activity));
                screen.bind(() -> true, list -> {});
                screen.show();
                var bubble = column.message("📎", false, null, "📎", host::active);
                extras.bind(bubble, id, null, null);
                host.groupBubble(id, bubble, observed::countDown);
                extras.publish();
                close.set(() -> {
                    host.close();
                    assertFalse(host.active());
                    screen.dismiss();
                });
            });
            try {
                assertTrue(observed.await(10, TimeUnit.SECONDS));
                assertEquals(2, checks.get());
                assertEquals(1, downloads.get());
            } finally { scenario.onActivity(activity -> close.get().run()); }
        }
    }

    @Test public void androidCancelUsesOperationAndAmbiguousSettlementBlocksDeletion() throws Exception {
        UUID attachment = UUID.randomUUID(), op = UUID.randomUUID(), client = UUID.randomUUID();
        List<String> calls = new ArrayList<>();
        var http = new OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            calls.add(request.method() + " " + request.url().encodedPath());
            var reply = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture");
            if (request.method().equals("POST")) throw new java.net.SocketTimeoutException();
            if (request.method().equals("DELETE"))
                return reply.code(204).body(ResponseBody.create(new byte[0], null)).build();
            String body = "{\"attachmentId\":\"" + attachment + "\"}";
            return reply.code(200).body(ResponseBody.create(body, MediaType.get("application/json"))).build();
        }).build();
        for (boolean settle : new boolean[]{false,true}) {
            try (var lab = new LabTransport(HttpUrl.get("https://localhost/"), http,
                    new ChatAdmission(scope, Type.GROUP, room, lineage, 4), () -> true)) {
                LabMedia media = new LabMedia(lab);
                assertEquals(attachment, media.upload(op, "application/pdf", "%PDF-1".getBytes()));
                if (settle) {
                    assertThrows(IOException.class, () -> media.settle(client, "caption",
                            Collections.singletonList(attachment)));
                    assertThrows(IllegalArgumentException.class, () -> media.cancel(attachment));
                } else {
                    media.cancel(attachment);
                    media.cancel(attachment);
                }
            }
        }
        String path = "/api/lab/v3/" + room + "/" + lineage + "/4/";
        assertEquals(Arrays.asList("PUT " + path + "uploads/" + op, "DELETE " + path + "uploads/" + op,
                "PUT " + path + "uploads/" + op, "POST " + path + "media"), calls);
    }

    @Test public void scopedPickerRejectsChangedSessionPeriodAndVisibility() {
        ChatAdmission original = new ChatAdmission(scope, Type.GROUP, room, lineage, 4);
        assertTrue(LabFiles.matches(original, new ChatAdmission(scope, Type.GROUP, room, lineage, 4)));
        assertFalse(LabFiles.matches(original, new ChatAdmission(scope, Type.GROUP, room, UUID.randomUUID(), 4)));
        assertFalse(LabFiles.matches(original, new ChatAdmission(scope, Type.GROUP, room, lineage, 5)));
        assertFalse(LabFiles.matches(original, new ChatAdmission(scope, Type.GROUP, UUID.randomUUID(), lineage, 4)));
        assertFalse(LabFiles.matches(original, new ChatAdmission(
                new Scope(scope.account(), UUID.randomUUID(), scope.sessionId()), Type.GROUP, room, lineage, 4)));
    }

    @Test public void deniedPermissionDoesNotRecordOrSend() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var lab = new LabTransport(HttpUrl.get("https://localhost/"), new OkHttpClient(),
                        new ChatAdmission(scope, Type.DIRECT, room, lineage, 4), () -> true);
                var audio = new LabAudio(new LabTyped(lab));
                var denied = new android.content.ContextWrapper(activity) {
                    @Override public int checkSelfPermission(String name) {
                        return android.content.pm.PackageManager.PERMISSION_DENIED;
                    }
                };
                assertThrows(IllegalArgumentException.class, () -> audio.record(denied, new AtomicBoolean(true)));
                audio.close();
                lab.close();
            });
        }
    }

    @Test public void authorizedReceiptRendersAndRetirementScrubs() throws Exception {
        AtomicReference<ChatHost> owner = new AtomicReference<>();
        AtomicReference<MessageColumn> column = new AtomicReference<>();
        AtomicInteger receipts = new AtomicInteger();
        var http = new OkHttpClient.Builder().addInterceptor(chain -> {
            String path = chain.request().url().encodedPath();
            String json;
            if (path.endsWith("/receipt")) {
                receipts.incrementAndGet();
                json = "{\"messageId\":\"" + id + "\",\"deliveredAt\":null,\"readAt\":\"2026-01-01T00:00:00Z\"}";
            } else if (path.endsWith("/reply")) json = "{\"replyToMessageId\":null}";
            else if (path.endsWith("/reactions/" + id))
                json = "{\"messageId\":\"" + id + "\",\"scope\":\"DIRECT_VISIBLE\",\"mine\":null,\"revision\":\"2\",\"counts\":{}}";
            else throw new IOException();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                    .message("OK").body(ResponseBody.create(json, MediaType.get("application/json"))).build();
        }).build();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var lab = new LabTransport(HttpUrl.get("https://localhost/"), http,
                        new ChatAdmission(scope, Type.DIRECT, room, lineage, 4), () -> true);
                var host = new ChatHost(activity, lab, () -> {});
                owner.set(host);
                var layout = new LinearLayout(activity);
                var timeline = new MessageColumn(activity);
                column.set(timeline);
                var decorations = new MessageDecorations(timeline, host.actions(), null);
                host.mount(layout, new EditText(activity), decorations, () -> true);
                var bubble = timeline.message("test", true, null, "test", host::active);
                decorations.bind(bubble, id, null, null);
                host.row(id, true);
                decorations.publish();
                assertFalse(hasReceipt(timeline));
            });
            AtomicBoolean seen = new AtomicBoolean();
            for (int i = 0; i < 100 && !seen.get(); i++) {
                scenario.onActivity(a -> seen.set(hasReceipt(column.get())));
                Thread.sleep(25);
            }
            assertTrue(seen.get());
            assertEquals(1, receipts.get());
            scenario.onActivity(activity -> {
                owner.get().subscribed(frame -> true);
                assertFalse(hasReceipt(column.get()));
            });
            scenario.moveToState(Lifecycle.State.CREATED);
            scenario.onActivity(activity -> {
                assertFalse(owner.get().active());
                owner.get().close();
                assertFalse(hasReceipt(column.get()));
            });
            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.onActivity(activity -> {
                owner.get().row(id, true);
                assertFalse(owner.get().active());
                assertEquals(1, receipts.get());
            });
        }
    }

    @Test public void groupComposerAndReactionUseLabPortsAndCancelDoesNotSendLocation() throws Exception {
        var requests = new LinkedBlockingQueue<String>();
        UUID reply = UUID.randomUUID();
        var http = new OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            String path = request.url().encodedPath();
            String json;
            if (request.body() != null) {
                okio.Buffer buffer = new okio.Buffer();
                request.body().writeTo(buffer);
                var body = com.google.gson.JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
                requests.add(request.method() + " " + path + " " + body);
                if (path.endsWith("/reply")) {
                    body.remove("body");
                    body.addProperty("messageId", reply.toString());
                    json = body.toString();
                } else json = aggregate(true);
            } else if (path.endsWith("/reply")) json = "{\"replyToMessageId\":null}";
            else json = aggregate(false);
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                    .message("OK").body(ResponseBody.create(json, MediaType.get("application/json"))).build();
        }).build();
        var bound = new AtomicReference<ChatHost>();
        var binding = new AtomicReference<MessageDecorations>();
        var panel = new AtomicReference<LabControls>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var lab = new LabTransport(HttpUrl.get("https://localhost/"), http,
                        new ChatAdmission(scope, Type.GROUP, room, lineage, 4), () -> true);
                var host = new ChatHost(activity, lab, () -> {});
                bound.set(host);
                var layout = new LinearLayout(activity);
                var timeline = new MessageColumn(activity);
                var decorations = new MessageDecorations(timeline, host.actions(), null);
                binding.set(decorations);
                host.mount(layout, new EditText(activity), decorations, () -> true);
                panel.set((LabControls) layout.getChildAt(0));
                var bubble = timeline.message("original", false, null, "original", host::active);
                decorations.bind(bubble, id, null, null);
                host.row(id, false);
                decorations.publish();
            });
            AtomicBoolean loaded = new AtomicBoolean();
            for (int i = 0; i < 100 && !loaded.get(); i++) {
                scenario.onActivity(activity -> loaded.set(bound.get().actions().reactions.get(id) != null));
                Thread.sleep(25);
            }
            assertTrue(loaded.get());
            scenario.onActivity(activity -> {
                var actions = bound.get().actions();
                actions.select(id);
                AtomicBoolean accepted = new AtomicBoolean();
                assertTrue(binding.get().interceptReply("reply", () -> accepted.set(true)));
                assertTrue(accepted.get());
                assertTrue(actions.reactions.toggle(id, "👍"));
            });
            String prefix = "/api/lab/v3/" + room + "/" + lineage + "/4/";
            String sent = requests.poll(4, TimeUnit.SECONDS);
            assertNotNull(sent);
            assertTrue(sent.startsWith("POST " + prefix + "reply "));
            assertTrue(sent.contains("\"replyToMessageId\":\"" + id + "\""));
            assertTrue(requests.poll(4, TimeUnit.SECONDS).startsWith("PUT " + prefix + "reactions/" + id));
            scenario.onActivity(activity -> {
                var controls = panel.get();
                controls.location();
                controls.dialog.cancel();
            });
            assertNull(requests.poll(250, TimeUnit.MILLISECONDS));
            scenario.onActivity(activity -> {
                assertEquals("👍", bound.get().actions().reactions.get(id).mine);
                assertNull(bound.get().actions().pending());
                bound.get().close();
            });
        }
    }

    private String aggregate(boolean changed) {
        return "{\"messageId\":\"" + id + "\",\"scope\":\"SELF_ONLY\","
                + (changed ? "\"mine\":\"👍\",\"revision\":\"5\",\"counts\":{\"👍\":\"1\"}}"
                        : "\"mine\":null,\"revision\":\"2\",\"counts\":{}}");
    }

    private boolean hasReceipt(MessageColumn column) {
        for (int i = 0; i < column.getChildCount(); i++) {
            var child = column.getChildAt(i);
            if (child instanceof TextView && column.getContext().getString(R.string.messaging_receipt_read)
                    .contentEquals(((TextView) child).getText())) return true;
        }
        return false;
    }
}
