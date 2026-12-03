package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;

/** Entry point for DIRECT once an approved transport and relationship adapter are supplied. */
public final class CombinedDirectBackend {
  private static final Duration JWT_SKEW = Duration.ofSeconds(30);
  private final DirectMessagingService storage;
  private final DirectResponseAdmission responses;

  CombinedDirectBackend(
      JdbcTemplate jdbc,
      PlatformTransactionManager transactions,
      TransactionSessionFence sessions,
      Supplier<Authority> relationships) {
    Authority fenced = new Authority() {
      @Override
      public UUID authenticate(Caller caller) {
        if (caller instanceof VerifiedCaller actor && actor.policy != null) {
          return actor.userId;
        }
        return null;
      }

      @Override
      public boolean mayOpen(Caller caller, UUID account, AccountPair pair) {
        return caller instanceof VerifiedCaller actor
            && lockCurrent(actor, account)
            && actor.policy.mayOpen(actor, account, pair);
      }

      @Override
      public boolean mayDisclose(Caller caller, UUID account, AccountPair pair) {
        return caller instanceof VerifiedCaller actor
            && lockCurrent(actor, account)
            && actor.policy.mayDisclose(actor, account, pair);
      }

      @Override
      public Admission admission(Caller caller, UUID account, AccountPair pair, UUID binding) {
        return caller instanceof VerifiedCaller actor && lockCurrent(actor, account)
            ? actor.policy.admission(actor, account, pair, binding) : Admission.DENIED;
      }

      private boolean lockCurrent(VerifiedCaller actor, UUID account) {
        // DIRECT owns pair/key locks before taking the Auth row locks. Auth writers take no DIRECT
        // locks. The response-admission transaction acquires a fresh fence after storage commits.
        return actor.userId.equals(account)
            && sessions.lockCurrentSession(actor.userId, actor.sessionId)
            && Clock.systemUTC().instant().minus(JWT_SKEW).isBefore(actor.expiresAt);
      }
    };
    storage = new DirectMessagingService(jdbc, transactions, fenced);
    responses = new DirectResponseAdmission(jdbc, transactions, fenced);
    this.relationships = relationships;
  }

  private final Supplier<Authority> relationships;

  public UUID open(UUID peer) {
    return storage.open(caller(), peer);
  }

  public Message send(Send operation) {
    return responses.send(caller(), operation);
  }

  public History history(UUID conversation, Continuation page, int size) {
    return storage.history(caller(), conversation, page, size);
  }

  private Caller caller() {
    if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken auth
        && auth.isAuthenticated() && auth.getToken().getExpiresAt() != null) {
      return new VerifiedCaller(
          UUID.fromString(auth.getToken().getSubject()),
          UUID.fromString(auth.getToken().getClaimAsString("sid")),
          auth.getToken().getExpiresAt(), relationships.get());
    }
    return null;
  }

  static VerifiedCaller restCaller(DirectVerifiedPrincipal actor) {
    return new VerifiedCaller(actor.userId(), actor.sessionId(), actor.expiresAt(), null);
  }

  public static final class VerifiedCaller implements Caller {
    private final UUID userId;
    private final UUID sessionId;
    private final java.time.Instant expiresAt;
    private final Authority policy;

    private VerifiedCaller(UUID userId, UUID sessionId, java.time.Instant expiresAt, Authority policy) {
      this.userId = userId;
      this.sessionId = sessionId;
      this.expiresAt = expiresAt;
      this.policy = policy;
    }

    /**
     * Projects a principal already verified by the host resource server. Storage adapters still
     * validate current session state inside their transaction.
     */
    public static VerifiedCaller fromAuthentication(Authentication authentication) {
      if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated()
          || token.getToken().getExpiresAt() == null
          || !Clock.systemUTC().instant().minus(JWT_SKEW).isBefore(token.getToken().getExpiresAt())) {
        return null;
      }
      try {
        UUID user = DirectRestContracts.canonicalUuid(token.getToken().getSubject(),
            DirectRestErrors.UNAUTHENTICATED);
        UUID session = DirectRestContracts.canonicalUuid(token.getToken().getClaimAsString("sid"),
            DirectRestErrors.UNAUTHENTICATED);
        return new VerifiedCaller(user, session, token.getToken().getExpiresAt(), null);
      } catch (DirectRestErrors.Failure rejected) {
        return null;
      }
    }

    public boolean withinTokenLifetime() {
      return expiresAt != null && Clock.systemUTC().instant().minus(JWT_SKEW).isBefore(expiresAt);
    }

    public UUID userId() { return userId; }

    public UUID sessionId() { return sessionId; }
  }
}
