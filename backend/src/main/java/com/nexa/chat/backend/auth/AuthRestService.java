package com.nexa.chat.backend.auth;

import com.nimbusds.jose.JOSEException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
final class AuthRestService {
  private static final Duration REFRESH_LIFETIME = Duration.ofDays(30);
  private final ObjectProvider<AccountPasswordCheck> passwords;
  private final ObjectProvider<AccessTokens> tokens;
  private final ObjectProvider<Store> stores;
  private final SecureRandom random = new SecureRandom();
  private final Clock clock;

  AuthRestService(ObjectProvider<AccountPasswordCheck> passwords, ObjectProvider<AccessTokens> tokens,
      ObjectProvider<Store> stores, ObjectProvider<Clock> clocks) {
    this.passwords = passwords;
    this.tokens = tokens;
    this.stores = stores;
    this.clock = clocks.getIfAvailable(Clock::systemUTC);
  }

  AuthRestController.Login login(String phone, String password) {
    AccessTokens access = required(tokens);
    Store store = required(stores);
    UUID user = required(passwords).verify(phone, password)
        .orElseThrow(() -> AuthRestController.Problem.INVALID_CREDENTIALS.failure());
    String refresh = newRefresh();
    Instant now = clock.instant();
    Instant expires = now.plus(REFRESH_LIFETIME);
    Opened opened = (store instanceof PostgresAuthStore postgres
        ? postgres.openVerified(user,hash(refresh),now,expires,
            () -> required(passwords).verify(phone,password).filter(user::equals).isPresent())
        : store.open(user, hash(refresh), now, expires))
        .orElseThrow(() -> AuthRestController.Problem.INVALID_CREDENTIALS.failure());
    AuthRestController.Tokens credentials = credentials(access, user, opened.sessionId(), refresh, opened.expiresAt());
    return new AuthRestController.Login(
        new AuthRestController.User(user, opened.profileComplete()), credentials);
  }

  AuthRestController.Profile profile(String bearer) {
    AccessTokens.Identity principal = required(tokens).verify(bearer)
        .orElseThrow(() -> AuthRestController.Problem.UNAUTHENTICATED.failure());
    AuthRestController.Profile profile = required(stores).profile(principal.userId())
        .orElseThrow(() -> AuthRestController.Problem.FORBIDDEN.failure());
    if (!principal.userId().equals(profile.id())) {
      throw AuthRestController.Problem.SERVICE_UNAVAILABLE.failure();
    }
    return profile;
  }

  AuthRestController.Tokens refresh(String previous) {
    AccessTokens access = required(tokens);
    Store store = required(stores);
    String replacement = newRefresh();
    Instant now = clock.instant();
    Rotated rotated = store.rotate(hash(previous), hash(replacement), now)
        .orElseThrow(() -> AuthRestController.Problem.INVALID_REFRESH_TOKEN.failure());
    if (!now.isBefore(rotated.expiresAt()) || rotated.expiresAt().isAfter(now.plus(REFRESH_LIFETIME))) {
      throw AuthRestController.Problem.SERVICE_UNAVAILABLE.failure();
    }
    return credentials(access, rotated.userId(), rotated.sessionId(), replacement, rotated.expiresAt());
  }

  void logout(String refresh) {
    if (!required(stores).revoke(hash(refresh), clock.instant())) {
      throw AuthRestController.Problem.INVALID_REFRESH_TOKEN.failure();
    }
  }

  private AuthRestController.Tokens credentials(
      AccessTokens access, UUID user, UUID session, String refresh, Instant expires) {
    try {
      AccessTokens.Issued issued = access.issueWithExpiry(user, session);
      return new AuthRestController.Tokens(session, issued.value(), issued.expiresAt(), refresh, expires);
    } catch (JOSEException | IllegalStateException failure) {
      throw AuthRestController.Problem.SERVICE_UNAVAILABLE.failure();
    }
  }

  private static <T> T required(ObjectProvider<T> provider) {
    T dependency = provider.getIfAvailable();
    if (dependency == null) {
      throw AuthRestController.Problem.SERVICE_UNAVAILABLE.failure();
    }
    return dependency;
  }

  private String newRefresh() {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static String hash(String token) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(token.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable", impossible);
    }
  }

  interface Store {
    /** Recheck account eligibility and commit the user/session binding before returning. */
    Optional<Opened> open(UUID userId, String refreshHash, Instant now, Instant absoluteExpiry);

    Optional<AuthRestController.Profile> profile(UUID userId);

    /**
     * Atomically consume the old hash and store its replacement under the same absolute expiry.
     * Recognized reuse revokes the token family and returns empty, including on ambiguous retry.
     */
    Optional<Rotated> rotate(String priorHash, String replacementHash, Instant now);

    /** True after revoke or for a recognized same-session revoked hash retained as a tombstone. */
    boolean revoke(String refreshHash, Instant now);
  }

  record Opened(UUID sessionId, boolean profileComplete, Instant expiresAt) {
    Opened {
      Objects.requireNonNull(sessionId);
      Objects.requireNonNull(expiresAt);
    }
  }

  record Rotated(UUID userId, UUID sessionId, Instant expiresAt) {
    Rotated {
      Objects.requireNonNull(userId);
      Objects.requireNonNull(sessionId);
      Objects.requireNonNull(expiresAt);
    }
  }
}
