package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.security.SessionAuthority;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Refresh and revoke orchestration over a transaction supplied by the persistence adapter. */
final class SessionLifecycle implements SessionAuthority {
  private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
  private final Persistence persistence;
  private final Clock clock;

  SessionLifecycle(Persistence persistence, Clock clock) {
    this.persistence = Objects.requireNonNull(persistence);
    this.clock = Objects.requireNonNull(clock);
  }

  @Override
  public boolean isCurrent(UUID userId, UUID sessionId) {
    return persistence.findSession(sessionId).filter(state -> state.sessionId().equals(sessionId)
        && state.userId().equals(userId) && state.activeAt(clock.instant())).isPresent();
  }

  Optional<AuthRestService.Rotated> rotate(String priorHash, String replacementHash, Instant now) {
    requireHash(priorHash);
    requireHash(replacementHash);
    if (priorHash.equals(replacementHash)) {
      throw new IllegalArgumentException("Refresh replacement must differ");
    }

    return persistence.<Optional<AuthRestService.Rotated>>withLockedCredential(priorHash, (credential, tx) -> {
      SessionState session = credential.session();
      if (!session.activeAt(now)) {
        return Optional.empty();
      }
      if (credential.consumed()) {
        // Return a denial normally so the adapter commits the family revocation.
        tx.revokeFamilyAndSession(now);
        return Optional.empty();
      }
      tx.consumeAndReplace(replacementHash, Math.incrementExact(credential.generation()), now);
      return Optional.of(new AuthRestService.Rotated(
          session.userId(), session.sessionId(), session.absoluteExpiry()));
    }).orElseGet(Optional::empty);
  }

  boolean revoke(String refreshHash, Instant now) {
    requireHash(refreshHash);
    return persistence.withLockedCredential(refreshHash, (credential, tx) -> {
      if (!now.isBefore(credential.session().absoluteExpiry())) {
        return false;
      }
      if (!credential.session().revoked()) {
        tx.revokeFamilyAndSession(now);
      }
      // The adapter can expose a retained revoked credential only as a same-session tombstone.
      return true;
    }).orElse(false);
  }

  private static void requireHash(String hash) {
    if (hash == null || !HASH.matcher(hash).matches()) {
      throw new IllegalArgumentException("Expected a canonical refresh hash");
    }
  }

  record SessionState(UUID userId, UUID sessionId, Instant absoluteExpiry,
      boolean accountEligible, boolean revoked) {
    SessionState {
      Objects.requireNonNull(userId);
      Objects.requireNonNull(sessionId);
      Objects.requireNonNull(absoluteExpiry);
    }

    boolean activeAt(Instant now) {
      return accountEligible && !revoked && now.isBefore(absoluteExpiry);
    }
  }

  record Credential(SessionState session, long generation, boolean consumed) {
    Credential {
      Objects.requireNonNull(session);
      if (generation < 0) throw new IllegalArgumentException("Negative refresh generation");
    }
  }

  interface Persistence {
    /** Read current account eligibility and session state together. */
    Optional<SessionState> findSession(UUID sessionId);

    /**
     * Resolve by hash, lock the session/family shared by every generation and re-read state.
     * Invoke work only for a recognized credential or eligible retained same-session tombstone.
     * Hold the lock until commit or rollback and only return results after the commit succeeds.
     * Account eligibility must be read consistently with revocation and rotation.
     */
    <T> Optional<T> withLockedCredential(String hash, LockedWork<T> work);
  }

  interface LockedWork<T> {
    T apply(Credential credential, Mutation transaction);
  }

  interface Mutation {
    /** Mark the generation consumed and insert its successor without extending the family expiry. */
    void consumeAndReplace(String replacementHash, long generation, Instant now);

    /** Revoke the exact locked family and its session while retaining approved tombstones. */
    void revokeFamilyAndSession(Instant now);
  }
}
