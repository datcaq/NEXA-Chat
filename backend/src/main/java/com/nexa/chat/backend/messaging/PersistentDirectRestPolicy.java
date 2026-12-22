package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectMessagingService.Failure.*;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose.*;

import com.nexa.chat.backend.messaging.DirectMessageStore.SequenceInterval;
import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import com.nexa.chat.backend.messaging.DirectRestOperations.Metadata;
import com.nexa.chat.backend.messaging.DirectRestOperations.Policy;
import com.nexa.chat.backend.messaging.DirectRestOperations.VisibleHistory;
import com.nexa.chat.backend.privacy.AtomicOriginalDisclosure;
import com.nexa.chat.backend.privacy.FencedRelationshipAuthority;
import com.nexa.chat.backend.privacy.PostgresDirectAdmission;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.RelationshipAuthority;
import com.nexa.chat.backend.privacy.PostgresRelationshipReader;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import com.nexa.chat.backend.privacy.RelationshipAuthority.*;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Adapts the approved owner components under the locks held by DIRECT R1. */
final class PersistentDirectRestPolicy implements Policy {
  private final TransactionSessionFence sessions;
  private final JdbcTemplate jdbc;
  private final DirectMessageStore store;
  private final PostgresRelationshipReader reader;
  private final RelationshipAuthority authority;
  private final PostgresDirectAdmission finalAdmission;
  private final PostgresRelationshipWriter writer;
  private final AtomicOriginalDisclosure disclosure;
  private final PostgresHistoryVisibility history;

  PersistentDirectRestPolicy(JdbcTemplate jdbc, PlatformTransactionManager transactions,
                             TransactionSessionFence sessions) {
    this(jdbc, sessions, new PostgresRelationshipReader(jdbc),
        new FencedRelationshipAuthority(jdbc.getDataSource(), sessions, new PostgresRelationshipReader(jdbc)),
        new PostgresRelationshipWriter(jdbc, transactions, sessions), new AtomicOriginalDisclosure(jdbc, transactions, sessions),
        new PostgresHistoryVisibility(jdbc, transactions, sessions), new PostgresDirectAdmission(jdbc, transactions, sessions));
  }

  PersistentDirectRestPolicy(JdbcTemplate jdbc, TransactionSessionFence sessions, PostgresRelationshipReader reader,
                             RelationshipAuthority authority, PostgresRelationshipWriter writer,
                             AtomicOriginalDisclosure disclosure, PostgresHistoryVisibility history,
                             PostgresDirectAdmission finalAdmission) {
    this.sessions = sessions;
    this.jdbc = jdbc;
    this.store = new DirectMessageStore(jdbc);
    this.reader = reader;
    this.authority = authority;
    this.writer = writer;
    this.disclosure = disclosure;
    this.history = history;
    this.finalAdmission = finalAdmission;
  }

  @Override
  public UUID authenticate(Caller caller) {
    return verified(caller).userId();
  }

  @Override
  public void requireCurrentSession(Caller caller, UUID account) {
    var actor = verified(caller);
    if (!actor.userId().equals(account) || !actor.withinTokenLifetime()
        || !ownerCall(() -> sessions.lockCurrentSession(account, actor.sessionId()))) {
      throw new Rejected(UNAUTHENTICATED);
    }
  }

  @Override
  public void lockAccounts(Collection<AccountPair> pairs) {
    // Prelock every present row in owner order. Individual reads conceal missing accounts.
    ownerCall(() -> reader.lockAccounts(pairs));
  }

  @Override
  public boolean mayOpen(Caller caller, UUID account, AccountPair pair) {
    return allowed(caller, new Query(pair, OPEN, null, null));
  }

  @Override
  public boolean mayDisclose(Caller caller, UUID account, AccountPair pair) {
    return allowed(caller, new Query(pair, METADATA, null, null));
  }

  @Override
  public Admission admission(Caller caller, UUID account, AccountPair pair, UUID binding) {
    return activeGrant(caller, pair).filter(grant -> grant.id().equals(binding))
        .filter(grant -> maySend(caller, pair, grant)).isPresent() ? Admission.ACTIVE : Admission.DENIED;
  }

  GrantKey requireActiveGrant(Caller caller, AccountPair pair, UUID binding) {
    return activeGrant(caller, pair).filter(grant -> grant.id().equals(binding))
        .filter(grant -> maySend(caller, pair, grant)).orElseThrow(() -> new Rejected(DENIED));
  }

  boolean maySend(Caller caller, AccountPair pair, GrantKey grant) {
    return allowed(caller, new Query(pair, SEND_NEW, grant, null));
  }

  @Override
  public boolean mayDiscloseRequested(Caller caller, UUID account, AccountPair pair, Send request) {
    return allowed(caller, new Query(pair, REQUESTED_SCOPE, null, null));
  }

