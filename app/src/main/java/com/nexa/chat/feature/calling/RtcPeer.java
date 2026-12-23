package com.nexa.chat.feature.calling;

import android.Manifest;
import android.view.View;
import com.nexa.chat.R;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.*;
import java.util.*;
import java.util.function.Consumer;
import org.webrtc.*;
import org.webrtc.PeerConnection.*;

/** Factory, EGL context and ICE policy are provided by the authorized owner. */
public final class RtcPeer implements PeerConnectionOwner, AudioDeviceController, CameraController, CallVideoOutput, PeerConnection.Observer {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final RtcAudioRoute route;
    private VideoBinding surfaces;
    private boolean mirror = true;
    private final PeerConnectionFactory factory;
    private final RTCConfiguration config;
    private final CameraVideoCapturer capture;
    private final EglBase.Context egl;
    private PeerConnection pc;
    private Listener listener;
    private CallAdmission admission;
    private AudioSource audioSource;
    private AudioTrack audio;
    private VideoSource videoSource;
    private VideoTrack video;
    private SurfaceTextureHelper texture;
    private boolean capturing, closed;
    private Consumer<String> gathering;
    private Runnable releaseOwner=()->{};
    private CallAdmission expected;
    private TurnLease lease;
    void bindOwner(CallAdmission owner,TurnLease lease,Runnable release) {
        expected=owner; this.lease=lease; releaseOwner=release;
    }
    private SSLCertificateVerifier turnTrust;
    private Consumer<Consumer<TurnLease>> beforeOffer;

    static boolean physicalUsb() {
        return com.nexa.chat.BuildConfig.DEBUG && com.nexa.chat.BuildConfig.STAGE_CALLING
                && "com.nexa.chat.physical2585".equals(com.nexa.chat.BuildConfig.APPLICATION_ID)
                && "https://127.0.0.1:36444".equals(com.nexa.chat.BuildConfig.AUTH_BASE_URL);
    }
    private static String relayHost() { return physicalUsb() ? "127.0.0.1" : "10.0.2.2"; }

