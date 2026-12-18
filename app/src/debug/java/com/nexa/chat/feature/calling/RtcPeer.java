package com.nexa.chat.feature.calling;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.*;
import java.util.*;
import java.util.function.Consumer;
import org.webrtc.*;
import org.webrtc.PeerConnection.*;

/** Debug peer only. Factory, EGL context and ICE policy are provided by the authorized owner. */
public final class RtcPeer implements PeerConnectionOwner, AudioDeviceController, CameraController, PeerConnection.Observer {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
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

    public RtcPeer(Context context, PeerConnectionFactory factory, RTCConfiguration config,
                   CameraVideoCapturer capture, EglBase.Context egl) {
        this.context = context.getApplicationContext();
        this.factory = factory;
        this.config = config;
        this.capture = capture;
        this.egl = egl;
    }

    @Override public void start(CallAdmission scope, Listener listener) {
        if (closed || pc != null || !scope.valid() || !scope.direct()) throw new IllegalStateException();
        this.listener = listener;
        admission = scope;
        pc = Objects.requireNonNull(factory.createPeerConnection(config, this));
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

    @Override public void local(boolean offer, Consumer<String> committed) {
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
    @Override public void onIceGatheringChange(IceGatheringState state) {
        if (state == IceGatheringState.COMPLETE) post(this::publish);
    }
    @Override public void onConnectionChange(PeerConnectionState state) {
        post(() -> {
            switch (state) {
                case CONNECTED: listener.connected(); break;
                case DISCONNECTED: listener.disconnected(); break;
                case FAILED:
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
        capture.switchCamera(new CameraVideoCapturer.CameraSwitchHandler() {
            @Override public void onCameraSwitchDone(boolean front) {}
            @Override public void onCameraSwitchError(String error) { post(() -> camera(false)); }
        });
        return true;
    }

    @Override public void close() {
        if (closed) return;
        if (capturing) camera(false);
        closed = true;
        gathering = null;
        if (pc != null) pc.dispose();
        if (capture != null) capture.dispose();
        if (texture != null) texture.dispose();
        if (video != null) video.dispose();
        if (audio != null) audio.dispose();
        if (videoSource != null) videoSource.dispose();
        if (audioSource != null) audioSource.dispose();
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
