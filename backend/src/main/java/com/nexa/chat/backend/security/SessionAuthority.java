package com.nexa.chat.backend.security;

import java.util.UUID;

/** Current server-side authority for an already cryptographically verified user/session pair. */
@FunctionalInterface
public interface SessionAuthority {
  /** Checks binding, account eligibility, session expiry and revocation against current state. */
  boolean isCurrent(UUID userId, UUID sessionId);
}
