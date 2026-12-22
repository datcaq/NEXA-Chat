package com.nexa.chat.feature.calling;

import java.util.*;
import java.util.function.BooleanSupplier;
import static com.nexa.chat.feature.calling.CallStateMachine.State.*;
import static com.nexa.chat.feature.calling.CallSignalingPort.Kind.*;
import com.nexa.chat.feature.calling.CallSignalingPort.Kind;
import com.nexa.chat.feature.calling.CallStateMachine.State;
import com.nexa.chat.feature.calling.IceCandidateQueue.Candidate;

/** Serialized on the host thread. Reconnect is ICE recovery on the same authorized peer only. */
public final class DirectCall implements CallSession, PeerConnectionOwner.Listener {
    public interface Timer {
        Runnable schedule(Runnable timeout);
        default Runnable schedule(State phase,Runnable task){return schedule(task);}
    }

    final CallAdmission scope;
    private final CallStateMachine machine = new CallStateMachine();
    private final CallSignalingDispatcher dispatcher;
    private final PeerConnectionOwner peer;
    private final AudioDeviceController audio;
    private final CameraController camera;
    private final BooleanSupplier micGranted, cameraGranted;
    private final Timer timer;
    private final IceCandidateQueue local = new IceCandidateQueue(), remote = new IceCandidateQueue();
    private final Set<UUID> events = new HashSet<>();
    private Runnable changed = () -> {};
    enum EndReason { NORMAL, TIMEOUT, DECLINED, CANCELLED, BUSY }
    private boolean missed;
    private Runnable requestHistory;
    private CallHistory.Outcome confirmed;
    void onTerminal(Runnable request) { requestHistory = request; }
    void reconcile(CallHistory.Outcome value) {
        if (value == null || !terminal() || !scope.valid() || reason == EndReason.BUSY) return;
        confirmed = value;
        switch (value) {
            case CANCELLED: reason = EndReason.CANCELLED; break;
            case REJECTED: reason = EndReason.DECLINED; break;
            case ENDED: reason = EndReason.NORMAL; break;
            default: break;
        }
        changed.run();
    }
    public CallHistory.Outcome outcome(){
        if(!terminal()) throw new IllegalStateException();
        if(confirmed != null) return confirmed;
        if(missed) return CallHistory.Outcome.MISSED;
        switch(reason){
            case DECLINED: return CallHistory.Outcome.REJECTED;
            case CANCELLED: return CallHistory.Outcome.CANCELLED;
            case BUSY: return CallHistory.Outcome.BUSY;
            default: return machine.state()==FAILED ? CallHistory.Outcome.FAILED : CallHistory.Outcome.ENDED;
        }
    }
    private EndReason reason = EndReason.NORMAL;
    EndReason endReason() { return reason; }
    private boolean micOn;
    private boolean captureOnConnect;

    // Only the foreground factory opts in following an explicit start or accept.
    void captureOnConnect() { captureOnConnect = true; }
    private long connectedAt;
    void observe(Runnable listener) { changed = listener; }
    boolean muted() { return !micOn; }
    boolean videoEnabled() { return videoOn; }
    long connectedAt() { return connectedAt; }

    private long sequence = -1, deadline;
    private java.util.function.LongSupplier remainingRing;
    private Runnable cancel = () -> {};
    private boolean started, applying, remoteSet, localSet, connected, videoOn, foreground = true;

    public DirectCall(CallAdmission scope, CallSignalingDispatcher dispatcher, PeerConnectionOwner peer,
                      AudioDeviceController audio, CameraController camera, BooleanSupplier micGranted,
                      BooleanSupplier cameraGranted, Timer timer) {
        if (!scope.direct()) throw new IllegalArgumentException();
        this.scope = scope;
        this.dispatcher = dispatcher;
        this.peer = peer;
        this.audio = audio;
        this.camera = camera;
        this.micGranted = micGranted;
        this.cameraGranted = cameraGranted;
        this.timer = timer;
        if (!dispatcher.bind(this)) throw new IllegalStateException("Calling unavailable");
    }

    @Override public UUID id() { return scope.id; }
    @Override public Set<UUID> participants() { return scope.participants; }
    @Override public State state() { active(); return machine.state(); }
    boolean terminal() { return machine.terminal(); }

    boolean active() {
        if (!terminal() && !scope.valid()) close();
        if (machine.state() == INCOMING && remainingRing != null && remainingRing.getAsLong() <= 0)
            timeOut(INCOMING);
        return !terminal();
    }

    private void timeOut(State phase) {
        boolean ringing = phase == INCOMING || phase == OUTGOING;
        missed = requestHistory == null && ringing;
        reason = EndReason.TIMEOUT;
        // TV3 expires unanswered invitations. CANCEL and REJECT are explicit user actions.
        finish(FAILED, ringing ? null : exitKind());
    }

