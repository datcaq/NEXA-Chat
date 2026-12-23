package com.nexa.chat.backend.security;

import java.util.UUID;

/** Locks and validates the authoritative session until the current shared DB transaction ends. */
@FunctionalInterface
public interface TransactionSessionFence {
  boolean lockCurrentSession(UUID userId, UUID sessionId);
}
