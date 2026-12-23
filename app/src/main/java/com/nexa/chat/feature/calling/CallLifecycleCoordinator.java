package com.nexa.chat.feature.calling;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.*;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionRepository;
import java.util.Objects;

/** Obtain from the activity's ViewModelStore. Session revocation is independent of rotation. */
public final class CallLifecycleCoordinator extends ViewModel implements DefaultLifecycleObserver {
    private DirectCall call;
    private SessionRepository.Subscription watch;
    private LifecycleOwner owner;

    public static DirectCall.Timer policyTimer(){
        return new DirectCall.Timer(){
            public Runnable schedule(Runnable task){return timeout(CallChannel.RING_MS).schedule(task);}
            public Runnable schedule(CallStateMachine.State phase,Runnable task){
                return phase==CallStateMachine.State.RECONNECTING
                        ? timeout(CallChannel.REPLAY_MS).schedule(task) : schedule(task);
            }
        };
    }

    public static DirectCall.Timer timeout(long milliseconds) {
        if (milliseconds <= 0) throw new IllegalArgumentException();
        Handler main = new Handler(Looper.getMainLooper());
        return task -> {
            main.postDelayed(task, milliseconds);
            return () -> main.removeCallbacks(task);
        };
    }

    public void attach(LifecycleOwner next) {
        if (owner != null) owner.getLifecycle().removeObserver(this);
        owner = Objects.requireNonNull(next);
        owner.getLifecycle().addObserver(this);
        update();
    }

    private static boolean verified(ForegroundAuthSession auth, DirectCall next) {
        var session = next.scope.chat.session;
        return auth.serverSessionId(session.account(), session.epoch())
                .filter(session.sessionId()::equals).isPresent() && next.scope.valid();
    }

    /** Install once per admission. Rotation only reattaches the lifecycle owner. */
    public boolean installAuthenticated(DirectCall next, ForegroundAuthSession auth) {
        if (!verified(auth, next)) { next.close(); return false; }
        if (!install(next)) return false;
        Handler main = new Handler(Looper.getMainLooper());
        watch = auth.sessions().observe(main::post, ignored -> {
            if (call == next && !verified(auth, next)) retire();
        });
        if (!verified(auth, next)) { retire(); return false; }
        return true;
    }

    /** Block and grant callbacks carry the original admission so a late revoke cannot end a new call. */
    public void revoke(CallAdmission original) {
        if (call != null && call.scope == original) retire();
    }

    boolean install(DirectCall next) {
        if (call != null && call.active() || !next.active()) return false;
        retire();
        call = next;
        update();
        return true;
    }

    public CallSession session() {
        return call != null && call.active() ? call : null;
    }

    boolean foreground() {
        return owner != null && owner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
    }

    private void update() {
        if (call != null) call.foreground(foreground());
    }

    @Override public void onResume(LifecycleOwner source) {
        if(source==owner) {
            if(call!=null) call.permissionsChanged();
            update();
        }
    }
    @Override public void onPause(LifecycleOwner source) {
        if (source == owner && call != null) call.foreground(false);
    }
    @Override public void onDestroy(LifecycleOwner source) {
        if (source == owner) { owner = null; update(); }
    }

    /** Invoked by the authenticated owner on logout, block, account or grant/period change. */
    public void retire() {
        if (watch != null) watch.close();
        watch = null;
        if (call != null) call.close();
        call = null;
    }

    @Override protected void onCleared() {
        if (owner != null) owner.getLifecycle().removeObserver(this);
        owner = null;
        retire();
    }
}