    // Guard actions even if a permission dialog or a paused main thread delays the timer.
    boolean confirmIncoming(java.util.function.LongSupplier remaining, java.util.function.LongFunction<Timer> timeout) {
        if (state() != INCOMING) return false;
        long left = remaining.getAsLong();
        if (left <= 0) return false;
        remainingRing = remaining;
        cancel.run();
        long token = ++deadline;
        cancel = timeout.apply(left).schedule(() -> {
            if (token == deadline && active()) timeOut(INCOMING);
        });
        return true;
    }

    private boolean move(State next) {
        if (!active() || !machine.move(next)) return false;
        if (next == CONNECTED && connectedAt == 0) connectedAt = System.nanoTime();
        long token = ++deadline;
        cancel.run();
        if (next != CONNECTED) cancel = timer.schedule(next,() -> {
            if (token == deadline && active()) timeOut(next);
        });
        changed.run();
        return true;
    }

    private boolean send(Kind kind, String sdp, Candidate candidate) {
        if (!active()) return false;
        try {
            if (dispatcher.send(scope, UUID.randomUUID(), kind, sdp, candidate)) return active();
        } catch (RuntimeException unavailable) { /* fail closed */ }
        failed();
        return false;
    }

    boolean serverBusy() {
        if (!scope.outgoing() || !scope.valid() || machine.state() != OUTGOING) return false;
        reason = EndReason.BUSY;
        close();
        return true;
    }

    @Override public boolean start() {
        return foreground && scope.outgoing() && move(OUTGOING) && send(INVITE, null, null);
    }

    @Override public boolean accept() {
        return foreground && !scope.outgoing() && state() == INCOMING && begin()
                && send(ACCEPT, null, null);
    }

    /** Package-private for a new peer after authenticated ACCEPTED reconciliation. */
    boolean beginReconciled(CallAdmission verified) {
        return verified==scope && foreground && scope.valid() && state()==IDLE
                && move(scope.outgoing()?OUTGOING:INCOMING) && begin();
    }

    private boolean begin() {
        if (!move(CONNECTING) || !active()) return false;
        started = true;
        try {
            peer.start(scope, this);
            if (scope.outgoing() && active()) describe(true);
        } catch (RuntimeException error) { failed(); }
        return active();
    }

    private void describe(boolean offer) {
        peer.local(offer, sdp -> {
            if (!active() || localSet) return;
            if (!validSdp(sdp)) { failed(); return; }
            localSet = true;
            if (!send(offer ? OFFER : ANSWER, sdp, null)) return;
            local.ready(c -> send(ICE, null, c));
            checkConnected();
        });
    }

    private static boolean validSdp(String sdp) {
        return sdp != null && !sdp.trim().isEmpty() && sdp.length() <= 262144;
    }

    boolean receive(UUID event, long seq, Kind kind, String sdp, Candidate ice) {
        if (!active() || seq <= sequence || events.contains(event)) return false;
        if ((kind == ICE) != (ice != null) || (kind == OFFER || kind == ANSWER) != (sdp != null))
            return false;
        State before = machine.state();
        if (events.size() >= 1024) { failed(); return false; }
        // Validate direction and phase before consuming the revision.
        switch (kind) {
            case JOIN: case LEAVE: return false;
            case BUSY: if(before!=OUTGOING) return false; break;
            case INVITE: if (scope.outgoing() || before != IDLE) return false; break;
            case ACCEPT:
            case REJECT: if (before != OUTGOING) return false; break;
            case CANCEL: if (scope.outgoing() || before != INCOMING && before != CONNECTING) return false; break;
            case HANGUP: if (before == IDLE) return false; break;
            case ICE: if (!scope.trickle || !started) return false; break;
            case OFFER:
            case ANSWER:
                if (before != CONNECTING || applying || remoteSet || !validSdp(sdp)
                        || (kind == ANSWER) != scope.outgoing() || kind == ANSWER && !localSet) return false;
                break;
        }
        sequence = seq;
        events.add(event);
        try {
            switch (kind) {
                case INVITE: return move(INCOMING);
                case ACCEPT: return begin();
                case ICE: remote.add(ice, peer::add); break;
                case OFFER:
                case ANSWER:
                    applying = true;
                    peer.remote(kind == OFFER, sdp, () -> {
                        if (!active() || !applying) return;
                        applying = false;
                        remoteSet = true;
                        try {
                            remote.ready(peer::add);
                            if (active() && kind == OFFER) describe(false);
                            checkConnected();
                        } catch (RuntimeException error) { failed(); }
                    });
                    break;
                case BUSY: return serverBusy();
                case REJECT: reason = EndReason.DECLINED; close(); break;
                case CANCEL: reason = EndReason.CANCELLED; close(); break;
                default: close();
            }
            return true;
        } catch (RuntimeException error) { failed(); return false; }
    }