  @Override
  public boolean mayDiscloseOriginal(Caller caller, UUID account, AccountPair pair, Message original,
                                     UUID binding) {
    return originalGrant(caller, pair, original, binding).isPresent();
  }

  Optional<GrantKey> originalGrant(Caller caller, AccountPair pair, Message original, UUID binding) {
    return activeGrant(caller, pair).filter(grant -> grant.id().equals(binding))
        .filter(grant -> allowed(caller, new Query(pair, ORIGINAL_OPERATION, grant, original.id())));
  }

  PostgresDirectAdmission.RestVerdict admit(Caller caller, Send operation, SendProof proof) {
    var outcome = switch (proof.kind()) {
      case CREATED -> PostgresDirectAdmission.Outcome.CREATED;
      case REPLAYED -> PostgresDirectAdmission.Outcome.REPLAYED;
      case CONFLICT -> PostgresDirectAdmission.Outcome.CONFLICT;
    };
    return finalAdmission.admitRest(verified(caller), outcome, proof.evidence(), operation.text(),operation.attachments());
  }

  @Override
  public boolean mayReplayRetired(Caller caller, UUID account, AccountPair pair, Message original, UUID binding) {
    return false;
  }

  Message create(Caller caller, AccountPair pair, Send request, GrantKey grant, Supplier<Message> insert) {
    try {
      return ownerCall(() -> disclosure.create(verified(caller), pair, request.conversationId(), grant,
          request.clientMessageId(), insert));
    } catch (AtomicOriginalDisclosure.Denied denied) {
      throw new Rejected(DENIED);
    }
  }

  @Override
  public Optional<UUID> issueForOpen(DirectVerifiedPrincipal actor, AccountPair pair, UUID conversation) {
    return ownerCall(() -> writer.issueForOpen(pair, actor.userId(), actor.sessionId())).map(GrantKey::id);
  }

  @Override
  public Optional<Metadata> metadata(DirectVerifiedPrincipal actor, AccountPair pair, UUID conversation) {
    if (!mayDisclose(actor, actor.userId(), pair)) return Optional.empty();
    return activeGrant(actor, pair).flatMap(grant -> store.directRow(conversation)
        .filter(row -> row.pair().equals(pair))
        .flatMap(row -> {
          UUID peer = pair.low().equals(actor.userId()) ? pair.high() : pair.low();
          // Same account as Contacts. Never substitute phone, bio or the owner's private avatar.
          return jdbc.query("""
              select nullif(btrim(display_name),'') from nexa_auth_candidate.accounts
              where user_id=? and enabled
              """, (rs, n) -> {
                String name = rs.getString(1);
                if (name != null && (name.isBlank() || name.codePointCount(0, name.length()) > 120)) name = null;
                return new Metadata(grant.id(), name, row.createdAt(),
                    com.nexa.chat.backend.privacy.PeerAvatar.optedIn()
                        ? com.nexa.chat.backend.privacy.PeerAvatar.reference(jdbc,actor.userId(),grant.id()) : null);
              }, peer).stream().findFirst();
        }));
  }

  @Override
  public Optional<VisibleHistory> history(DirectVerifiedPrincipal actor, AccountPair pair, UUID conversation,
                                          long watermark) {
    return ownerCall(() -> history.read(verified(actor), pair, conversation, watermark))
        .map(value -> new VisibleHistory(value.revision(), value.intervals().stream()
            .map(interval -> new SequenceInterval(interval.first(), interval.last())).toList()));
  }

  private Optional<GrantKey> activeGrant(Caller caller, AccountPair pair) {
    return ownerCall(() -> reader.read(verified(caller).userId(), new Query(pair, METADATA, null, null)))
        .filter(facts -> facts.lifecycle() == Lifecycle.ACTIVE).map(FencedRelationshipAuthority.Facts::grant);
  }

  private boolean allowed(Caller caller, Query query) {
    return switch (authority.decide(verified(caller), query).verdict()) {
      case ALLOWED -> true;
      case DENIED -> false;
      case UNAVAILABLE -> throw new Rejected(AUTHORITY_UNAVAILABLE);
    };
  }

  private static CombinedDirectBackend.VerifiedCaller verified(Caller caller) {
    if (caller instanceof DirectVerifiedPrincipal principal) return principal.ownerCaller();
    throw new Rejected(UNAUTHENTICATED);
  }

  private static <T> T ownerCall(Supplier<T> work) {
    try {
      return work.get();
    } catch (DataAccessException unavailable) {
      throw new Rejected(AUTHORITY_UNAVAILABLE);
    }
  }

  PostgresDirectAdmission.RestVerdict admitChangedReply(Caller actor,DirectMessagingService.SendProof proof,
      String text,UUID target) {
    return finalAdmission.admitReplyConflict(verified(actor),proof.evidence(),text,target);
  }
}
