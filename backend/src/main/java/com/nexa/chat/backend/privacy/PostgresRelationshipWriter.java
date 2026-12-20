package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Query;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Internal writers for the disposable relationship schema. No endpoint registers this candidate. */
public final class PostgresRelationshipWriter {
  private static final String SCHEMA = "nexa_relationship_candidate.";
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;
  private final RelationshipPairFence fences;
  private final FencedRelationshipAuthority authority;

  public PostgresRelationshipWriter(
      JdbcTemplate jdbc, PlatformTransactionManager transactions, TransactionSessionFence sessions) {
    this(jdbc,transactions,sessions,new PostgresRelationshipReader(jdbc));
  }

  PostgresRelationshipWriter(JdbcTemplate jdbc, PlatformTransactionManager transactions,
      TransactionSessionFence sessions,PostgresRelationshipReader reader) {
    this.jdbc = Objects.requireNonNull(jdbc);
    transaction = new TransactionTemplate(transactions);
    fences = new RelationshipPairFence(jdbc);
    authority = new FencedRelationshipAuthority(
        Objects.requireNonNull(jdbc.getDataSource()), sessions, reader);
  }

  /** Accepts only an existing pending request for this pair, by its recipient. */
  public boolean acceptFriendRequest(AccountPair pair, UUID recipient, UUID request) {
    boolean low = isLow(pair, recipient);
    return fenced(List.of(pair), () -> {
      var id = findPair(pair);
      if (id.isEmpty() || !RelationshipAccountFence.lockForRead(jdbc, pair)
          || !eligibleUnblocked(id.get())) return false;
      int accepted = jdbc.update("""
          UPDATE nexa_relationship_candidate.friend_requests
             SET status='ACCEPTED', resolved_at=statement_timestamp()
           WHERE id=? AND pair_id=? AND requester_is_low<>? AND status='PENDING'
          """, request, id.get(), low);
      if (accepted == 0) return false;
      jdbc.update("""
          INSERT INTO nexa_relationship_candidate.friendships(pair_id,active) VALUES (?,true)
          ON CONFLICT (pair_id) DO UPDATE SET active=true
          """, id.get());
      if (consentInstalled()) applyFriendship(id.get(), request, false);
      revise(id.get());
      return true;
    });
  }

