package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Query;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** TV3 evidence provider for TV2 response admission. It returns a decision and no message payload. */
public final class PostgresDirectAdmission {
  public enum Outcome { CREATED, REPLAYED, CONFLICT }
  public enum RestVerdict { ALLOWED, DENIED, UNAUTHENTICATED, UNAVAILABLE }

  public record Evidence(AccountPair requestedPair, AccountPair originalPair, UUID requestedConversation,
                         UUID originalConversation, UUID message, UUID clientKey, UUID requestedBinding,
                         GrantKey originalGrant, GrantKey requestedGrant) {
    /** UUID-only wire evidence resolves the same immutable grant's generation under C5. */
    public Evidence(AccountPair requestedPair, AccountPair originalPair, UUID requestedConversation,
                    UUID originalConversation, UUID message, UUID clientKey, UUID requestedBinding,
                    GrantKey originalGrant) {
      this(requestedPair, originalPair, requestedConversation, originalConversation, message, clientKey,
          requestedBinding, originalGrant, null);
    }

    public Evidence {
      Objects.requireNonNull(requestedPair);
      Objects.requireNonNull(originalPair);
      Objects.requireNonNull(requestedConversation);
      Objects.requireNonNull(originalConversation);
      Objects.requireNonNull(message);
      Objects.requireNonNull(clientKey);
      Objects.requireNonNull(originalGrant);
    }
  }

  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;
  private final RelationshipPairFence fence;
  private final PostgresRelationshipReader reader;
  private final TransactionSessionFence sessions;
  private final FencedRelationshipAuthority authority;

  public PostgresDirectAdmission(JdbcTemplate jdbc, PlatformTransactionManager manager,
                                 TransactionSessionFence sessions) {
    this.jdbc = Objects.requireNonNull(jdbc);
    this.sessions = Objects.requireNonNull(sessions);
    transaction = new TransactionTemplate(manager);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    fence = new RelationshipPairFence(jdbc);
    reader = new PostgresRelationshipReader(jdbc);
    authority = new FencedRelationshipAuthority(jdbc.getDataSource(), sessions, reader);
  }

  public Verdict admit(VerifiedCaller caller, Outcome outcome, Evidence evidence, String requestedText) {
    if (caller == null) return Verdict.DENIED;
    return admit(caller.userId(), caller.sessionId(), outcome, evidence, requestedText);
  }

  Verdict admit(UUID actor, UUID session, Outcome outcome, Evidence evidence, String requestedText) {
    return switch (decide(actor, session, outcome, evidence, requestedText, List.of(), null, () -> true)) {
      case ALLOWED -> Verdict.ALLOWED;
      case DENIED, UNAUTHENTICATED -> Verdict.DENIED;
      case UNAVAILABLE -> Verdict.UNAVAILABLE;
    };
  }

  public RestVerdict admitRest(VerifiedCaller caller, Outcome outcome, Evidence evidence, String requestedText) {
    return admitRest(caller,outcome,evidence,requestedText,List.of());
  }

  public RestVerdict admitRest(VerifiedCaller caller, Outcome outcome, Evidence evidence, String requestedText,
                              List<UUID> attachments) {
    if (caller == null) return RestVerdict.UNAUTHENTICATED;
    return decide(caller.userId(), caller.sessionId(), outcome, evidence, requestedText,
        List.copyOf(attachments),null,caller::withinTokenLifetime);
  }

  public RestVerdict admitReplyConflict(VerifiedCaller caller,Evidence evidence,String text,UUID target) {
    return decide(caller.userId(),caller.sessionId(),Outcome.CONFLICT,evidence,text,List.of(),
        Objects.requireNonNull(target),caller::withinTokenLifetime);
  }

