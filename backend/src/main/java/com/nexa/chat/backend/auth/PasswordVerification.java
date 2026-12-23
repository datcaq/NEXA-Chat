package com.nexa.chat.backend.auth;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Verifies a password against account data supplied by a server-side lookup. */
final class PasswordVerification {
  private final PasswordEncoder encoder;
  private final String dummyHash;

  /**
   * The caller supplies a valid dummy hash using the same encoder policy and work factor as an
   * account hash. This keeps a hash check on the unknown and ineligible account paths.
   */
  PasswordVerification(PasswordEncoder encoder, String dummyHash) {
    this.encoder = Objects.requireNonNull(encoder);
    this.dummyHash = Objects.requireNonNull(dummyHash);
    if (dummyHash.isBlank()) {
      throw new IllegalArgumentException("A dummy password hash is required");
    }
  }

  /** A matched UUID is a password-verification result. Session issuance is a separate step. */
  Optional<UUID> verify(
      CharSequence password, UUID accountId, boolean maySignIn, String storedHash) {
    if (password == null || password.length() == 0) {
      return Optional.empty();
    }

    boolean eligible =
        accountId != null && maySignIn && storedHash != null && !storedHash.isBlank();
    try {
      boolean matches = encoder.matches(password, eligible ? storedHash : dummyHash);
      return eligible && matches ? Optional.of(accountId) : Optional.empty();
    } catch (IllegalArgumentException invalidHashOrInput) {
      // A rejected input or hash format cannot establish an authenticated identity.
      return Optional.empty();
    }
  }
}
