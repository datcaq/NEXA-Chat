package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.messaging.DirectRestCursor.*;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class DirectRestCursorTest {
  private final Instant now = Instant.parse("2026-12-02T00:00:00Z");
  private final SecretKey key = new SecretKeySpec(new byte[32], "AES");
  private final Keys keys = new Keys() {
    public Key current() { return new Key(0xf1234567, key); }
    public Optional<SecretKey> lookup(int id) {
      return id == 0xf1234567 ? Optional.of(key) : Optional.empty();
    }
  };

  @Test
  void bindsEveryScopeFieldAndRejectsTamperingAndNoncanonicalEnvelope() {
    var codec = codecAt(now);
    var actor = UUID.randomUUID();
    var session = UUID.randomUUID();
    var conversation = UUID.randomUUID();
    var scope = new Scope(actor, session, 10, conversation);
    var boundary = new HistoryBoundary(7, 20, 15);
    var token = codec.seal(scope, boundary, codec.firstExpiry());
    assertEquals(boundary, codec.open(scope, token).boundary());
    assertNotEquals(token, codec.seal(scope, boundary, codec.firstExpiry()));
    assertFalse(token.contains("="));

    for (Scope mismatch : java.util.List.of(new Scope(UUID.randomUUID(), session, 10, conversation),
        new Scope(actor, UUID.randomUUID(), 10, conversation), new Scope(actor, session, 11, conversation),
        new Scope(actor, session, 10, UUID.randomUUID()), new Scope(actor, session, 10, null))) {
      expect(INVALID_CURSOR, () -> codec.open(mismatch, token));
    }
    byte[] bytes = Base64.getUrlDecoder().decode(token);
    bytes[bytes.length - 1] ^= 1;
    var changed = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    expect(INVALID_CURSOR, () -> codec.open(scope, changed));
    expect(INVALID_CURSOR, () -> codec.open(scope, token + "="));
  }

  @Test
  void preservesOriginalExpiryAcrossContinuationsAndChecksScopeFirst() {
    var codec = codecAt(now);
    var scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), 50, null);
    var token = codec.seal(scope, new ListBoundary(UUID.randomUUID()), codec.firstExpiry());
    var later = codecAt(now.plusSeconds(599));
    var first = later.open(scope, token);
    assertEquals(now.getEpochSecond() + 600, first.expiry());
    var next = later.seal(scope, new ListBoundary(UUID.randomUUID()), first.expiry());
    var expired = codecAt(now.plusSeconds(600));
    expect(CURSOR_EXPIRED, () -> expired.open(scope, next));
    expect(INVALID_CURSOR, () -> expired.open(
        new Scope(scope.actor(), UUID.randomUUID(), scope.limit(), null), next));
  }

  @Test
  void revisionChangeAndKeyOutageAreDistinct() {
    var codec = codecAt(now);
    var scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), 100, UUID.randomUUID());
    var token = codec.seal(scope, new HistoryBoundary(8, 30, 20), codec.firstExpiry());
    var history = (HistoryBoundary) codec.open(scope, token).boundary();
    history.requireCurrentRevision(8);
    expect(MEMBERSHIP_CHANGED, () -> history.requireCurrentRevision(9));
    var unavailable = new DirectRestCursor(new Keys() {
      public Key current() { throw new IllegalStateException(); }
      public Optional<SecretKey> lookup(int id) { throw new IllegalStateException(); }
    }, Clock.fixed(now, ZoneOffset.UTC));
    expect(AUTHORITY_UNAVAILABLE, () -> unavailable.open(scope, token));
    expect(AUTHORITY_UNAVAILABLE, () -> unavailable.seal(scope, history, unavailable.firstExpiry()));
  }

  private DirectRestCursor codecAt(Instant instant) {
    return new DirectRestCursor(keys, Clock.fixed(instant, ZoneOffset.UTC));
  }

  private static void expect(DirectRestErrors error, Runnable work) {
    assertEquals(error, assertThrows(DirectRestErrors.Failure.class, work::run).error());
  }
}
