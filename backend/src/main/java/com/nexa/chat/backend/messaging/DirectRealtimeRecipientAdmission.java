package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.RelationshipAuthority;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Query;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Admits only a committed DIRECT message to a particular recipient's current connection. */
@Component
@ConditionalOnExpression("${nexa.privacy.postgres-candidate.enabled:false} and "
    + "(${nexa.messaging.realtime.host-candidate-enabled:false} or ${nexa.messaging.direct-wss.enabled:false})")
public final class DirectRealtimeRecipientAdmission {
  public enum Result { ENQUEUED, DENIED, UNAVAILABLE, NOT_ENQUEUED }

  /** Internal projection. The transport owns Wire R1 serialization. */
  public record Delivery(UUID conversationId, UUID messageId, UUID senderId, long sequence,
                         Instant createdAt, String body, long historyRevision, long watermark,
                         UUID recipientId, UUID sessionId, long generation) {}

  @FunctionalInterface
  public interface RecipientQueue {
    /**
     * Atomically compare account, session and generation with the current connection and offer
     * to its bounded queue. Return false for a stale connection or a full queue. This callback
     * must be nonblocking, must not perform network I/O, and must not retain a rejected event.
     */
    boolean offerIfCurrent(UUID account, UUID session, long generation, Delivery delivery);
  }

  private final JdbcTemplate jdbc;
  private final DirectMessageStore store;
  private final PostgresHistoryVisibility history;
  private final RelationshipAuthority authority;
  private final TransactionTemplate transactions;

