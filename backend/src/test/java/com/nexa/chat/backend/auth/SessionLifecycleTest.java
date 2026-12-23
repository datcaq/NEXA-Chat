package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SessionLifecycleTest {
  private static final String OLD_HASH = "a".repeat(64);
  private static final String NEW_HASH = "b".repeat(64);
  private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
  private final UUID user = UUID.randomUUID();
  private final UUID session = UUID.randomUUID();
  private final SessionLifecycle.Persistence persistence = mock(SessionLifecycle.Persistence.class);
  private final SessionLifecycle.Mutation tx = mock(SessionLifecycle.Mutation.class);
  private final SessionLifecycle lifecycle =
      new SessionLifecycle(persistence, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void rotationAdvancesGenerationAndPreservesAbsoluteExpiry() {
    recognized(state(true, false, NOW.plusSeconds(20)), false);

    assertEquals(Optional.of(new AuthRestService.Rotated(user, session, NOW.plusSeconds(20))),
        lifecycle.rotate(OLD_HASH, NEW_HASH, NOW));
    verify(tx).consumeAndReplace(NEW_HASH, 4, NOW);
    verifyNoMoreInteractions(tx);
  }

  @Test
  void reuseRevokesFamilyAndReturnsDenialWithoutThrowingThroughTransaction() {
    recognized(state(true, false, NOW.plusSeconds(20)), true);

    assertTrue(lifecycle.rotate(OLD_HASH, NEW_HASH, NOW).isEmpty());
    verify(tx).revokeFamilyAndSession(NOW);
    verifyNoMoreInteractions(tx);
  }

  @Test
  void expiredRevokedOrIneligibleSessionsDoNotRotate() {
    for (var state : new SessionLifecycle.SessionState[] {state(true, false, NOW),
        state(true, true, NOW.plusSeconds(20)), state(false, false, NOW.plusSeconds(20))}) {
      recognized(state, false);
      assertTrue(lifecycle.rotate(OLD_HASH, NEW_HASH, NOW).isEmpty());
    }
    verifyNoInteractions(tx);
  }

  @Test
  void logoutRevokesOnceAndRecognizedTombstoneReturnsSuccessWithoutMutation() {
    recognized(state(true, false, NOW.plusSeconds(20)), false);
    assertTrue(lifecycle.revoke(OLD_HASH, NOW));
    recognized(state(true, true, NOW.plusSeconds(20)), true);
    assertTrue(lifecycle.revoke(OLD_HASH, NOW));
    assertFalse(lifecycle.revoke(NEW_HASH, NOW));
    verify(tx).revokeFamilyAndSession(NOW);
    verifyNoMoreInteractions(tx);
  }

  @Test
  void authorityRequiresCorrectUserSessionEligibilityAndExpiry() {
    when(persistence.findSession(session)).thenReturn(Optional.of(state(true, false, NOW.plusSeconds(20))));
    assertTrue(lifecycle.isCurrent(user, session));
    assertFalse(lifecycle.isCurrent(UUID.randomUUID(), session));
    assertFalse(lifecycle.isCurrent(user, UUID.randomUUID()));

    when(persistence.findSession(session)).thenReturn(Optional.of(state(true, true, NOW.plusSeconds(20))),
        Optional.of(state(false, false, NOW.plusSeconds(20))), Optional.of(state(true, false, NOW)));
    assertFalse(lifecycle.isCurrent(user, session));
    assertFalse(lifecycle.isCurrent(user, session));
    assertFalse(lifecycle.isCurrent(user, session));
  }

  @Test
  void malformedRawTokenIsRejectedBeforePersistence() {
    assertThrows(IllegalArgumentException.class, () -> lifecycle.revoke("raw-token", NOW));
    assertThrows(IllegalArgumentException.class, () -> lifecycle.rotate(OLD_HASH, OLD_HASH, NOW));
    verifyNoInteractions(persistence);
  }

  private SessionLifecycle.SessionState state(boolean eligible, boolean revoked, Instant expires) {
    return new SessionLifecycle.SessionState(user, session, expires, eligible, revoked);
  }

  private void recognized(SessionLifecycle.SessionState state, boolean consumed) {
    doAnswer(call -> {
      SessionLifecycle.LockedWork<?> work = call.getArgument(1);
      return Optional.of(work.apply(new SessionLifecycle.Credential(state, 3, consumed), tx));
    }).when(persistence).withLockedCredential(eq(OLD_HASH), any());
  }
}
