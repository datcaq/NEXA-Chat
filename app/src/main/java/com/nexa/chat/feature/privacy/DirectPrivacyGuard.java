package com.nexa.chat.feature.privacy;

import java.util.UUID;

/** Main thread. Retained with one DIRECT model, never with a window or Activity. */
public final class DirectPrivacyGuard implements AutoCloseable {
    private final PrivacyModel privacy;
    private final UUID account, epoch, peer;
    private final AutoCloseable registration;
    private Runnable retire;

    public DirectPrivacyGuard(PrivacyModel privacy, UUID account, UUID epoch, UUID peer, Runnable retire) {
        this.privacy = privacy;
        this.account = account;
        this.epoch = epoch;
        this.peer = peer;
        this.retire = retire;
        registration = privacy.listen(this::onNotice);
        if (!current(privacy, account, epoch)) invalidate();
    }

    public boolean current(PrivacyModel owner, UUID user, UUID localEpoch) {
        return retire != null && privacy == owner && account.equals(user) && epoch.equals(localEpoch)
                && privacy.permitsOpenAttempt(account, epoch, peer);
    }

    /** A fresh outgoing-block read is a veto, never proof of a current server grant. */
    public void recheck(androidx.lifecycle.LifecycleOwner host, Runnable resume) {
        if (retire == null || !privacy.active()) return;
        var setting = privacy.recheck(peer);
        setting.events().observe(host, new androidx.lifecycle.Observer<PrivacyModel.State>() {
            @Override public void onChanged(PrivacyModel.State state) {
                if (setting.busy()) return;
                setting.events().removeObserver(this);
                if (retire == null) return;
                if (current(privacy, account, epoch) && Boolean.FALSE.equals(setting.value())
                        && setting.intent() == null) resume.run();
                else invalidate();
            }
        });
    }

    private void onNotice(PrivacyModel.Notice notice) {
        if (notice.kind == PrivacyModel.Kind.DISCOVERY_CHANGED || !account.equals(notice.account)
                || !epoch.equals(notice.epoch) || !peer.equals(notice.peer)) return;
        // Even a confirmed unblock cannot resurrect this grant. Require a fresh OPEN.
        invalidate();
    }

    private void invalidate() {
        Runnable stop = retire;
        close();
        if (stop != null) stop.run();
    }

    @Override public void close() {
        if (retire == null) return;
        retire = null;
        try { registration.close(); }
        catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }
}