  public DirectRealtimeRecipientAdmission(JdbcTemplate jdbc, PostgresHistoryVisibility history,
                                          RelationshipAuthority authority,
                                          PlatformTransactionManager manager) {
    this.jdbc = jdbc;
    this.store = new DirectMessageStore(jdbc);
    this.history = history;
    this.authority = authority;
    this.transactions = new TransactionTemplate(manager);
    this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  /**
   * Invoke after a CREATED storage commit, independent of sender ACK admission. The transport
   * owns dispatch deduplication and must not call this for REPLAYED or CONFLICT outcomes.
   */
  public Result enqueue(VerifiedCaller recipient, long generation, UUID conversation, UUID message,
                        RecipientQueue queue) {
    return admit(recipient, generation, conversation, message, null, null, queue);
  }

  /** A retry or reconciliation can pin a watermark already captured by the host. */
  public Result enqueueAtWatermark(VerifiedCaller recipient, long generation, UUID conversation,
                                   UUID message, long watermark, RecipientQueue queue) {
    return admit(recipient, generation, conversation, message, watermark, null, queue);
  }

  /** Recheck a queued event before its nonblocking handoff to the transport. */
  public Result dispatch(VerifiedCaller recipient, long generation, Delivery queued, RecipientQueue handoff) {
    if (recipient == null || !recipient.userId().equals(queued.recipientId())
        || !recipient.sessionId().equals(queued.sessionId()) || generation != queued.generation()) {
      return Result.DENIED;
    }
    return admit(recipient, generation, queued.conversationId(), queued.messageId(), queued.watermark(),
        queued.historyRevision(), handoff);
  }

  // Invoked inside the TV2 operation's C5 transaction, after its current HISTORY decision.
  void requireCommittedWireDelivery(DirectVerifiedPrincipal actor, DirectMessagingService.Message message) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || !TransactionSynchronizationManager.hasResource(jdbc.getDataSource())) {
      throw DirectRestErrors.AUTHORITY_UNAVAILABLE.failure();
    }
    boolean committedDisclosure = Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(
          select 1 from direct_text_messages m
          join nexa_relationship_candidate.direct_operation_disclosures d
            on d.message_id=m.id and d.grant_id=m.authority_binding
          join conversation_members cm on cm.conversation_id=m.conversation_id
          where m.id=? and m.conversation_id=? and m.server_sequence=? and m.sender_id=?
            and cm.user_id=? and cm.status='ACTIVE' and m.sender_id<>cm.user_id)
        """, Boolean.class, message.id(), message.conversationId(), message.serverSequence(),
        message.senderId(), actor.userId()));
    if (!committedDisclosure) throw DirectRestErrors.NOT_FOUND.failure();
    if (!java.time.Instant.now().isBefore(actor.expiresAt())) throw DirectRestErrors.UNAUTHENTICATED.failure();
  }

  void requireEligibleSocketAccount(UUID account) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || !TransactionSynchronizationManager.hasResource(jdbc.getDataSource())) {
      throw DirectRestErrors.AUTHORITY_UNAVAILABLE.failure();
    }
    boolean eligible = jdbc.query("""
        select eligible from nexa_relationship_candidate.account_eligibility where user_id=? for share
        """, (row, index) -> row.getBoolean(1), account).stream().findFirst().orElse(false);
    if (!eligible) throw DirectRestErrors.UNAUTHENTICATED.failure();
  }

  private Result admit(VerifiedCaller recipient, long generation, UUID conversation, UUID message,
                       Long fixedWatermark, Long expectedRevision, RecipientQueue handoff) {
    if (recipient == null || !recipient.withinTokenLifetime() || generation < 0
        || (fixedWatermark != null && fixedWatermark < 0)
        || TransactionSynchronizationManager.isActualTransactionActive()) {
      return Result.DENIED;
    }
    try {
      return transactions.execute(status -> {
        jdbc.execute("set local lock_timeout = '8s'");
        var pair = store.findPair(conversation).filter(value -> value.contains(recipient.userId()));
        if (pair.isEmpty()) return Result.DENIED;
        // History admission holds the canonical pair, current session and account fences until
        // transaction end. The bounded in-memory offer is the last action under those fences.
        store.lockAuthority(pair.get());
        long committed = store.watermark(conversation);
        long watermark = fixedWatermark == null ? committed : fixedWatermark;
        if (watermark > committed) return Result.DENIED;
        var visible = history.read(recipient, pair.get(), conversation, watermark);
        if (visible.isEmpty() || visible.get().intervals().isEmpty()) return Result.DENIED;
        var historySnapshot = visible.get();
        if (expectedRevision != null && expectedRevision != historySnapshot.revision()) return Result.DENIED;
        var relationship = authority.decide(recipient,
            new Query(pair.get(), RelationshipAuthority.Purpose.OPEN, null, null)).verdict();
        if (relationship == RelationshipAuthority.Verdict.UNAVAILABLE) return Result.UNAVAILABLE;
        if (relationship != RelationshipAuthority.Verdict.ALLOWED) return Result.DENIED;
        var sender = pair.get().low().equals(recipient.userId()) ? pair.get().high() : pair.get().low();
        var delivery = jdbc.query("""
            select m.sender_id, m.server_sequence, m.created_at,
              case when to_jsonb(m)->>'media_items' is null then m.payload else substring(m.payload from 2) end
              from direct_text_messages m
              join nexa_relationship_candidate.direct_operation_disclosures d
                on d.message_id=m.id and d.grant_id=m.authority_binding
              join conversation_members cm on cm.conversation_id=m.conversation_id
              where m.conversation_id=? and m.id=? and m.server_sequence<=?
                and cm.user_id=? and cm.status='ACTIVE'
                and m.sender_id=?
            """, (row, index) -> new Delivery(conversation, message, row.getObject(1, UUID.class),
                row.getLong(2), row.getObject(3, OffsetDateTime.class).toInstant(), row.getString(4),
                historySnapshot.revision(), watermark, recipient.userId(), recipient.sessionId(), generation),
                conversation, message, watermark, recipient.userId(), sender).stream().findFirst();
        if (delivery.isEmpty() || !recipient.withinTokenLifetime() || historySnapshot.intervals().stream()
            .noneMatch(interval -> interval.first() <= delivery.get().sequence()
                && interval.last() >= delivery.get().sequence())) return Result.DENIED;
        return handoff.offerIfCurrent(recipient.userId(), recipient.sessionId(), generation, delivery.get())
            ? Result.ENQUEUED : Result.NOT_ENQUEUED;
      });
    } catch (DataAccessException | TransactionException unavailable) {
      return Result.UNAVAILABLE;
    }
  }
}
