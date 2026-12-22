package com.nexa.chat.feature.calling;

import android.os.SystemClock;
import android.view.View;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import com.nexa.chat.R;
import com.nexa.chat.ui.CallPanel;
import com.nexa.chat.ui.CallPanel.Action;
import com.nexa.chat.ui.CallPanel.State;
import java.util.*;
import java.util.function.*;

/** Retained by the verified conversation. Only the panel binding belongs to an Activity. */
public final class CallController implements AutoCloseable {
    public interface Factory {
        boolean available(boolean video);
        DirectCall outgoing(boolean video);
    }

    private final BooleanSupplier current;
    private final Predicate<CallAdmission> permits;
    private final Factory factory;
    private final com.nexa.chat.feature.auth.session.ForegroundAuthSession auth;
    private CallLifecycleCoordinator owner;
    private DirectCall call;
    private Runnable refresh;
    private boolean closed;
    private Runnable cancelRecovery;

    public void recovering(Runnable cancel) {
        cancelRecovery = cancel;
        update();
    }

    public CallController(BooleanSupplier current, Predicate<CallAdmission> permits, Factory factory,
                          com.nexa.chat.feature.auth.session.ForegroundAuthSession auth) {
        this.current = current;
        this.permits = permits;
        this.factory = factory;
        this.auth = auth;
    }

    private boolean install(DirectCall next) {
        if (next == null) return false;
        if (owner == null || closed || !current.getAsBoolean() || !permits.test(next.scope)
                || auth == null || !owner.installAuthenticated(next,auth)) {
            next.close();
            return false;
        }
        attachSession(next);
        return true;
    }

    private void attachSession(DirectCall next) {
        if (call != null) call.observe(() -> {});
        call = next;
        call.observe(this::update);
        update();
    }

    // Reattach only an already installed call with the same authenticated conversation lineage.
    void restore(CallLifecycleCoordinator coordinator) {
        CallSession active = coordinator.session();
        if (!closed && current.getAsBoolean() && active instanceof DirectCall && call == null) {
            DirectCall admitted = (DirectCall) active;
            if (permits.test(admitted.scope)) {
                owner = coordinator;
                attachSession(admitted);
            }
        }
    }

    public boolean incoming(DirectCall next) {
        return foreground() && next != null && next.state() == CallStateMachine.State.INCOMING && install(next);
    }

    boolean foreground() { return !closed && owner != null && owner.foreground() && current.getAsBoolean(); }
    boolean occupied() { return owner != null && owner.session() != null; }

    public void availabilityChanged() { update(); }

    public boolean resume(DirectCall next) {
        return next != null && next.state() == CallStateMachine.State.CONNECTING && install(next);
    }

    private void update() { if (refresh != null) refresh.run(); }

    public CallPanel.Port bind(AppCompatActivity activity, String title) {
        if (auth != null) {
            owner = new ViewModelProvider(activity).get(CallLifecycleCoordinator.class);
            owner.attach(activity);
            restore(owner);
        }
        return new CallPanel.Port() {
            private Runnable observer;
            private boolean detached;
            public boolean current() { return !closed && !detached && current.getAsBoolean(); }
            public boolean video() { return call != null && call.scope.video; }
            public boolean muted() { return call == null || call.muted(); }
            public boolean cameraOn() { return call != null && call.videoEnabled(); }
            private CallVideoOutput.Binding videoBinding;
            public boolean speaker() { return current() && call != null && call.speakerOn(); }
            public Object admission() { return call == null ? this : call; }
            public int statusLabel() {
                if (call == null) return 0;
                if (call.terminal() && call.outcome() == CallHistory.Outcome.MISSED)
                    return R.string.call_missed;
                switch (call.endReason()) {
                    case BUSY: return R.string.call_peer_busy;
                    case TIMEOUT: return R.string.call_timeout;
                    case DECLINED: return R.string.call_declined;
                    case CANCELLED: return R.string.call_cancelled;
                    default: return 0;
                }
            }
            public boolean busy() {
                return current() && call == null && occupied();
            }
            public String identity() { return title == null ? "" : title; }
            public List<View> tiles() {
                releaseTiles();
                if (!current() || call == null || !permits.test(call.scope)) return Collections.emptyList();
                var output = call.videoOutput();
                if (output == null) return Collections.emptyList();
                videoBinding = output.attachVideo(activity);
                return videoBinding == null ? Collections.emptyList() : videoBinding.views();
            }
            public void releaseTiles() {
                var old = videoBinding;
                videoBinding = null;
                if (old != null) old.close();
            }
            public long connectedElapsedRealtime() {
                if (call == null || call.connectedAt() == 0) return 0;
                return SystemClock.elapsedRealtime() - (System.nanoTime()-call.connectedAt())/1000000L;
            }
            public State state() {
                if (cancelRecovery != null) return State.RECONNECTING;
                if (call == null) return null;
                var state = call.state();
                return state == CallStateMachine.State.IDLE ? null : State.valueOf(state.name());
            }
            public boolean allowed(Action a) {
                if (!current()) return false;
                State s = state();
                if (s == null) return a == Action.VOICE || a == Action.VIDEO;
                switch (s) {
                    case INCOMING: return a == Action.ACCEPT || a == Action.DECLINE;
                    case OUTGOING: return a == Action.CANCEL;
                    case CONNECTING:
                    case RECONNECTING: return a == Action.END;
                    case CONNECTED: return a == Action.END || a == Action.MUTE
                            || a == Action.SPEAKER && call.canRoute()
                            || video() && (a == Action.CAMERA || a == Action.FLIP && cameraOn());
                    default: return a == Action.END;
                }
            }
            public boolean available(Action a) {
                if (!current()) return false;
                if (cancelRecovery != null) return a == Action.END;
                if (a == Action.VOICE || a == Action.VIDEO)
                    return call == null && factory != null && auth != null && owner != null
                            && !busy() && factory.available(a == Action.VIDEO);
                return call != null && (call.terminal() ? a == Action.END : permits.test(call.scope));
            }
            public void dispatch(Action action) {
                if (!allowed(action) || !available(action)) return;
                if (cancelRecovery != null) {
                    cancelRecovery.run();
                    return;
                }
                switch (action) {
                    case VOICE:
                    case VIDEO:
                        boolean video = action == Action.VIDEO;
                        DirectCall next = factory.outgoing(video);
                        if (next == null) return;
                        if (!next.scope.outgoing() || next.scope.video != video) { next.close(); return; }
                        if (install(next)) next.start();
                        break;
                    case ACCEPT: call.accept(); break;
                    case MUTE: call.microphone(muted()); break;
                    case SPEAKER: call.routeSpeaker(!speaker()); break;
                    case CAMERA: call.camera(!cameraOn()); break;
                    case FLIP: call.switchCamera(); break;
                    case END:
                    case CANCEL:
                    case DECLINE:
                        if (call.terminal()) { call.observe(() -> {}); call = null; update(); }
                        else call.hangup();
                        break;
                    default: break;
                }
            }
            public void observe(Runnable r) { refresh = observer = r; }
            public void detach() {
                detached = true;
                releaseTiles();
                if (refresh == observer) refresh = null;
                observer = null;
            }
        };
    }

    @Override public void close() {
        closed = true;
        cancelRecovery = null;
        if (call != null) {
            call.observe(() -> {});
            if (owner != null) owner.revoke(call.scope);
            call.close();
            call = null;
        }
        update();
        refresh = null;
        owner = null;
    }
}
