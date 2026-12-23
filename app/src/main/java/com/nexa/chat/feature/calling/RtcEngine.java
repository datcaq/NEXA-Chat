package com.nexa.chat.feature.calling;

import android.content.Context;
import android.os.SystemClock;
import java.util.*;
import org.webrtc.*;
import org.webrtc.audio.JavaAudioDeviceModule;

/** Main-owner lifetime. Callers supply fresh leases and create capture only after an explicit action. */
public final class RtcEngine implements AutoCloseable {
    private static boolean initialized;
    private static synchronized void initialize(Context context) {
        if (initialized) return;
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false).createInitializationOptions());
        initialized=true;
    }

    private final Context context;
    private final EglBase egl;
    private final PeerConnectionFactory factory;
    private RtcPeer peer;
    private boolean closed;

    public RtcEngine(Context context) { this(context,null); }

    RtcEngine(Context context, JavaAudioDeviceModule.AudioBufferCallback synthetic) {
        this.context=context.getApplicationContext();
        initialize(this.context);
        egl=EglBase.create();
        try {
            var builder=JavaAudioDeviceModule.builder(this.context);
            if(synthetic!=null) builder.setAudioBufferCallback(synthetic)
                    .setUseHardwareAcousticEchoCanceler(false).setUseHardwareNoiseSuppressor(false);
            var device=builder.createAudioDeviceModule();
            try {
                if(synthetic!=null) {
                    device.setMicrophoneMute(true);
                    device.setSpeakerMute(true);
                }
                // API 37 Goldfish repeatedly resets the VP8 decoder before its first output.
                // Restrict the software codec path to the emulator acceptance build.
                boolean emulator = com.nexa.chat.BuildConfig.DEBUG && com.nexa.chat.BuildConfig.STAGE_CALLING
                        && android.os.Build.VERSION.SDK_INT == 37 && android.os.Build.PRODUCT.startsWith("sdk_gphone");
                var physicalOptions = new PeerConnectionFactory.Options();
                physicalOptions.disableNetworkMonitor = RtcPeer.physicalUsb();
                factory=PeerConnectionFactory.builder().setOptions(physicalOptions).setAudioDeviceModule(device)
                        .setVideoEncoderFactory(emulator ? new SoftwareVideoEncoderFactory()
                                : new DefaultVideoEncoderFactory(egl.getEglBaseContext(),false,false))
                        .setVideoDecoderFactory(emulator ? new SoftwareVideoDecoderFactory()
                                : new DefaultVideoDecoderFactory(egl.getEglBaseContext()))
                        .createPeerConnectionFactory();
            } finally { device.release(); }
        } catch(RuntimeException | Error failure) {
            egl.release();
            throw failure;
        }
    }

    public DirectCall createCall(CallAdmission admission, CallSignalingDispatcher signaling,
                                 TurnLease lease, boolean relayOnly, CameraVideoCapturer capture) {
        var device=open(admission,lease,relayOnly,capture);
        try {
            return new DirectCall(admission,signaling,device,device,device,
                    ()->permitted(android.Manifest.permission.RECORD_AUDIO),
                    ()->permitted(android.Manifest.permission.CAMERA),CallLifecycleCoordinator.policyTimer());
        } catch(RuntimeException failure) { close(); throw failure; }
    }

    private boolean permitted(String permission) {
        return context.checkSelfPermission(permission)==android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    RtcPeer ownedPeer(){return peer;}

    RtcPeer open(CallAdmission owner, TurnLease lease, boolean relayOnly, CameraVideoCapturer capture) {
        if(closed || peer!=null || !owner.valid() || !owner.direct() || relayOnly && lease==null)
            throw new IllegalStateException();
        List<PeerConnection.IceServer> servers=new ArrayList<>();
        if(lease!=null) {
            lease.requireCurrent(owner,SystemClock.elapsedRealtime());
            if(!relayOnly) servers.add(PeerConnection.IceServer.builder(lease.stun).createIceServer());
            servers.add(PeerConnection.IceServer.builder(lease.turns).setUsername(lease.username)
                    .setPassword(lease.password).createIceServer());
        }
        var config=new PeerConnection.RTCConfiguration(servers);
        config.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN;
        if(relayOnly) config.iceTransportsType=PeerConnection.IceTransportsType.RELAY;
        peer=new RtcPeer(context,factory,config,capture,egl.getEglBaseContext());
        peer.bindOwner(owner,lease,this::close);
        return peer;
    }

    @Override public void close() {
        if(closed) return;
        closed=true;
        try { if(peer!=null) peer.close(); }
        finally { try { factory.dispose(); } finally { egl.release(); } }
    }
}