  private RestVerdict decide(UUID actor, UUID session, Outcome outcome, Evidence evidence, String requestedText,
                             List<UUID> attachments, UUID changedTarget, java.util.function.BooleanSupplier tokenCurrent) {
    Objects.requireNonNull(outcome);
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Response admission requires a completed storage transaction");
    }
    if (evidence.requestedBinding() == null) return RestVerdict.DENIED;
    var pairs = List.of(evidence.requestedPair(), evidence.originalPair());
    if (pairs.stream().anyMatch(pair -> !actor.equals(pair.low()) && !actor.equals(pair.high()))) {
      return RestVerdict.DENIED;
    }
    try {
      return transaction.execute(status -> {
        jdbc.execute("set local lock_timeout = '8s'");
        fence.lock(pairs);
        fence.lockClientKey(actor, evidence.clientKey());
        if (!tokenCurrent.getAsBoolean() || !sessions.lockCurrentSession(actor, session)) {
          return RestVerdict.UNAUTHENTICATED;
        }
        if (!reader.lockAccounts(pairs)) return RestVerdict.DENIED;
        GrantKey requestedGrant = outcome == Outcome.CONFLICT ? requestedGrant(actor, evidence) : null;
        requireAvailableAndAllowed(actor, session, new Query(evidence.requestedPair(),
            Purpose.REQUESTED_SCOPE, requestedGrant, null));
        requireAvailableAndAllowed(actor, session, new Query(evidence.originalPair(),
            Purpose.ORIGINAL_OPERATION, evidence.originalGrant(), evidence.message()));
        if (changedTarget!=null) {
          if (!exactOperation(actor,Outcome.REPLAYED,evidence,requestedText,attachments)) return RestVerdict.DENIED;
          return jdbc.queryForList("select parent from public.candidate_direct_reply where child=? and parent<>?",
              UUID.class,evidence.message(),changedTarget).size()==1 ? RestVerdict.ALLOWED : RestVerdict.DENIED;
        }
        return exactOperation(actor, outcome, evidence, requestedText,attachments) ? RestVerdict.ALLOWED : RestVerdict.DENIED;
      });
    } catch (Concealed denied) {
      return RestVerdict.DENIED;
    } catch (DataAccessException | TransactionException unavailable) {
      return RestVerdict.UNAVAILABLE;
    }
  }

  private GrantKey requestedGrant(UUID actor, Evidence evidence) {
    GrantKey supplied = evidence.requestedGrant();
    if (supplied == null) {
      return reader.findCurrentGrant(actor, evidence.requestedPair(), evidence.requestedBinding())
          .orElseThrow(Concealed::new);
    }
    if (!supplied.id().equals(evidence.requestedBinding())) throw new Concealed();
    return supplied;
  }

  private void requireAvailableAndAllowed(UUID actor, UUID session, Query query) {
    Verdict verdict = authority.decide(actor, session, query).verdict();
    if (verdict == Verdict.UNAVAILABLE) {
      throw new DataAccessResourceFailureException("DIRECT admission authority unavailable");
    }
    if (verdict != Verdict.ALLOWED) throw new Concealed();
  }

  private boolean exactOperation(UUID actor, Outcome outcome, Evidence evidence, String requestedText,List<UUID> attachments) {
    var requested = evidence.requestedPair();
    var original = evidence.originalPair();
    return Boolean.TRUE.equals(jdbc.query("""
        SELECT (m.conversation_id=requested.conversation_id AND m.authority_binding=?
                    AND m.payload IS NOT DISTINCT FROM ?
                   AND coalesce((select string_agg(entry->>'attachmentId',',' order by pos)
                       from jsonb_array_elements(nullif(to_jsonb(m)->'media_items','null'::jsonb))
                       with ordinality as a(entry,pos)),'')=?) AS exact
          FROM public.direct_text_messages m
          JOIN public.direct_pairs committed ON committed.conversation_id=m.conversation_id
          JOIN public.direct_pairs requested ON requested.conversation_id=?
         WHERE requested.account_low=? AND requested.account_high=?
           AND m.id=? AND m.sender_id=? AND m.client_message_id=? AND m.authority_binding=?
           AND m.conversation_id=? AND committed.account_low=? AND committed.account_high=?
        """, (row, index) -> outcome == Outcome.CONFLICT ? !row.getBoolean("exact") : row.getBoolean("exact"),
        evidence.requestedBinding(), attachments.isEmpty() ? requestedText : "~"+requestedText,
        attachments.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",")),
        evidence.requestedConversation(), requested.low(), requested.high(),
        evidence.message(), actor, evidence.clientKey(), evidence.originalGrant().id(),
        evidence.originalConversation(), original.low(), original.high()).stream().findFirst().orElse(false));
  }

  private static final class Concealed extends RuntimeException {}
}
