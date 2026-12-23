package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;
import java.util.function.Supplier;

/** The issuer verifies the opaque invitation. Never open URLs or use QR text as a peer ID. */
public final class QrInvitationAdapter implements AutoCloseable {
    public interface Verifier {
        Identity verify(Scope viewer, String opaque);
        // Both capabilities must come from the authenticated issuer. No public codec is registered.
        default boolean identityEnabled(Scope viewer) { return false; }
        default boolean invitationsEnabled(Scope viewer) { return false; }
        boolean invite(Invitation invitation);
    }

    public static final class Invitation {
        public final Scope viewer;
        public final Identity verified;
        // Client idempotency key only. No invitation token is generated locally.
        public final UUID operation = UUID.randomUUID();
        private Invitation(Scope viewer, Identity verified) {
            this.viewer = viewer;
            this.verified = verified;
        }
    }

    public static final class Identity {
        public final UUID peer;
        public final long expiresAt;
        /** Authorized plain text for this scan only. Null for older verifiers. */
        public final String displayName;
        public Identity(UUID peer, long expiresAt) { this(peer, expiresAt, null); }
        Identity(UUID peer, long expiresAt, String displayName) {
            this.displayName = displayName;
            this.peer = Objects.requireNonNull(peer);
            this.expiresAt = expiresAt;
        }
    }

    private final Scope owner;
    private final Supplier<Scope> live;
    private final Verifier verifier;
    private final java.util.function.LongSupplier clock;
    private volatile Identity pending;
    private volatile boolean closed;

    public QrInvitationAdapter(Scope owner, Supplier<Scope> live, Verifier verifier,
                               java.util.function.LongSupplier clock) {
        this.owner = Objects.requireNonNull(owner);
        this.live = live;
        this.verifier = verifier;
        this.clock = clock;
    }

    public boolean availableFor(Scope expected) {
        return owner.equals(expected) && available();
    }

    public boolean available() {
        if (!owner.equals(live.get())) close();
        if (closed || verifier == null || !verifier.identityEnabled(owner)) {
            pending = null;
            return false;
        }
        return true;
    }

    public Identity inspect(String opaque) {
        pending = null;
        if (!available() || opaque == null || opaque.trim().isEmpty() || opaque.length() > 4096) return null;
        Identity result = verifier.verify(owner, opaque);
        if (available() && result != null && !owner.account().equals(result.peer)
                && result.expiresAt > clock.getAsLong()) pending = result;
        return pending;
    }

    public boolean canInvite(Identity identity) {
        if (!available() || identity == null || identity != pending) return false;
        return identity.expiresAt > clock.getAsLong() && verifier.invitationsEnabled(owner)
                && available() && identity == pending && identity.expiresAt > clock.getAsLong();
    }

    public void discard(Identity identity) {
        if (identity == pending) pending = null;
    }

    public boolean confirm(Identity identity) {
        boolean allowed = canInvite(identity);
        discard(identity);
        return allowed && verifier.invite(new Invitation(owner,identity)) && available();
    }
    @Override public void close() { closed = true; pending = null; }
}