    void requireRelay(Consumer<Consumer<TurnLease>> acquire, boolean emulatorRelay) {
        if (emulatorRelay) {
            if (!com.nexa.chat.BuildConfig.DEBUG) throw new IllegalStateException();
            try {
                var factory = javax.net.ssl.TrustManagerFactory.getInstance(
                        javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
                factory.init((java.security.KeyStore)null);
                verifyEmulatorCertificate((javax.net.ssl.X509TrustManager)factory.getTrustManagers()[0], true);
            } catch (java.security.GeneralSecurityException error) {
                throw new IllegalStateException(error);
            }
        }
        if (pc != null || closed) throw new IllegalStateException();
        config.iceTransportsType = IceTransportsType.RELAY;
        beforeOffer = acquire;
    }

    // Caller waits for ACCEPT. Callee waits for the authenticated OFFER so ACCEPT has committed.
    private boolean deferSdp(Runnable resume) {
        var acquire = beforeOffer;
        if (acquire == null) return false;
        beforeOffer = null;
        acquire.accept(fresh -> post(() -> {
            if (fresh == null) { listener.failed(); return; }
            fresh.requireCurrent(admission, SystemClock.elapsedRealtime());
            if (turnTrust != null && !("turns:"+relayHost()+":5349").equals(fresh.turns))
                throw new IllegalArgumentException("Unexpected emulator relay");
            String uri = fresh.turns.contains("?") ? fresh.turns : fresh.turns + "?transport=tcp";
            config.iceServers = Collections.singletonList(IceServer.builder(uri)
                    .setUsername(fresh.username).setPassword(fresh.password).createIceServer());
            config.iceTransportsType = IceTransportsType.RELAY;
            if (!pc.setConfiguration(config)) { listener.failed(); return; }
            lease = fresh;
            resume.run();
        }));
        return true;
    }
    void relayForTest(TurnLease fresh,javax.net.ssl.X509TrustManager trust){
        if(!com.nexa.chat.BuildConfig.DEBUG||pc!=null||closed||trust==null||!"turns:10.0.2.2:5349".equals(fresh.turns)
                ||!"stun:10.0.2.2:3478".equals(fresh.stun))throw new IllegalStateException();
        fresh.requireCurrent(expected,SystemClock.elapsedRealtime());
        config.iceServers=Collections.singletonList(IceServer.builder(fresh.turns+"?transport=tcp")
                .setUsername(fresh.username).setPassword(fresh.password).createIceServer());
        config.iceTransportsType=IceTransportsType.RELAY;
        lease=fresh;
        verifyEmulatorCertificate(trust, false);
    }

    private void verifyEmulatorCertificate(javax.net.ssl.X509TrustManager trust, boolean domainScoped) {
        turnTrust=der->{
            android.util.Log.i("P2Relay","checking issued certificate");
            try{
                var leaf=(java.security.cert.X509Certificate)java.security.cert.CertificateFactory.getInstance("X.509")
                    .generateCertificate(new java.io.ByteArrayInputStream(der));
                leaf.checkValidity();
                var chain = new java.security.cert.X509Certificate[]{leaf};
                var algorithm = leaf.getPublicKey().getAlgorithm();
                // Android selects the approved debug CA by host. Never fall back to an unscoped
                // trust manager when domain validation fails. The IP SAN is mandatory below.
                if (domainScoped) new android.net.http.X509TrustManagerExtensions(trust)
                        .checkServerTrusted(chain, algorithm, relayHost());
                else trust.checkServerTrusted(chain, algorithm);
                for(var san:leaf.getSubjectAlternativeNames())
                    if(Integer.valueOf(7).equals(san.get(0))&&relayHost().equals(san.get(1))){
                        android.util.Log.i("P2Relay","CA and IP SAN verified");return true;
                    }
            }catch(Exception denied){android.util.Log.i("P2Relay","denied "+denied.getClass().getSimpleName());return false;}
            return false;
        };
    }
    boolean released() { return closed; }
    PeerConnection connectionForTest() { return pc; }
    void injectForTest(VideoFrame frame) {
        if(closed || !admission.valid() || capture!=null) throw new IllegalStateException();
        video.setEnabled(true);
        videoSource.getCapturerObserver().onFrameCaptured(frame);
    }

    public RtcPeer(Context context, PeerConnectionFactory factory, RTCConfiguration config,
                   CameraVideoCapturer capture, EglBase.Context egl) {
        this.context = context.getApplicationContext();
        route = new RtcAudioRoute(this.context);
        this.factory = factory;
        this.config = config;
        this.capture = capture;
        this.egl = egl;
    }

    @Override public void start(CallAdmission scope, Listener listener) {
        if (closed || pc != null || expected!=null && expected!=scope || !scope.valid() || !scope.direct()) throw new IllegalStateException();
        if(lease!=null) lease.requireCurrent(scope,SystemClock.elapsedRealtime());
        this.listener = listener;
        admission = scope;
        pc = Objects.requireNonNull(turnTrust==null?factory.createPeerConnection(config, this):
                factory.createPeerConnection(config,PeerConnectionDependencies.builder(this)
                    .setSSLCertificateVerifier(turnTrust).createPeerConnectionDependencies()));
        pc.setAudioRecording(false);
        audioSource = factory.createAudioSource(new MediaConstraints());
        audio = factory.createAudioTrack("audio", audioSource);
        audio.setEnabled(false);
        pc.addTrack(audio);
        if (scope.video) {
            videoSource = factory.createVideoSource(false);
            video = factory.createVideoTrack("video", videoSource);
            video.setEnabled(false);
            pc.addTrack(video);
        }
    }

    private void post(Runnable action) {
        main.post(() -> {
            if (closed || pc == null) return;
            if (!admission.valid()) { listener.failed(); return; }
            try { action.run(); }
            catch (RuntimeException failure) { listener.failed(); }
        });
    }

    private class Sdp implements SdpObserver {
        @Override public void onCreateSuccess(SessionDescription description) {}
        @Override public void onSetSuccess() {}
        @Override public void onCreateFailure(String reason) { post(() -> listener.failed()); }
        @Override public void onSetFailure(String reason) { post(() -> listener.failed()); }
    }

    private boolean recoveringCaller;
    private SessionDescription pendingOffer;

    void awaitFreshAnswer() {
        if (pc != null || beforeOffer == null) throw new IllegalStateException();
        recoveringCaller = true;
    }

    @Override public void local(boolean offer, Consumer<String> committed) {
        if (offer && recoveringCaller) {
            // History alone cannot prove that both channels rejoined. Send only a fresh,
            // candidate-free offer. Do not setLocalDescription (which starts ICE) yet.
            pc.createOffer(new Sdp() {
                @Override public void onCreateSuccess(SessionDescription description) {
                    post(() -> {
                        if (!admission.trickle || description.description.contains("a=candidate:")) {
                            listener.failed();
                            return;
                        }
                        pendingOffer = description;
                        // Pace the first signal across the bounded OPEN backoff window.
                        // Only a validated ANSWER permits lease acquisition, never the timer.
                        main.postDelayed(() -> post(() -> committed.accept(description.description)), 4000);
                    });
                }
            }, new MediaConstraints());
            return;
        }
        if (offer && deferSdp(() -> local(true, committed))) return;
        var callback = new Sdp() {
            @Override public void onCreateSuccess(SessionDescription description) {
                post(() -> pc.setLocalDescription(new Sdp() {
                    @Override public void onSetSuccess() {
                        post(() -> {
                            gathering = committed;
                            if (admission.trickle || pc.iceGatheringState() == IceGatheringState.COMPLETE)
                                publish();
                        });
                    }
                }, description));
            }
        };
        if (offer) pc.createOffer(callback, new MediaConstraints());
        else pc.createAnswer(callback, new MediaConstraints());
    }

    private void publish() {
        Consumer<String> ready = gathering;
        gathering = null;
        if (ready != null) ready.accept(pc.getLocalDescription().description);
    }

    @Override public void remote(boolean offer, String sdp, Runnable committed) {
        if (!offer && recoveringCaller) {
            SessionDescription description = Objects.requireNonNull(pendingOffer);
            pendingOffer = null;
            recoveringCaller = false;
            if (!deferSdp(() -> pc.setLocalDescription(new Sdp() {
                @Override public void onSetSuccess() {
                    post(() -> remote(false, sdp, committed));
                }
            }, description))) listener.failed();
            return;
        }
        if (offer && deferSdp(() -> remote(true, sdp, committed))) return;
        pc.setRemoteDescription(new Sdp() {
            @Override public void onSetSuccess() { post(committed); }
        }, new SessionDescription(offer ? SessionDescription.Type.OFFER : SessionDescription.Type.ANSWER, sdp));
    }

    @Override public void add(IceCandidateQueue.Candidate c) {
        if (!pc.addIceCandidate(new IceCandidate(c.mid, c.index, c.sdp))) throw new IllegalStateException();
    }

    @Override public void onIceCandidate(IceCandidate c) {
        post(() -> listener.candidate(new IceCandidateQueue.Candidate(c.sdpMid, c.sdpMLineIndex, c.sdp)));
    }
    @Override public void onIceCandidateError(IceCandidateErrorEvent error){
        if(turnTrust!=null){
            String category="other";
            for(String key:new String[]{"TLS","certificate","authentication","timed out","unreachable","socket","allocate","connection"})
                if(error.errorText!=null&&error.errorText.toLowerCase(java.util.Locale.ROOT).contains(key.toLowerCase(java.util.Locale.ROOT)))category=key;
            android.util.Log.i("P2Relay","candidate error "+error.errorCode+" category="+category);
        }
    }
    @Override public void onIceGatheringChange(IceGatheringState state) {
        if (turnTrust != null && com.nexa.chat.BuildConfig.DEBUG)
            android.util.Log.i("P2Relay", "ICE gathering " + state);
        if (state == IceGatheringState.COMPLETE) post(this::publish);
    }
    /** Signaling resubscription alone cannot imply ICE recovery. Check the live native peer. */
    public boolean reconcileConnected() {
        if(closed || pc==null || !admission.valid() || pc.connectionState()!=PeerConnectionState.CONNECTED)
            return false;
        listener.connected();
        return true;
    }
    @Override public void onConnectionChange(PeerConnectionState state) {
        post(() -> {
            if (physicalUsb()) android.util.Log.i("PhysicalRtc","peer "+state);
            switch (state) {
                case CONNECTED: listener.connected(); break;
                case DISCONNECTED: listener.disconnected(); break;
                case FAILED: listener.transportFailed(); break;
                case CLOSED: listener.failed(); break;
                default: break;
            }
        });
    }

    @Override public boolean microphone(boolean enabled) {
        if (closed || audio == null || enabled && (!admission.valid()
                || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED))
            return false;
        pc.setAudioRecording(false);
        if (!audio.setEnabled(enabled)) return false;
        if (enabled) pc.setAudioRecording(true);
        return true;
    }

    @Override public boolean canRoute() {
        return !closed && pc != null && admission.valid() && route.supported();
    }

    @Override public boolean speakerOn() { return canRoute() && route.isSpeaker(); }

    @Override public boolean routeSpeaker(boolean enabled) {
        return canRoute() && route.select(enabled, () -> post(listener::mediaChanged));
    }

    @Override public void releaseRoute() { route.release(); }

    private boolean cameraAllowed() {
        return admission.valid() && context.checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override public boolean camera(boolean enabled) {
        if (closed || video == null || capture == null || enabled && !cameraAllowed()) return false;
        if (enabled == capturing) return true;
        if (!enabled) {
            video.setEnabled(false);
            try { capture.stopCapture(); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
            capturing = false;
            return true;
        }
        try {
            if (texture == null) {
                texture = SurfaceTextureHelper.create("CallCamera", egl);
                capture.initialize(texture, context, videoSource.getCapturerObserver());
            }
            capture.startCapture(640, 480, 30);
            capturing = true;
            if (video.setEnabled(true)) return true;
            camera(false);
        } catch (RuntimeException unavailable) { post(() -> listener.failed()); }
        return false;
    }

    @Override public boolean switchCamera() {
        if (closed || !capturing || !cameraAllowed()) return false;
        // WebRTC reports a missing second camera via the fatal switch callback.
        // Keep the active capture and audio session intact on single-camera devices.
        if (new Camera2Enumerator(context).getDeviceNames().length < 2) return false;
        capture.switchCamera(new CameraVideoCapturer.CameraSwitchHandler() {
            @Override public void onCameraSwitchDone(boolean front) {
                post(() -> {
                    mirror = front;
                    if (surfaces != null && surfaces.preview != null) surfaces.preview.setMirror(front);
                });
            }
            @Override public void onCameraSwitchError(String error) { post(() -> listener.failed()); }
        });
        return true;
    }

    @Override public CallVideoOutput.Binding attachVideo(Context themedContext) {
        if (closed || pc == null || !admission.video || !admission.valid() || egl == null) return null;
        if (surfaces != null) surfaces.close();
        VideoBinding next = new VideoBinding();
        try {
            // getReceivers replaces native wrappers. Detach the prior sinks before reading it.
            for (RtpReceiver receiver : pc.getReceivers()) {
                if (receiver.track() instanceof VideoTrack) {
                    next.attach(themedContext, (VideoTrack)receiver.track(), false);
                    break;
                }
            }
            if (capturing && video != null && cameraAllowed()) next.attach(themedContext, video, true);
            return surfaces = next;
        } catch (RuntimeException unavailable) {
            next.close();
            post(() -> listener.failed());
            return null;
        }
    }

    private final class VideoBinding implements CallVideoOutput.Binding {
        private final Map<SurfaceViewRenderer, VideoTrack> tracks = new LinkedHashMap<>();
        private SurfaceViewRenderer preview;

        void attach(Context themedContext, VideoTrack track, boolean local) {
            var sink = new SurfaceViewRenderer(themedContext);
            sink.setSecure(true);
            sink.setContentDescription(themedContext.getText(local ? R.string.call_local_video : R.string.call_remote_video));
            tracks.put(sink, track);
            sink.init(egl, null);
            sink.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
            sink.setMirror(local && mirror);
            if (local) preview = sink;
            track.addSink(sink);
        }

        public List<View> views() { return new ArrayList<>(tracks.keySet()); }

        public void close() {
            if (surfaces == this) surfaces = null;
            preview = null;
            for (var entry : tracks.entrySet()) {
                cleanup(() -> entry.getValue().removeSink(entry.getKey()));
                cleanup(entry.getKey()::release);
            }
            tracks.clear();
        }
    }

    @Override public void onTrack(RtpTransceiver track) { post(() -> listener.mediaChanged()); }
    @Override public void onRemoveTrack(RtpReceiver receiver) { post(() -> listener.mediaChanged()); }

    // A failed native device must not prevent release of the other tracks and renderers.
    private static void cleanup(Runnable release) {
        try { release.run(); }
        catch (RuntimeException retired) { /* never log native media or peer details */ }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        gathering = null;
        beforeOffer = null;
        if (pc != null) cleanup(() -> pc.setAudioRecording(false));
        if (audio != null) cleanup(() -> audio.setEnabled(false));
        if (video != null) cleanup(() -> video.setEnabled(false));
        if (capturing) {
            capturing = false;
            cleanup(() -> {
                try { capture.stopCapture(); }
                catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            });
        }
        releaseRoute();
        if (surfaces != null) surfaces.close();
        if (pc != null) cleanup(pc::dispose);
        if (capture != null) cleanup(capture::dispose);
        if (texture != null) cleanup(texture::dispose);
        if (video != null) cleanup(video::dispose);
        if (audio != null) cleanup(audio::dispose);
        if (videoSource != null) cleanup(videoSource::dispose);
        if (audioSource != null) cleanup(audioSource::dispose);
        lease=null;
        releaseOwner.run();
    }

    @Override public void onSignalingChange(SignalingState state) {}
    @Override public void onIceConnectionChange(IceConnectionState state) {}
    @Override public void onIceConnectionReceivingChange(boolean receiving) {}
    @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
    @Override public void onAddStream(MediaStream stream) {}
    @Override public void onRemoveStream(MediaStream stream) {}
    @Override public void onDataChannel(DataChannel channel) {}
    @Override public void onRenegotiationNeeded() {}
}
