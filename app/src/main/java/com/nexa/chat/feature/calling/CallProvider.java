package com.nexa.chat.feature.calling;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.BuildConfig;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import java.util.*;
import java.util.function.*;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import org.webrtc.Camera2Enumerator;
import org.webrtc.CameraVideoCapturer;

/** V4 binding. One listener registration per authenticated subscription, not per call. */
public final class CallProvider implements ConversationCalls {
    public static ConversationCalls create(UUID peer) {
        return BuildConfig.STAGE_CALLING ? new CallProvider(peer) : null;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final UUID peer;
    private final Set<UUID> retired = new HashSet<>();
    private Context context;
    private CallController controller;
    private Room room;
    private Active active;
    private Recovery recovery;

    private CallProvider(UUID peer) { this.peer = peer; }

    @Override public void attach(Context context, CallController controller) {
        this.context = context.getApplicationContext();
        this.controller = controller;
    }

    private static final class Room {
        final ChatAdmission chat;
        final UUID generation, subscription;
        final OkHttpClient http;
        final HttpUrl origin;
        final BooleanSupplier current;
        final Predicate<String> send;
        final LongSupplier serverTime;
        final IncomingCallHost incoming;
        String ready;
        volatile boolean live = true;

        Room(ChatAdmission chat, UUID generation, UUID subscription, OkHttpClient http,
             HttpUrl origin, BooleanSupplier current, Predicate<String> send,
             LongSupplier serverTime, CallController controller) {
            this.chat = chat;
            this.generation = generation;
            this.subscription = subscription;
            this.http = http;
            this.origin = origin;
            this.current = current;
            this.send = send;
            this.serverTime = serverTime;
            incoming = new IncomingCallHost(generation, () -> live && current.getAsBoolean() ? generation : null,
                    controller::occupied, controller::incoming);
        }

        String sync() {
            var frame = new JsonObject();
            frame.addProperty("type", "call.sync");
            frame.addProperty("connectionGeneration", generation.toString());
            frame.addProperty("subscriptionId", subscription.toString());
            frame.addProperty("conversationId", chat.conversation.toString());
            frame.addProperty("authorityId", chat.lineage.toString());
            frame.addProperty("freshNegotiationV1", true);
            return frame.toString();
        }
    }

    private static final class Recovery {
        final UUID call, caller, generation, subscription;
        final ChatAdmission previous;
        final boolean video;
        final long deadline, expires;
        Recovery(Active old) {
            call = old.scope.id;
            caller = old.scope.caller;
            previous = old.scope.chat;
            video = old.scope.video;
            generation = old.binding.generation;
            subscription = old.binding.subscription;
            deadline = old.codec.nextLeaseAt();
            expires = SystemClock.elapsedRealtime() + CallChannel.REPLAY_MS;
        }
        boolean matches(Room next) {
            return SystemClock.elapsedRealtime() < expires && !generation.equals(next.generation)
                    && !subscription.equals(next.subscription) && previous.session.equals(next.chat.session)
                    && previous.conversation.equals(next.chat.conversation)
                    && previous.lineage.equals(next.chat.lineage) && previous.visibility == next.chat.visibility;
        }
    }

    @Override public void connected(ChatAdmission chat, UUID gen, UUID sub, OkHttpClient http,
                                    HttpUrl origin, BooleanSupplier current, Predicate<String> send, LongSupplier serverTime) {
        if (room != null) disconnected(false);
        if (controller == null) return;
        room = new Room(chat, gen, sub, http, origin, current, send, serverTime, controller);
        if (BuildConfig.DEBUG) android.util.Log.i("V4Calls", "subscribed recovery=" + (recovery != null));
        if (!current.getAsBoolean() || !send.test(room.sync())) { disconnected(false); return; }
        Room start = room;
        main.postDelayed(() -> {
            if (room == start && start.ready == null) disconnected(false);
        }, 10000);
    }

    @Override public boolean available(boolean video) {
        return controller != null && room != null && room.ready != null && room.current.getAsBoolean()
                && recovery == null && (active == null || active.call.terminal()) && retired.size() < 1024
                && (!video || context.getPackageManager().hasSystemFeature("android.hardware.camera.any"));
    }

    private CameraVideoCapturer camera() {
        var cameras = new Camera2Enumerator(context);
        for (boolean front : new boolean[]{true,false}) {
            for (String name : cameras.getDeviceNames()) {
                if (cameras.isFrontFacing(name) != front) continue;
                var camera = cameras.createCapturer(name, null);
                if (camera != null) return camera;
            }
        }
        throw new IllegalStateException("No camera");
    }

    private final class Active {
        final Room binding;
        final CallAdmission scope;
        final CandidateCalls codec;
        final RealtimeCalling wire;
        final DirectCall call;
        boolean waitingHistory;
        boolean awaitingInviteHistory;
        long noticeExpiry = Long.MAX_VALUE;
        okhttp3.Call timeCheck;
        LongSupplier freshTime;

        // Recheck once only when authenticated HISTORY starts after our subscription time bound.
        void checkTime() {
            var url = binding.origin.newBuilder().encodedPath("/api/v1/capabilities").build();
            var request = new okhttp3.Request.Builder().url(url).header("Cache-Control","no-store").build();
            long sent = SystemClock.elapsedRealtime();
            timeCheck = binding.http.newCall(request);
            timeCheck.timeout().timeout(5,java.util.concurrent.TimeUnit.SECONDS);
            timeCheck.enqueue(new okhttp3.Callback() {
                public void onFailure(okhttp3.Call ignored,java.io.IOException error) { complete(null); }
                public void onResponse(okhttp3.Call ignored,okhttp3.Response response) {
                    try (response) {
                        complete(response.code()==200 && response.request().url().equals(url)
                                && response.cacheResponse()==null && response.headers("Date").size()==1
                                ? response.headers().getDate("Date") : null);
                    }
                }
                private void complete(Date date) {
                    main.post(() -> {
                        if (active!=Active.this || !live || room!=binding) return;
                        if (date==null || !binding.current.getAsBoolean() || call.terminal()
                                || !controller.foreground()) { discard(); return; }
                        freshTime=()->date.getTime()+1000+(SystemClock.elapsedRealtime()-sent);
                        awaitingInviteHistory=true;
                        if (!binding.send.test(codec.history())) discard();
                    });
                }
            });
        }
        volatile boolean live = true;

        Active(UUID id, UUID caller, boolean video, long deadline) {
            binding = room;
            scope = new CallAdmission(binding.chat, () -> live && binding.live ? binding.chat : null,
                    id, caller, new HashSet<>(Arrays.asList(peer, binding.chat.session.account())), video, true);
            codec = new CandidateCalls(scope, binding.generation, binding.subscription);
            codec.inheritDeadline(deadline);
            codec.freshSync(); // reuse the room's one validated registration, never send a second sync
            wire = new RealtimeCalling(scope, binding.generation, "nexa.premium.v1", codec,
                    () -> live && binding.live && binding.current.getAsBoolean(), binding.send);
            if (!wire.route(binding.ready)) throw new IllegalStateException();
            var engine = new RtcEngine(context);
            try {
                call = engine.createCall(scope, wire.dispatcher(), null, false, video ? camera() : null);
                call.onTerminal(() -> main.postDelayed(() -> {
                    if (active != this || !live || room != binding || !binding.live || !scope.valid()
                            || !binding.current.getAsBoolean() || recovery != null) return;
                    try { waitingHistory = binding.send.test(codec.history()); }
                    catch (RuntimeException retired) { waitingHistory = false; }
                }, call.endReason() == DirectCall.EndReason.TIMEOUT ? 1200 : 100));
                engine.ownedPeer().requireRelay(this::lease, BuildConfig.DEBUG && ("10.0.2.2".equals(binding.origin.host())
                        || ("127.0.0.1".equals(binding.origin.host()) && binding.origin.port() == 36444)));
                if (recovery != null && scope.outgoing()) engine.ownedPeer().awaitFreshAnswer();
            } catch (RuntimeException | LinkageError failure) {
                engine.close();
                wire.close();
                throw failure;
            }
        }

        void lease(Consumer<TurnLease> complete) {
            long wait = Math.max(0, codec.nextLeaseAt() - SystemClock.elapsedRealtime());
            main.postDelayed(() -> {
                if (!live || active != this || !binding.current.getAsBoolean() || call.terminal()) return;
                binding.http.dispatcher().executorService().execute(() -> {
                    TurnLease result;
                    try {
                        result = codec.lease(binding.http, binding.origin, () -> live && binding.live);
                    } catch (java.io.IOException | RuntimeException denied) {
                        result = null; // a concealed denial must not initiate another request
                    }
                    TurnLease value = result;
                    main.post(() -> {
                        if (live && active == this && binding.current.getAsBoolean() && !call.terminal())
                            complete.accept(value);
                    });
                });
            }, wait);
        }

        void close() {
            live = false;
            if (timeCheck!=null) timeCheck.cancel();
            codec.retire();
            wire.close();
        }
    }

    private void discard() {
        Active old = active;
        active = null;
        if (old != null) {
            retired.add(old.scope.id);
            old.close();
        }
    }

    @Override public DirectCall outgoing(boolean video) {
        if (!available(video)) return null;
        discard();
        try {
            active = new Active(UUID.randomUUID(), room.chat.session.account(), video, 0);
            active.call.captureOnConnect();
            return active.call;
        } catch (RuntimeException | LinkageError unavailable) {
            discard();
            return null;
        }
    }

    @Override public void frame(String raw) {
        if (room == null || !room.current.getAsBoolean()) return;
        try {
            var event = JsonParser.parseString(raw).getAsJsonObject();
            if (!room.generation.toString().equals(event.get("connectionGeneration").getAsString())) return;
            String type = event.get("type").getAsString();
            if (BuildConfig.DEBUG && "call.signal".equals(type)) android.util.Log.i("V4Calls", "signal received");
            if ("call.ready".equals(type)) {
                if (room.ready != null || event.size() != 3
                        || !room.subscription.toString().equals(event.get("subscriptionId").getAsString())) return;
                room.ready = raw;
                if (BuildConfig.DEBUG) android.util.Log.i("V4Calls", "registered");
                if (recovery != null) {
                    if (!recovery.matches(room)) { cancelRecovery(); return; }
                    active = new Active(recovery.call, recovery.caller, recovery.video, recovery.deadline);
                    if (!room.send.test(active.codec.history())) cancelRecovery();
                }
                if (controller != null) controller.availabilityChanged();
                return;
            }
            if (room.ready == null) return;
            if ("call.history".equals(type)) {
                if (active != null && active.awaitingInviteHistory) {
                    active.awaitingInviteHistory = false;
                    if (active.call.terminal() || !active.wire.route(raw) || !controller.foreground()) {
                        discard();
                        return;
                    }
                    if (BuildConfig.DEBUG) android.util.Log.i("V4Calls", "history validated");
                    long now = room.serverTime.getAsLong();
                    if (active.timeCheck==null && active.codec.needsFreshTime(now)) {
                        if (BuildConfig.DEBUG) android.util.Log.i("V4Calls","refreshing subscription time bound");
                        active.checkTime();
                        return;
                    }
                    if (active.freshTime!=null) now=Math.max(now,active.freshTime.getAsLong());
                    long until = SystemClock.elapsedRealtime() + Math.min(active.codec.remainingRingMillis(now),
                            Math.max(0L,active.noticeExpiry-now));
                    if (BuildConfig.DEBUG) android.util.Log.i("V4Calls", "ring remaining " + (until - SystemClock.elapsedRealtime()));
                    room.incoming.foreground(true);
                    if (!active.call.confirmIncoming(() -> until - SystemClock.elapsedRealtime(), CallLifecycleCoordinator::timeout)
                            || room.incoming.invite(room.generation, active.call) != IncomingCallHost.Result.RINGING)
                        discard();
                    return;
                }
                if (active == null) return;
                if (recovery == null) {
                    if (!active.waitingHistory || active.binding != room || !active.call.terminal()) return;
                    active.waitingHistory = false;
                    if (active.wire.route(raw)) active.call.reconcile(active.codec.terminalHistory());
                    return;
                }
                if (BuildConfig.DEBUG) android.util.Log.i("V4Calls", "history received");
                if (!recovery.matches(room) || !active.wire.route(raw) || !active.codec.reconciledHistory()
                        || !active.codec.beginReconciled(active.call) || !controller.resume(active.call)) {
                    cancelRecovery();
                    return;
                }
                recovery = null;
                controller.recovering(null);
                return;
            }
            IncomingNotice notice = null;
            if ("call.incoming".equals(type)) {
                notice = new IncomingNotice(event);
                if (!notice.scoped(room.generation, peer, room.chat.conversation, room.chat.lineage)) return;
                if (notice.cancel && (active == null || !active.scope.id.equals(notice.call))) {
                    if (retired.size()<1024) retired.add(notice.call);
                    return;
                }
                if (!notice.cancel && notice.remaining(room.serverTime.getAsLong())==0) return;
            }
            UUID id = UUID.fromString(event.get("callId").getAsString());
            if (active != null && active.scope.id.equals(id)) {
                if (!active.call.terminal() && !active.wire.route(raw)) discard();
                return;
            }
            if ((notice == null && !"call.signal".equals(type)) || !"INVITE".equals(event.get("kind").getAsString())
                    || retired.contains(id) || !peer.toString().equals(event.get("sender").getAsString())
                    || (notice == null && !room.subscription.toString().equals(event.get("subscriptionId").getAsString()))
                    || !room.chat.conversation.toString().equals(event.get("conversationId").getAsString())
                    || !room.chat.lineage.toString().equals(event.get("authorityId").getAsString())) return;
            String mode = event.get("mode").getAsString();
            if (!mode.matches("VOICE|VIDEO") || !available(mode.equals("VIDEO")) || !controller.foreground()) return;
            discard();
            active = new Active(id, peer, mode.equals("VIDEO"), 0);
            if (notice != null) active.noticeExpiry = notice.expires;
            active.call.captureOnConnect();
            // A signal has no deadline. Recheck this call on the same authorized binding
            // before exposing it. CANCEL may already be queued ahead of the history response.
            if (BuildConfig.DEBUG) android.util.Log.i("V4Calls", "invite scoped");
            active.awaitingInviteHistory = true;
            if (!active.wire.route(raw) || !room.send.test(active.codec.history())) discard();
        } catch (RuntimeException | LinkageError invalid) {
            disconnected(false);
        }
    }

    private void cancelRecovery() {
        if (recovery == null) return;
        recovery = null;
        discard();
        controller.recovering(null);
    }

    @Override public void disconnected(boolean recoverable) {
        if (recoverable && recovery == null && active != null
                && (active.call.state() == CallStateMachine.State.CONNECTED
                || active.call.state() == CallStateMachine.State.RECONNECTING)) {
            if (BuildConfig.DEBUG) android.util.Log.i("V4Calls", "retiring disconnected peer");
            Recovery pending = new Recovery(active);
            recovery = pending;
            controller.recovering(this::cancelRecovery);
            main.postDelayed(() -> { if (recovery == pending) cancelRecovery(); }, CallChannel.REPLAY_MS);
        } else if (!recoverable) cancelRecovery();
        if (room != null) {
            room.live = false;
            room.incoming.close();
        }
        room = null;
        discard();
        if (controller != null) controller.availabilityChanged();
    }
}
