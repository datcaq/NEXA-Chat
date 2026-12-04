package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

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

  @Test
  void runtimeRotationIssuesWithCurrentKeyAndHonorsExistingCursorLifetime() {
    var scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), 10, UUID.randomUUID());
    var boundary = new HistoryBoundary(7, 20, 15);
    String oldSecret = fixtureSecret(1);
    String newSecret = fixtureSecret(2);
    String latestSecret = fixtureSecret(3);

    var old = new DirectRestCursor(runtimeKeys(37, oldSecret, ""), Clock.fixed(now, ZoneOffset.UTC));
    String outstanding = old.seal(scope, boundary, old.firstExpiry());
    assertEquals(37, keyId(outstanding));

    Instant rotatedAt = now.plusSeconds(120);
    String prior = "37:" + oldSecret;
    var rotated = new DirectRestCursor(runtimeKeys(38, newSecret, prior), Clock.fixed(rotatedAt, ZoneOffset.UTC));
    var carried = rotated.open(scope, outstanding);
    assertEquals(boundary, carried.boundary());
    assertEquals(old.firstExpiry(), carried.expiry());
    String continuation = rotated.seal(scope, boundary, carried.expiry());
    assertEquals(38, keyId(continuation));
    String fresh = rotated.seal(scope, boundary, rotated.firstExpiry());
    assertEquals(38, keyId(fresh));

    var overlap = runtimeKeys(39, latestSecret, prior + ",38:" + newSecret);
    var lastSecond = new DirectRestCursor(overlap, Clock.fixed(now.plusSeconds(599), ZoneOffset.UTC));
    assertEquals(boundary, lastSecond.open(scope, outstanding).boundary());
    assertEquals(boundary, lastSecond.open(scope, continuation).boundary());
    var expired = new DirectRestCursor(overlap, Clock.fixed(now.plusSeconds(600), ZoneOffset.UTC));
    expect(CURSOR_EXPIRED, () -> expired.open(scope, outstanding));
    expect(CURSOR_EXPIRED, () -> expired.open(scope, continuation));
    assertEquals(boundary, expired.open(scope, fresh).boundary());

    var wrongScope = new Scope(UUID.randomUUID(), scope.session(), scope.limit(), scope.conversation());
    expect(INVALID_CURSOR, () -> lastSecond.open(wrongScope, outstanding));
    byte[] changed = Base64.getUrlDecoder().decode(outstanding);
    changed[changed.length - 1] ^= 1;
    expect(INVALID_CURSOR, () -> lastSecond.open(scope,
        Base64.getUrlEncoder().withoutPadding().encodeToString(changed)));
    var afterOverlap = new DirectRestCursor(runtimeKeys(39, latestSecret, "38:" + newSecret),
        Clock.fixed(now.plusSeconds(600), ZoneOffset.UTC));
    expect(INVALID_CURSOR, () -> afterOverlap.open(scope, outstanding));
    assertEquals(boundary, afterOverlap.open(scope, fresh).boundary());
  }

  @Test
  void runtimeRejectsDuplicateOrMalformedPriorKeysWithoutExposingValues() {
    String oldSecret = fixtureSecret(1);
    String currentSecret = fixtureSecret(2);
    for (String prior : java.util.List.of("38:" + oldSecret, "37:" + oldSecret + ",37:" + oldSecret,
        "not-a-key", "37:broken")) {
      runtimeContext(38, currentSecret, prior).run(context -> {
        assertThat(context).hasFailed();
        Throwable root = context.getStartupFailure();
        while (root.getCause() != null) root = root.getCause();
        assertFalse(root.getMessage().contains(oldSecret));
        assertFalse(root.getMessage().contains(currentSecret));
      });
    }
  }

  private static int keyId(String token) {
    return java.nio.ByteBuffer.wrap(Base64.getUrlDecoder().decode(token)).getInt(1);
  }

  private static String fixtureSecret(int variant) {
    byte[] bytes = new byte[32];
    bytes[0] = (byte) variant;
    return Base64.getEncoder().encodeToString(bytes);
  }

  private static Keys runtimeKeys(int current, String secret, String prior) {
    var result = new java.util.concurrent.atomic.AtomicReference<Keys>();
    runtimeContext(current, secret, prior).run(context -> result.set(context.getBean(Keys.class)));
    return java.util.Objects.requireNonNull(result.get());
  }

  private static ApplicationContextRunner runtimeContext(int current, String secret, String prior) {
    return new ApplicationContextRunner().withUserConfiguration(DirectRestRuntimeConfiguration.class)
        .withInitializer(context -> context.addBeanFactoryPostProcessor(factory ->
            factory.getBeanDefinition("directOperations").setLazyInit(true)))
        .withPropertyValues("nexa.auth.postgres-candidate.enabled=true",
            "nexa.privacy.postgres-candidate.enabled=true", "nexa.messaging.direct-rest.enabled=true",
            "nexa.messaging.direct-rest.cursor-key-id=" + current, "nexa.messaging.direct-rest.cursor-key=" + secret,
            "nexa.messaging.direct-rest.cursor-prior-keys=" + prior);
  }

  private DirectRestCursor codecAt(Instant instant) {
    return new DirectRestCursor(keys, Clock.fixed(instant, ZoneOffset.UTC));
  }

  private static void expect(DirectRestErrors error, Runnable work) {
    assertEquals(error, assertThrows(DirectRestErrors.Failure.class, work::run).error());
  }
}
