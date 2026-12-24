package com.nexa.chat.backend.messaging;

import java.time.Instant;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** The messaging projection of the principal already authenticated by Spring Security. */
final class DirectVerifiedPrincipal implements DirectMessagingService.Caller {
  private final UUID userId;
  private final UUID sessionId;
  private final Instant expiresAt;

  private DirectVerifiedPrincipal(UUID userId, UUID sessionId, Instant expiresAt) {
    this.userId = userId;
    this.sessionId = sessionId;
    this.expiresAt = expiresAt;
  }

  static DirectVerifiedPrincipal from(Authentication authentication) {
    if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) {
      throw DirectRestErrors.UNAUTHENTICATED.failure();
    }
    var claims = jwt.getToken().getClaims();
    return new DirectVerifiedPrincipal(claimId(claims.get("sub")), claimId(claims.get("sid")),
        jwt.getToken().getExpiresAt());
  }

  UUID userId() {
    return userId;
  }

  UUID sessionId() {
    return sessionId;
  }

  Instant expiresAt() {
    return expiresAt;
  }

  CombinedDirectBackend.VerifiedCaller ownerCaller() {
    return CombinedDirectBackend.restCaller(this);
  }

  private static UUID claimId(Object claim) {
    if (!(claim instanceof String value)) {
      throw DirectRestErrors.UNAUTHENTICATED.failure();
    }
    return DirectRestContracts.canonicalUuid(value, DirectRestErrors.UNAUTHENTICATED);
  }
}
