package com.nexa.chat.feature.messaging.realtime;

import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.gson.JsonParser;
import com.nexa.chat.BuildConfig;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import com.nexa.chat.feature.messaging.media.AttachmentMetadata;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.webrtc.SurfaceViewRenderer;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Two independent AVD processes. The runner supplies private one-use input, never a bearer. */
public class V4ConversationDeviceTest {
    private MainActivity host;
    private DirectChatViewModel chat;
    private boolean caller;
    private String mode;
    private File cache;

    private static Object read(Object instance, String name) {
        try {
            var field = instance.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void log(String event) {
        Log.i("V4Room", "t=" + SystemClock.elapsedRealtime() + " " + event);
    }

    private void ui(Runnable task) {
        var future = new FutureTask<Void>(task, null);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(future);
        try { future.get(); } catch (Exception e) { throw new AssertionError(e); }
    }

    private void await(String step, BooleanSupplier condition) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 45000;
        boolean[] done = {false};
        do {
            ui(() -> done[0] = condition.getAsBoolean());
            if (done[0]) { log(step); return; }
            Thread.sleep(150);
        } while (SystemClock.elapsedRealtime() < deadline);
        log("timeout " + step);
        fail(step);
    }

    private View find(View v, String label) {
        if (!v.isShown() || !v.isEnabled()) return null;
        if (v.isClickable() && (label.equals(v.getContentDescription())
                || v instanceof TextView && label.contentEquals(((TextView)v).getText()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) {
                View child = find(group.getChildAt(i), label);
                if (child != null) return child;
            }
        }
        return null;
    }

    private View button(int label) {
        for (View window : WindowInspector.getGlobalWindowViews()) {
            var result = find(window, host.getString(label));
            if (result != null) return result;
        }
        return null;
    }

    private void click(int label) throws Exception {
        await("click " + host.getResources().getResourceEntryName(label), () -> {
            var v = button(label);
            return v != null && v.performClick();
        });
    }

    private void marker(String name) throws Exception {
        log("waiting " + name);
        var file = new File(cache, "v4-" + name);
        long until = SystemClock.elapsedRealtime()+60000;
        while (!file.exists() && SystemClock.elapsedRealtime()<until) Thread.sleep(150);
        assertTrue(file.delete());
    }

    private void exchange(String phase) throws Exception {
        String mine = phase + (caller ? "-A" : "-B");
        String other = phase + (caller ? "-B" : "-A");
        ui(() -> assertTrue(chat.send(mine)));
        await("text " + phase, () -> chat.changes().getValue().pending == null &&
                chat.changes().getValue().messages.stream().filter(m -> !m.own && other.equals(m.text)).count() == 1 &&
                chat.changes().getValue().messages.stream().filter(m -> m.own && mine.equals(m.text)).count() == 1);
    }

    private void media(String stamp) throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        try {
            var result = new CompletableFuture<DirectMediaRest.Outcome>();
            byte[] png = android.util.Base64.decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=", 0);
            String name = stamp + (caller ? "A" : "B") + ".png";
            String other = stamp + (caller ? "B" : "A") + ".png";
            DirectMediaComposer[] composer = new DirectMediaComposer[1];
            ui(() -> {
                var binding = chat.composer(cache.toPath(), worker);
                composer[0] = binding;
                var client = binding.client;
                try {
                    var scope = read(chat,"admission");
                    UUID room = (UUID)read(read(chat,"chat"),"conversation");
                    UUID grant = (UUID)read(read(chat,"chat"),"grant");
                    assertNotNull(scope);
                    assertTrue(binding.submit(c -> client.prepareDirect(room, grant, AttachmentMetadata.Kind.IMAGE,
                            "image/png", name, new ByteArrayInputStream(png)), result::complete));
                } catch (RuntimeException e) { throw new AssertionError(e); }
            });
            assertEquals(DirectMediaRest.Outcome.PERSISTED, result.get(30, TimeUnit.SECONDS));
            log("media sent");
            var received = new CompletableFuture<byte[]>();
            await("media live", () -> {
                for (var row : chat.changes().getValue().messages) if (!row.own)
                    for (var file : row.attachments) if (other.equals(file.originalFileName)) {
                        assertTrue(chat.downloadMedia(composer[0].client, file, worker, bytes ->
                            worker.execute(() -> {
                                try (bytes; var sink = new okio.Buffer()) {
                                    bytes.writeTo(sink);
                                    received.complete(sink.readByteArray());
                                } catch (Exception e) { received.completeExceptionally(e); }
                            }),received::completeExceptionally));
                        return true;
                    }
                return false;
            });
            assertArrayEquals(png,received.get(30,TimeUnit.SECONDS));
            ui(composer[0]::close);
            log("media verified");
        } finally { worker.shutdown(); }
    }

    private void verifyReleased() throws Exception {
        await("terminal", () -> button(android.R.string.ok) != null);
        ui(() -> {
            var peer = read(read(read(chat, "calls"), "call"), "peer");
            assertEquals(true, read(peer, "closed"));
            assertEquals(false, read(peer, "capturing"));
            assertNull(read(peer, "surfaces"));
            log("peer closed, camera stopped, surfaces released");
        });
    }

    private void checkStats() throws Exception {
        long priorIn = 0, priorOut = 0, priorSamples = 0;
        for (int i = 0; i < 24; i++) {
            Thread.sleep(250);
            var stats = new CompletableFuture<org.webrtc.RTCStatsReport>();
            ui(() -> {
                var current = read(read(chat, "calls"), "call");
                var pc = (org.webrtc.PeerConnection)read(read(current, "peer"), "pc");
                log("ICE " + pc.iceConnectionState());
                pc.getStats(stats::complete);
            });
            var all = stats.get(4,TimeUnit.SECONDS).getStatsMap();
            boolean relay = false;
            long packets = 0, samples = 0, sent = 0;
            for (var stat : all.values()) {
                var fields = stat.getMembers();
                // Only counters and protocol states. Never log candidate addresses, IDs or SDP.
                if ("transport".equals(stat.getType()))
                    log("dtls=" + fields.get("dtlsState"));
                if ("video".equals(fields.get("kind")) && ("inbound-rtp".equals(stat.getType())
                        || "outbound-rtp".equals(stat.getType()) || "media-source".equals(stat.getType()))) {
                    var counters = new StringBuilder(stat.getType());
                    for (String key : new String[]{"frames","packetsSent","packetsReceived","bytesSent",
                            "bytesReceived","framesEncoded","framesDecoded","framesRendered"})
                        if (fields.get(key) instanceof Number) counters.append(" ").append(key).append("=").append(fields.get(key));
                    log(counters.toString());
                }
                if ("transport".equals(stat.getType())) {
                    var pair = all.get(fields.get("selectedCandidatePairId"));
                    if (pair == null) continue;
                    var a = all.get(pair.getMembers().get("localCandidateId"));
                    var b = all.get(pair.getMembers().get("remoteCandidateId"));
                    relay = a != null && b != null && "relay".equals(a.getMembers().get("candidateType"))
                            && "relay".equals(b.getMembers().get("candidateType"));
                }
                if ("outbound-rtp".equals(stat.getType()) && "audio".equals(fields.get("kind")))
                    sent = ((Number)fields.getOrDefault("packetsSent",0)).longValue();
                if ("inbound-rtp".equals(stat.getType()) && "audio".equals(fields.get("kind"))) {
                    packets = ((Number)fields.getOrDefault("packetsReceived",0)).longValue();
                    samples = ((Number)fields.getOrDefault("totalSamplesReceived",0)).longValue();
                }
            }
            log("relayPair=" + relay + " audioIn=" + packets + " audioOut=" + sent + " samples=" + samples);
            if (relay && packets > priorIn && samples > priorSamples && sent > priorOut) {
                log("relay/relay audio packets=" + packets + " samples=" + samples + " sent=" + sent);
                if (priorIn > 0) return;
                priorIn = packets;
                priorSamples = samples;
                priorOut = sent;
            }
        }
        fail("Missing selected relay or inbound audio");
    }

    private void video() throws Exception {
        var local = new CountDownLatch(1);
        var remote = new CountDownLatch(1);
        ui(() -> {
            for (int label : new int[]{R.string.call_local_video,R.string.call_remote_video}) {
                var renderer = (SurfaceViewRenderer) findRenderer(label);
                assertNotNull(renderer);
                renderer.addFrameListener(frame -> {
                    if (frame != null) {
                        (label == R.string.call_local_video ? local : remote).countDown();
                        frame.recycle();
                    }
                }, .1f);
            }
        });
        assertTrue(local.await(12,TimeUnit.SECONDS));
        log("local preview");
        assertTrue(remote.await(12,TimeUnit.SECONDS));
        log("remote frame");
    }

    private View findRenderer(int label) {
        for (View window : WindowInspector.getGlobalWindowViews()) {
            var match = renderer(window,host.getString(label));
            if (match != null) return match;
        }
        return null;
    }

    private View renderer(View v, String label) {
        if (v instanceof SurfaceViewRenderer && label.equals(v.getContentDescription())) return v;
        if (v instanceof ViewGroup) {
            var group = (ViewGroup)v;
            for (int i=0;i<group.getChildCount();i++) {
                View found=renderer(group.getChildAt(i),label);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test public void pairedRoom() throws Exception {
        assumeTrue("paired".equals(InstrumentationRegistry.getArguments().getString("tv2V4")));
        assertTrue(BuildConfig.STAGE_CALLING && BuildConfig.STAGE_MEDIA);
        assertTrue("https://10.0.2.2:36444".equals(BuildConfig.AUTH_BASE_URL)
                || "https://127.0.0.1:36444".equals(BuildConfig.AUTH_BASE_URL));
        cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        File input = new File(cache,"v4-input");
        com.google.gson.JsonObject cfg;
        try (var in = new FileReader(input)) { cfg = JsonParser.parseReader(in).getAsJsonObject(); }
        finally { input.delete(); }
        caller = cfg.get("caller").getAsBoolean();
        mode = cfg.get("mode").getAsString();
        var peer = UUID.fromString(cfg.get("peer").getAsString());
        String stamp = cfg.get("stamp").getAsString();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(a -> host = a);
            var auth = (ForegroundAuthSession) read(host,"auth");
            await("auth ready", () -> !auth.restoring());
            var restored = auth.sessions().currentSnapshot().getCurrentUserId();
            if (restored == null) {
                var login = new CompletableFuture<ForegroundAuthSession.Result>();
                ui(() -> auth.login(cfg.get("phone").getAsString(),cfg.get("password").getAsString(),login::complete));
                assertEquals(ForegroundAuthSession.Result.SUCCESS,login.get(30,TimeUnit.SECONDS));
            } else {
                assertEquals(UUID.fromString(cfg.get("self").getAsString()), restored);
            }
            await("home", () -> read(host,"mountedScope") != null);
            ui(() -> {
                try {
                    var open = MainActivity.class.getDeclaredMethod("openDirectChat", SessionSnapshot.class,
                            UUID.class, UUID.class, UUID.class);
                    open.setAccessible(true);
                    open.invoke(host,read(host,"mountedScope"),peer,null,null);
                    chat = (DirectChatViewModel)read(host,"chat");
                    assertNotNull(chat);
                    chat.changes().observe(host, s -> log("chat " + s.state));
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
            await("chat ready", chat::presentationReady);
            if ("media".equals(mode)) {
                marker("start");
                media(stamp);
                return;
            }
            await("calling ready", () -> button(R.string.v4_voice)!=null);
            if (caller) {
                marker("start");
                click("video".equals(mode) ? R.string.v4_video : R.string.v4_voice);
            } else if ("cancel".equals(mode) || "missed".equals(mode)) {
                await("incoming", () -> button(R.string.v4_accept) != null);
                log("controls done");
            } else click("reject".equals(mode) ? R.string.v4_decline : R.string.v4_accept);
            if ("missed".equals(mode)) {
                await("ring expired", () -> button(android.R.string.ok) != null);
                if (caller) await("history confirms missed", () -> {
                    var ended = (com.nexa.chat.feature.calling.DirectCall)read(read(chat,"calls"),"call");
                    return ended != null && ended.outcome().name().equals("MISSED");
                });
                ui(() -> {
                    var ended = (com.nexa.chat.feature.calling.DirectCall)read(read(chat,"calls"),"call");
                    log("ring outcome " + ended.outcome());
                    if (caller) assertEquals("MISSED", ended.outcome().name());
                });
            } else if ("cancel".equals(mode)) {
                if (caller) { log("controls done"); marker("end"); click(R.string.v4_cancel); }
            } else if (!"reject".equals(mode)) {
                await("connected", () -> button(R.string.v4_mute)!=null);
                checkStats();
                if ("video".equals(mode)) video();
                exchange(stamp+"during");
                ui(() -> {
                    var route = button(R.string.v4_speaker);
                    if (route == null) route = button(R.string.v4_ear);
                    if (route != null) { assertTrue(route.performClick()); log("route requested"); }
                    else log("route unsupported");
                });
                Thread.sleep(400);
                click(R.string.v4_mute);
                click(R.string.v4_unmute);
                if ("video".equals(mode)) {
                    click(R.string.v4_flip);
                    Thread.sleep(1200);
                    click(R.string.v4_disable);
                    click(R.string.v4_enable);
                    await("camera re-enabled", () -> button(R.string.v4_disable) != null);
                    video();
                }
                if ("recover".equals(mode)) {
                    log("cut ready");
                    await("recovered", () -> button(R.string.v4_unmute)!=null);
                    click(R.string.v4_unmute);
                    checkStats();
                    exchange(stamp+"recovered");
                }
                log("controls done");
                if (caller) { marker("end"); click(R.string.v4_end); }
            }
            verifyReleased();
            click(android.R.string.ok);
            exchange(stamp+"after");
            if ("repeat".equals(mode)) {
                // The reverse invite may already be visible when the previous text settles.
                if (caller) click(R.string.v4_accept);
                else click(R.string.v4_voice);
                await("second connected", () -> button(R.string.v4_mute) != null);
                checkStats();
                exchange(stamp+"second");
                if (!caller) click(R.string.v4_end);
                verifyReleased();
                click(android.R.string.ok);
                exchange(stamp+"finished");
            }
            log("done");
        }
    }
}
