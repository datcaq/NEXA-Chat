package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;
import java.util.function.Supplier;

/** The issuer verifies the opaque invitation. Never open URLs or use QR text as a peer ID. */
public final class QrInvitationAdapter implements AutoCloseable {
    public interface Verifier {
        Identity verify(Scope viewer, String opaque);
        boolean invite(Scope viewer, Identity verified, UUID operation);
    }

    public static final class Identity {
        public final UUID peer;
        public final long expiresAt;
        public Identity(UUID peer, long expiresAt) {
            this.peer = Objects.requireNonNull(peer);
            this.expiresAt = expiresAt;
        }
    }

    private final Scope owner;
    private final Supplier<Scope> live;
    private final Verifier verifier;
    private final java.util.function.LongSupplier clock;
    private Identity pending;
    private boolean closed;

    public QrInvitationAdapter(Scope owner, Supplier<Scope> live, Verifier verifier,
                               java.util.function.LongSupplier clock) {
        this.owner = Objects.requireNonNull(owner);
        this.live = live;
        this.verifier = verifier;
        this.clock = clock;
    }

    public boolean available() {
        if (!owner.equals(live.get())) close();
        return !closed && verifier != null;
    }

    public Identity inspect(String opaque) {
        pending = null;
        if (!available() || opaque == null || opaque.trim().isEmpty() || opaque.length() > 4096) return null;
        Identity result = verifier.verify(owner, opaque);
        if (available() && result != null && !owner.account().equals(result.peer)
                && result.expiresAt > clock.getAsLong()) pending = result;
        return pending;
    }

    public boolean confirm(Identity identity) {
        if (!available() || identity == null || identity != pending) return false;
        pending = null;
        return identity.expiresAt > clock.getAsLong() && verifier.invite(owner,identity,UUID.randomUUID());
    }
    @Override public void close() { closed = true; pending = null; }
}
