package com.nexa.chat.backend.groups;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/** Groups projection of the authenticated JWT principal supplied by Spring Security. */
record GroupPrincipal(UUID userId, UUID sessionId) {
  static GroupPrincipal from(Jwt jwt) {
    if (jwt == null) throw new IllegalArgumentException("JWT principal is required");
    return new GroupPrincipal(uuid(jwt.getClaims().get("sub")), uuid(jwt.getClaims().get("sid")));
  }

  private static UUID uuid(Object claim) {
    if (!(claim instanceof String value) || value.length() != 36) {
      throw new IllegalArgumentException("Expected a UUID claim");
    }
    UUID id = UUID.fromString(value);
    if (!id.toString().equalsIgnoreCase(value)) {
      throw new IllegalArgumentException("Expected a canonical UUID claim");
    }
    return id;
  }
}