    @Override public void candidate(Candidate ice) {
        if (active() && started && scope.trickle) {
            try { local.add(ice, c -> send(ICE, null, c)); }
            catch (RuntimeException error) { failed(); }
        }
    }

    private void checkConnected() {
        if (connected && remoteSet && localSet && move(CONNECTED) && captureOnConnect) {
            captureOnConnect = false;
            if (foreground && active()) {
                microphone(true);
                if (scope.video) camera(true);
            }
        }
    }
    @Override public void connected() { if (started && active()) { connected = true; checkConnected(); } }
    // Established ICE can fail before the authenticated socket reports the same outage.
    // Stop capture immediately and retain only eligibility for bounded signaling recovery.
    @Override public void transportFailed() {
        if (state() == CONNECTED) disconnected();
        else if (state() != RECONNECTING) failed();
    }

    @Override public void disconnected() {
        connected = false;
        if (state() == CONNECTED && move(RECONNECTING)) stopMedia();
    }

    public void permissionsChanged() {
        if(!started || !active()) return;
        if(micOn && !micGranted.getAsBoolean() || videoOn && !cameraGranted.getAsBoolean())
            stopMedia();
    }

    void foreground(boolean value) {
        foreground = value;
        if (!value) captureOnConnect = false;
        if (!value && started && active()) stopMedia();
    }

    private void stopMedia() {
        try {
            boolean muted = !micOn || microphone(false);
            boolean stopped = !videoOn || camera(false);
            if (!muted || !stopped) failed();
        } finally { audio.releaseRoute(); }
    }

    @Override public void mediaChanged() {
        if (started && active()) changed.run();
    }

    boolean canRoute() {
        return started && foreground && state() == CONNECTED && audio.canRoute();
    }

    boolean speakerOn() { return canRoute() && audio.speakerOn(); }

    boolean routeSpeaker(boolean enabled) {
        if (!canRoute() || !audio.routeSpeaker(enabled)) return false;
        mediaChanged();
        return true;
    }

    CallVideoOutput videoOutput() {
        return started && foreground && scope.video && state() == CONNECTED
                && peer instanceof CallVideoOutput ? (CallVideoOutput) peer : null;
    }

    private boolean canCapture() {
        return foreground && (state() == CONNECTED || state() == CONNECTING);
    }
    @Override public boolean microphone(boolean enabled) {
        if (!active() || !started || enabled && (!canCapture() || !micGranted.getAsBoolean())
                || !audio.microphone(enabled)) return false;
        micOn = enabled;
        changed.run();
        return true;
    }
    @Override public boolean camera(boolean enabled) {
        if (!active() || !started || !scope.video
                || enabled && (!canCapture() || !cameraGranted.getAsBoolean())) return false;
        if (!camera.camera(enabled)) return false;
        videoOn = enabled;
        changed.run();
        return true;
    }
    @Override public boolean switchCamera() {
        return active() && videoOn && canCapture() && cameraGranted.getAsBoolean() && camera.switchCamera();
    }

    private Kind exitKind() {
        switch (machine.state()) {
            case IDLE: return null;
            case OUTGOING: return CANCEL;
            case INCOMING: return REJECT;
            default: return HANGUP;
        }
    }

    @Override public void hangup() {
        if(terminal()) return;
        Kind kind=exitKind();
        if(kind==CANCEL) reason=EndReason.CANCELLED;
        if(kind==REJECT) reason=EndReason.DECLINED;
        finish(ENDED,kind);
    }
    @Override public void close() { finish(ENDED, null); }
    @Override public void failed() { finish(FAILED, null); }

    private void finish(State end, Kind signal) {
        if (!machine.move(end)) return;
        deadline++;
        cancel.run();
        local.clear();
        remote.clear();
        events.clear();
        try {
            if (signal != null && scope.valid()) dispatcher.send(scope, UUID.randomUUID(), signal, null, null);
        } catch (RuntimeException ignored) {
            // Local teardown must not depend on signaling.
        } finally {
            try { if (started) audio.microphone(false); }
            finally {
                try { if (started && scope.video) camera.camera(false); }
                finally {
                    micOn = videoOn = false;
                    try { if (started) audio.releaseRoute(); }
                    finally {
                        try { peer.close(); }
                        finally {
                            changed.run();
                            if (requestHistory != null && reason != EndReason.BUSY) requestHistory.run();
                        }
                    }
                }
            }
        }
    }
}
