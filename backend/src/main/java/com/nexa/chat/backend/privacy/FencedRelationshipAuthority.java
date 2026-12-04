package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict.*;

/** Composes current policy facts with the existing Auth fence. The caller owns the DIRECT
 * pair lock(s) before invoking this adapter. No snapshot is retained across evaluations.
 */
public final class FencedRelationshipAuthority implements RelationshipAuthority {
  private final DataSource dataSource;
  private final TransactionSessionFence sessions;
  private final Reader reader;

  public FencedRelationshipAuthority(
      DataSource dataSource, TransactionSessionFence sessions, Reader reader) {
    this.dataSource = Objects.requireNonNull(dataSource);
    this.sessions = Objects.requireNonNull(sessions);
    this.reader = Objects.requireNonNull(reader);
  }

  @Override
  public Decision decide(VerifiedCaller caller, Query query) {
    if (caller == null) return new Decision(DENIED, null);
    return decide(caller.userId(), caller.sessionId(), query);
  }

  Decision decide(UUID actor, UUID session, Query query) {
    if (!actor.equals(query.pair().low()) && !actor.equals(query.pair().high())) {
      return new Decision(DENIED, null);
    }
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
        || !TransactionSynchronizationManager.hasResource(dataSource)) {
      return new Decision(UNAVAILABLE, null);
    }
    try {
      if (!sessions.lockCurrentSession(actor, session)) return new Decision(DENIED, null);
      return reader.read(actor, query).map(facts -> evaluate(query, facts))
          .orElseGet(() -> new Decision(DENIED, null));
    } catch (DataAccessException unavailable) {
      return new Decision(UNAVAILABLE, null);
    }
  }

  static Decision evaluate(Query query, Facts facts) {
    boolean usablePair = RelationshipPrivacy.mayInteractDirect(facts.pair(), true);
    boolean eligible = facts.activeFriendship() || facts.directionalConsent();
    boolean activeGrant = facts.lifecycle() == Lifecycle.ACTIVE;
    boolean matchedGrant = query.grant() != null && query.grant().equals(facts.grant());
    boolean allowed = usablePair && switch (query.purpose()) {
      case DISCOVER -> RelationshipPrivacy.mayDiscover(facts.pair(), facts.discoverable());
      case GROUP_INVITE, GROUP_ACCEPT -> eligible
          && RelationshipPrivacy.mayDiscover(facts.pair(), facts.discoverable());
      case OPEN -> eligible && facts.openPermit() && facts.metadataVisible();
      case SEND_NEW -> eligible && activeGrant && matchedGrant;
      case METADATA -> facts.metadataVisible();
      case HISTORY -> facts.historyVisible();
      case REQUESTED_SCOPE -> facts.requestedScopeVisible();
      case ORIGINAL_OPERATION -> matchedGrant && facts.originalOperationVisible();
      case RETIRED_REPLAY -> matchedGrant && facts.lifecycle() == Lifecycle.RETIRED
          && facts.requestedScopeVisible() && facts.originalOperationVisible() && facts.retiredReplay();
    };
    return new Decision(allowed ? ALLOWED : DENIED, facts.policyRevision());
  }

  /**
   * Reads current facts on the same DataSource and transaction after the pair and Auth fences.
   * Empty means known absence. On UNAVAILABLE the caller must abort the transaction and
   * suppress the response payload. Storage failure must throw DataAccessException. Consent must
   * apply to the actor-to-peer direction. Original disclosure must bind the exact committed
   * operation to this actor, pair and grant, using server-side data, never request assertions.
   * For cross-pair replay the caller must also evaluate the current requested pair separately.
   */
  @FunctionalInterface
  public interface Reader {
    Optional<Facts> read(UUID actor, Query query);
  }

  public record Facts(
      RelationshipPrivacy.CurrentPair pair, boolean discoverable, boolean activeFriendship,
      boolean directionalConsent, GrantKey grant, Lifecycle lifecycle, boolean openPermit,
      boolean metadataVisible, boolean historyVisible, boolean requestedScopeVisible,
      boolean originalOperationVisible, boolean retiredReplay, long policyRevision) {
    public Facts {
      Objects.requireNonNull(pair);
      if ((grant == null) != (lifecycle == null) || policyRevision < 0) {
        throw new IllegalArgumentException("Inconsistent relationship projection");
      }
    }
  }
}
