package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.messaging.DirectMessagingService.Message;
import com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Query;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Candidate boundary for the CREATED branch, before final post-commit response admission. */
public final class AtomicOriginalDisclosure {
  public static final class Denied extends RuntimeException {
    private Denied() {
      super("Fresh operation disclosure denied");
    }
  }

  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;
  private final FencedRelationshipAuthority authority;
  private final RelationshipPairFence fence;

  public AtomicOriginalDisclosure(JdbcTemplate jdbc, PlatformTransactionManager transactions,
                                  TransactionSessionFence sessions) {
    this.jdbc = Objects.requireNonNull(jdbc);
    this.fence = new RelationshipPairFence(jdbc);
    this.transaction = new TransactionTemplate(transactions);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    this.authority = new FencedRelationshipAuthority(jdbc.getDataSource(), sessions,
        new PostgresRelationshipReader(jdbc));
  }

  /**
   * The DIRECT owner calls this only after locking the canonical pairs and sender-wide client key
   * and resolving CREATED. The callback allocates a sequence and inserts the actual message.
   * Any binding or persistence failure marks the entire caller transaction for rollback.
   */
  public Message create(VerifiedCaller caller, AccountPair pair, UUID conversation,
                        GrantKey grant, UUID clientKey, Supplier<Message> insert) {
    Objects.requireNonNull(caller);
    return create(caller.userId(), caller.sessionId(), pair, conversation, grant, clientKey, insert);
  }

  Message create(UUID actor, UUID session, AccountPair pair, UUID conversation,
                 GrantKey grant, UUID clientKey, Supplier<Message> insert) {
    return transaction.execute(status -> {
      fence.lock(List.of(pair));
      fence.lockClientKey(actor, clientKey);
      var send = authority.decide(actor, session, new Query(pair, Purpose.SEND_NEW, grant, null));
      require(send.verdict());
      require(authority.decide(actor, session, new Query(pair, Purpose.REQUESTED_SCOPE, null, null)).verdict());
      boolean low = pair.low().equals(actor);
      if (!Boolean.TRUE.equals(jdbc.queryForObject("""
          SELECT EXISTS (
            SELECT 1 FROM nexa_relationship_candidate.relationship_pairs p
              JOIN nexa_relationship_candidate.direct_disclosure_policies d ON d.pair_id=p.id
              JOIN nexa_relationship_candidate.direct_authority_grants g ON g.pair_id=p.id
              JOIN public.direct_pairs c USING (account_low,account_high)
             WHERE p.account_low=? AND p.account_high=? AND c.conversation_id=?
               AND d.actor_is_low=? AND d.fresh_original_permit
               AND g.actor_is_low=d.actor_is_low AND g.conversation_id=c.conversation_id
               AND g.id=? AND g.generation=? AND g.lifecycle='ACTIVE')
          """, Boolean.class, pair.low(), pair.high(), conversation, low, grant.id(), grant.generation()))) {
        throw new Denied();
      }
      Message inserted = Objects.requireNonNull(insert.get());
      if (!actor.equals(inserted.senderId()) || !clientKey.equals(inserted.clientMessageId())
          || !conversation.equals(inserted.conversationId())) throw new Denied();
      return jdbc.query("""
          WITH saved AS (
            INSERT INTO nexa_relationship_candidate.direct_operation_disclosures
                (message_id,grant_id,original_visible,authorized_revision)
            SELECT m.id,g.id,true,?
              FROM public.direct_text_messages m
              JOIN nexa_relationship_candidate.direct_authority_grants g
                ON g.id=m.authority_binding AND g.conversation_id=m.conversation_id
             WHERE m.id=? AND m.sender_id=? AND m.conversation_id=? AND m.client_message_id=?
               AND m.server_sequence=? AND g.id=? AND g.generation=? AND g.lifecycle='ACTIVE'
               AND m.xmin::text::bigint=mod(pg_current_xact_id()::text::numeric,4294967296)
            RETURNING message_id
          )
          SELECT m.id,m.conversation_id,m.sender_id,m.client_message_id,m.payload,m.created_at,m.server_sequence
            FROM saved JOIN public.direct_text_messages m ON m.id=saved.message_id
          """, (row, index) -> new Message(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
              row.getObject(3, UUID.class), row.getObject(4, UUID.class), row.getString(5),
              row.getObject(6, OffsetDateTime.class).toInstant(), row.getLong(7)),
          send.policyRevision(), inserted.id(), actor, conversation, clientKey,
          inserted.serverSequence(), grant.id(), grant.generation()).stream().findFirst().orElseThrow(Denied::new);
    });
  }

  private static void require(Verdict verdict) {
    if (verdict == Verdict.UNAVAILABLE) {
      throw new DataAccessResourceFailureException("Original-operation authority unavailable");
    }
    if (verdict != Verdict.ALLOWED) throw new Denied();
  }
}