  private boolean consentInstalled() {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select to_regprocedure('nexa_relationship_candidate.apply_friendship_consent(uuid,uuid,boolean)') is not null",
        Boolean.class));
  }

  private String applyFriendship(UUID id, UUID request, boolean preview) {
    return jdbc.queryForObject("select nexa_relationship_candidate.apply_friendship_consent(?,?,?)",
        String.class, id, request, preview);
  }

  // Offline per-pair repair. Never grant on ambiguous lineage or when a grant already existed.
  public String reconcileFriendship(AccountPair pair, boolean preview) {
    return fenced(List.of(pair), () -> {
      var id = findPair(pair);
      if (id.isEmpty() || !RelationshipAccountFence.lockForRead(jdbc, pair)
          || !eligibleUnblocked(id.get()) || !consentInstalled()) return "INELIGIBLE";
      var requests = jdbc.query("""
          SELECT id FROM nexa_relationship_candidate.friend_requests r
          WHERE pair_id=? AND status='ACCEPTED' AND NOT EXISTS (
            SELECT FROM nexa_relationship_candidate.direct_authority_grants g WHERE g.pair_id=r.pair_id)
          """, (rs,n) -> rs.getObject(1,UUID.class), id.get());
      if (requests.size()!=1) return "AMBIGUOUS";
      String result=applyFriendship(id.get(), requests.get(0), preview);
      if ("APPLIED".equals(result)) revise(id.get());
      return result;
    });
  }

  public void unfriend(AccountPair pair) {
    fenced(List.of(pair), () -> findPair(pair).ifPresent(id -> {
      if (jdbc.update("""
          UPDATE nexa_relationship_candidate.friendships SET active=false WHERE pair_id=? AND active
          """, id) != 0) reviseAndRetire(id);
    }));
  }

  public void grantConsent(AccountPair pair, UUID actor) {
    directionChange(pair, actor, DirectionFact.CONSENT, true);
  }

  public void revokeConsent(AccountPair pair, UUID actor) {
    directionChange(pair, actor, DirectionFact.CONSENT, false);
  }

  /** Caller must hold this C5 fence before locking the authenticated account/session. */
  public void lockPair(AccountPair pair) {
    fences.lock(List.of(pair));
  }

  public record DirectBlocked(UUID conversationId) {}

  public void block(AccountPair pair, UUID actor) {
    directionChange(pair, actor, DirectionFact.BLOCK, true);
  }

  public void unblock(AccountPair pair, UUID actor) {
    directionChange(pair, actor, DirectionFact.BLOCK, false);
  }

  /** Explicit first policy enrollment. The owner supplies the initial eligibility decision. */
  public boolean registerAccountEligibility(UUID account, boolean eligible) {
    return fenced(List.of(), () -> jdbc.update("""
        INSERT INTO nexa_relationship_candidate.account_eligibility(user_id,eligible)
        VALUES (?,?) ON CONFLICT (user_id) DO NOTHING
        """, account, eligible) == 1);
  }

  /** Account-only authority writer. Acquire all affected account rows in PostgreSQL UUID order. */
  public void setAccountEligibility(Map<UUID, Boolean> changes) {
    var snapshot = Map.copyOf(changes);
    fenced(List.of(), () -> RelationshipAccountFence.write(jdbc, snapshot));
  }

  /** A restriction covers the entire account. Permitting a pair lifts only its local override. */
  public void setPairEligibility(Collection<AccountPair> affected, UUID account, boolean eligible) {
    var pairs = List.copyOf(affected);
    pairs.forEach(pair -> isLow(pair, account));
    fenced(pairs, () -> {
      // Pair enrollment may take an Auth FK lock. Finish it before taking any eligibility row.
      var targetIds = pairs.stream().distinct().collect(Collectors.toMap(
          pair -> pair, this::ensurePair));
      if (!eligible) RelationshipAccountFence.write(jdbc, Map.of(account, false));
      targetIds.forEach((pair, id) -> updatePairEligibility(id, pair.low().equals(account), eligible));
    });
  }

  private void updatePairEligibility(UUID id, boolean low, boolean eligible) {
    String column = low ? "low_eligible" : "high_eligible";
    if (jdbc.update("""
        UPDATE nexa_relationship_candidate.relationship_pairs SET %s=?
         WHERE id=? AND %s IS DISTINCT FROM ?
        """.formatted(column, column), eligible, id, eligible) != 0) {
      reviseActorsWithHistory(id);
      reviseAndRetire(id);
    }
  }

  public record Disclosure(
      boolean openPermit, boolean metadataVisible, boolean historyVisible, boolean requestedScopeVisible) {}

  public void setDisclosure(AccountPair pair, UUID actor, Disclosure facts) {
    boolean low = isLow(pair, actor);
    fenced(List.of(pair), () -> {
      UUID id = ensurePair(pair);
      int count = jdbc.update("""
          INSERT INTO nexa_relationship_candidate.direct_disclosure_policies AS p
            (pair_id,actor_is_low,open_permit,metadata_visible,history_visible,requested_scope_visible,
             metadata_revision,history_revision)
          VALUES (?,?,?,?,?,?,1,1)
          ON CONFLICT (pair_id,actor_is_low) DO UPDATE
             SET open_permit=excluded.open_permit,
                 metadata_revision=p.metadata_revision + (p.metadata_visible<>excluded.metadata_visible)::int,
                 history_revision=p.history_revision + (p.history_visible<>excluded.history_visible)::int,
                 metadata_visible=excluded.metadata_visible, history_visible=excluded.history_visible,
                 requested_scope_visible=excluded.requested_scope_visible
           WHERE (p.open_permit,p.metadata_visible,p.history_visible,p.requested_scope_visible) IS DISTINCT FROM
             (excluded.open_permit,excluded.metadata_visible,excluded.history_visible,excluded.requested_scope_visible)
          """, id, low, facts.openPermit(), facts.metadataVisible(), facts.historyVisible(),
          facts.requestedScopeVisible());
      if (count != 0) revise(id);
    });
  }

  /** Sets the separate policy fact for binding newly inserted operations. Defaults to denial. */
  public boolean setFreshOriginalPermission(AccountPair pair, UUID actor, boolean permitted) {
    boolean low = isLow(pair, actor);
    return fenced(List.of(pair), () -> {
      var id = findPair(pair);
      if (id.isEmpty()) return false;
      int changed = jdbc.update("""
          UPDATE nexa_relationship_candidate.direct_disclosure_policies SET fresh_original_permit=?
           WHERE pair_id=? AND actor_is_low=? AND fresh_original_permit IS DISTINCT FROM ?
          """, permitted, id.get(), low, permitted);
      if (changed != 0) revise(id.get());
      return changed != 0;
    });
  }

  /** Revokes disclosure on the exact stored message. Only atomic creation can write a positive fact. */
  public boolean revokeOriginalDisclosure(AccountPair pair, UUID actor, UUID message, GrantKey grant) {
    boolean low = isLow(pair, actor);
    return fenced(List.of(pair), () -> {
      var id = findPair(pair);
      if (id.isEmpty()) return false;
      int count = jdbc.update("""
          UPDATE nexa_relationship_candidate.direct_operation_disclosures o
             SET original_visible=false,retired_replay=false
            FROM nexa_relationship_candidate.direct_authority_grants g
            JOIN public.direct_text_messages m ON m.sender_id=?
              AND m.conversation_id=g.conversation_id AND m.authority_binding=g.id
           WHERE o.message_id=m.id AND o.grant_id=g.id AND o.original_visible
             AND g.pair_id=? AND g.actor_is_low=? AND g.id=? AND g.generation=? AND m.id=?
          """, actor, id.get(), low, grant.id(), grant.generation(), message);
      if (count != 0) revise(id.get());
      return count != 0;
    });
  }

  /**
   * Participate in the caller's open transaction. The canonical conversation must already exist
   * (including a row just created by that transaction). Never issue from list, history or send.
   */
  public Optional<GrantKey> issueForOpen(AccountPair pair, UUID actor, UUID session) {
    boolean low = isLow(pair, actor);
    return fenced(List.of(pair), () -> {
      var decision = authority.decide(actor, session, new Query(pair, Purpose.OPEN, null, null));
      if (decision.verdict() == Verdict.UNAVAILABLE) {
        throw new DataAccessResourceFailureException("Relationship authority unavailable");
      }
      if (decision.verdict() != Verdict.ALLOWED) return Optional.empty();

      var id = findPair(pair).orElseThrow();
      jdbc.update("""
          UPDATE nexa_relationship_candidate.direct_authority_grants g
             SET lifecycle='RETIRED', retired_at=greatest(g.issued_at,statement_timestamp())
            FROM nexa_relationship_candidate.account_eligibility l,
                 nexa_relationship_candidate.account_eligibility h
           WHERE g.pair_id=? AND g.actor_is_low=? AND g.lifecycle='ACTIVE'
             AND l.user_id=? AND h.user_id=?
             AND (g.low_eligibility_revision<>l.revision OR g.high_eligibility_revision<>h.revision)
          """, id, low, pair.low(), pair.high());
      Optional<GrantKey> active = jdbc.query("""
          SELECT id,generation FROM nexa_relationship_candidate.direct_authority_grants
           WHERE pair_id=? AND actor_is_low=? AND lifecycle='ACTIVE'
          """, (row, index) -> new GrantKey(row.getObject(1, UUID.class), row.getLong(2)), id, low)
          .stream().findFirst();
      if (active.isPresent()) return active;

      var conversation = jdbc.query("""
          SELECT conversation_id FROM public.direct_pairs WHERE account_low=? AND account_high=?
          """, (row, index) -> row.getObject(1, UUID.class), pair.low(), pair.high()).stream().findFirst();
      if (conversation.isEmpty()) return Optional.empty();
      revise(id);
      return jdbc.query("""
          INSERT INTO nexa_relationship_candidate.direct_authority_grants
              (pair_id,actor_is_low,conversation_id,generation,low_eligibility_revision,high_eligibility_revision)
          SELECT ?,?,?,(SELECT coalesce(max(generation),0)+1
                          FROM nexa_relationship_candidate.direct_authority_grants
                         WHERE pair_id=? AND actor_is_low=?),l.revision,h.revision
            FROM nexa_relationship_candidate.account_eligibility l,
                 nexa_relationship_candidate.account_eligibility h
           WHERE l.user_id=? AND h.user_id=?
          RETURNING id,generation
          """, (row, index) -> new GrantKey(row.getObject(1, UUID.class), row.getLong(2)),
          id, low, conversation.get(), id, low, pair.low(), pair.high()).stream().findFirst();
    });
  }

  public void retireGrant(AccountPair pair, UUID actor, GrantKey grant) {
    boolean low = isLow(pair, actor);
    fenced(List.of(pair), () -> findPair(pair).ifPresent(id -> {
      // The history trigger reads this revision in the same transaction.
      if (Boolean.TRUE.equals(jdbc.queryForObject("""
          SELECT EXISTS(SELECT 1 FROM nexa_relationship_candidate.direct_authority_grants
           WHERE pair_id=? AND actor_is_low=? AND id=? AND generation=? AND lifecycle='ACTIVE')
          """, Boolean.class, id, low, grant.id(), grant.generation()))) {
        revise(id);
        jdbc.update("""
            UPDATE nexa_relationship_candidate.direct_authority_grants g
               SET lifecycle='RETIRED', retired_at=greatest(g.issued_at,statement_timestamp()) WHERE id=?
            """, grant.id());
      }
    }));
  }

  private void directionChange(AccountPair pair, UUID actor, DirectionFact fact, boolean present) {
    boolean low = isLow(pair, actor);
    fenced(List.of(pair), () -> {
      var id = present ? Optional.of(ensurePair(pair)) : findPair(pair);
      if (id.isEmpty()) return;
      String table = SCHEMA + fact.table;
      int changed = present
          ? jdbc.update("INSERT INTO " + table + "(pair_id,actor_is_low) VALUES (?,?) ON CONFLICT DO NOTHING",
              id.get(), low)
          : jdbc.update("DELETE FROM " + table + " WHERE pair_id=? AND actor_is_low=?", id.get(), low);
      if (changed != 0) {
        if (fact == DirectionFact.BLOCK && jdbc.queryForObject("""
            SELECT count(*) FROM nexa_relationship_candidate.user_blocks WHERE pair_id=?
            """, Integer.class, id.get()) == (present ? 1 : 0)) {
          reviseActorsWithHistory(id.get());
        }
        reviseAndRetire(id.get());
      }
    });
  }

  private enum DirectionFact {
    CONSENT("direct_consents"), BLOCK("user_blocks");
    final String table;
    DirectionFact(String table) { this.table = table; }
  }

  private boolean eligibleUnblocked(UUID id) {
    return jdbc.query("""
        SELECT p.low_eligible AND p.high_eligible AND l.enabled AND h.enabled AND le.eligible AND he.eligible
             AND NOT EXISTS (SELECT 1 FROM nexa_relationship_candidate.user_blocks b WHERE b.pair_id=p.id)
          FROM nexa_relationship_candidate.relationship_pairs p
          JOIN nexa_auth_candidate.accounts l ON l.user_id=p.account_low
          JOIN nexa_auth_candidate.accounts h ON h.user_id=p.account_high
          JOIN nexa_relationship_candidate.account_eligibility le ON le.user_id=p.account_low
          JOIN nexa_relationship_candidate.account_eligibility he ON he.user_id=p.account_high WHERE p.id=?
        """, (row, index) -> row.getBoolean(1), id).stream().findFirst().orElse(false);
  }

  private void reviseAndRetire(UUID id) {
    revise(id);
    jdbc.update("""
        UPDATE nexa_relationship_candidate.direct_authority_grants g
           SET lifecycle='RETIRED', retired_at=greatest(g.issued_at,statement_timestamp())
          FROM nexa_relationship_candidate.relationship_pairs p
          JOIN nexa_auth_candidate.accounts l ON l.user_id=p.account_low
          JOIN nexa_auth_candidate.accounts h ON h.user_id=p.account_high
         WHERE p.id=? AND g.pair_id=p.id AND g.lifecycle='ACTIVE'
           AND (NOT (p.low_eligible AND p.high_eligible AND l.enabled AND h.enabled)
              OR EXISTS (SELECT 1 FROM nexa_relationship_candidate.user_blocks b WHERE b.pair_id=p.id)
              OR (NOT EXISTS (SELECT 1 FROM nexa_relationship_candidate.friendships f
                              WHERE f.pair_id=p.id AND f.active)
                  AND NOT EXISTS (SELECT 1 FROM nexa_relationship_candidate.direct_consents c
                                  WHERE c.pair_id=p.id AND c.actor_is_low=g.actor_is_low)))
        """, id);
  }

  private void reviseActorsWithHistory(UUID pairId) {
    jdbc.update("""
        UPDATE nexa_relationship_candidate.direct_disclosure_policies
           SET history_revision=history_revision+1 WHERE pair_id=? AND history_visible
        """, pairId);
  }

  private void revise(UUID id) {
    jdbc.update("UPDATE nexa_relationship_candidate.relationship_pairs SET policy_revision=policy_revision+1 WHERE id=?", id);
  }

  private UUID ensurePair(AccountPair pair) {
    jdbc.update("""
        INSERT INTO nexa_relationship_candidate.relationship_pairs(account_low,account_high)
        VALUES (?,?) ON CONFLICT (account_low,account_high) DO NOTHING
        """, pair.low(), pair.high());
    return findPair(pair).orElseThrow();
  }

  private Optional<UUID> findPair(AccountPair pair) {
    return jdbc.query("""
        SELECT id FROM nexa_relationship_candidate.relationship_pairs WHERE account_low=? AND account_high=?
        """, (row, index) -> row.getObject(1, UUID.class), pair.low(), pair.high()).stream().findFirst();
  }

  private void fenced(Collection<AccountPair> pairs, Runnable mutation) {
    fenced(pairs, () -> {
      mutation.run();
      return null;
    });
  }

  private <T> T fenced(Collection<AccountPair> pairs, Supplier<T> work) {
    return transaction.execute(status -> {
      jdbc.execute("set local lock_timeout = '8s'");
      fences.lock(pairs);
      return work.get();
    });
  }

  private static boolean isLow(AccountPair pair, UUID actor) {
    if (pair.low().equals(actor)) return true;
    if (pair.high().equals(actor)) return false;
    throw new IllegalArgumentException("Actor must belong to the relationship pair");
  }
}
