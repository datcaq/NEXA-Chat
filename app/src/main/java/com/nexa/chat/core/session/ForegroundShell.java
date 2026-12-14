package com.nexa.chat.core.session;

import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import java.util.Optional;
import java.util.concurrent.Executor;

/** Android host boundary around the internal Session V2 admission policy. */
public final class ForegroundShell implements AutoCloseable {
    private final ForegroundAuthSession auth;
    private final ShellSessionAdmission admission;

    public ForegroundShell(ForegroundAuthSession auth, Executor owner, Runnable onChanged) {
        this.auth = auth;
        admission = new ShellSessionAdmission(Optional.of(auth.sessions()), owner, onChanged);
    }

    public void start() { admission.start(); }
    public Optional<SessionSnapshot> home() { return admission.currentHomeScope().filter(
            scope -> auth.isCurrentScope(scope.getCurrentUserId(), scope.getSessionEpoch())); }
    public void logout() { auth.logout(); }

    @Override public void close() {
        admission.close();
    }
}
