package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.FencedRelationshipAuthority.Facts;
import com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Lifecycle;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Query;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reads disposable candidate facts under the caller's existing DIRECT and Auth locks. */
public final class PostgresRelationshipReader implements FencedRelationshipAuthority.Reader {
  private static final String FACTS = """
      SELECT le.eligible AND l.enabled AND coalesce(p.low_eligible,true) AS low_eligible,
             he.eligible AND h.enabled AND coalesce(p.high_eligible,true) AS high_eligible,
             bl.id IS NOT NULL AS block_low, bh.id IS NOT NULL AS block_high,
             coalesce(ds.discoverable,false) AS discoverable,
             coalesce(f.active,false) AS friendship, c.id IS NOT NULL AND
             (to_jsonb(c)->>'request_origin' IS NULL OR ?) AS consent,
             g.id AS grant_id, g.generation, g.lifecycle,
             coalesce(d.open_permit,? AND ds.discoverable AND to_jsonb(c)->>'request_origin' IS NOT NULL,false) AS open_permit,
             coalesce(d.metadata_visible,? AND ds.discoverable AND to_jsonb(c)->>'request_origin' IS NOT NULL,false) AS metadata_visible,
             coalesce(d.history_visible,false) AS history_visible,
             coalesce(d.requested_scope_visible,false) AS requested_visible,
             g.lifecycle='ACTIVE' AND coalesce(o.original_visible,false)
                 AND o.authorized_revision IS NOT NULL AS original_visible,
             CASE WHEN ? THEN coalesce(d.history_revision,0)
                              + le.revision + he.revision
                  ELSE coalesce(p.policy_revision,0) + le.revision + he.revision END AS policy_revision
        FROM nexa_auth_candidate.accounts l
        JOIN nexa_auth_candidate.accounts h ON h.user_id=?
        JOIN nexa_relationship_candidate.account_eligibility le ON le.user_id=l.user_id
        JOIN nexa_relationship_candidate.account_eligibility he ON he.user_id=h.user_id
        LEFT JOIN nexa_relationship_candidate.relationship_pairs p
          ON p.account_low=l.user_id AND p.account_high=h.user_id
        LEFT JOIN nexa_relationship_candidate.user_discovery_settings ds ON ds.user_id=?
        LEFT JOIN nexa_relationship_candidate.friendships f ON f.pair_id=p.id
        LEFT JOIN nexa_relationship_candidate.direct_consents c ON c.pair_id=p.id AND c.actor_is_low=?
        LEFT JOIN nexa_relationship_candidate.user_blocks bl ON bl.pair_id=p.id AND bl.actor_is_low
        LEFT JOIN nexa_relationship_candidate.user_blocks bh ON bh.pair_id=p.id AND NOT bh.actor_is_low
        LEFT JOIN nexa_relationship_candidate.direct_disclosure_policies d
          ON d.pair_id=p.id AND d.actor_is_low=?
        LEFT JOIN nexa_relationship_candidate.direct_authority_grants g
          ON g.pair_id=p.id AND g.actor_is_low=?
          AND g.low_eligibility_revision=le.revision AND g.high_eligibility_revision=he.revision
          AND (CASE WHEN cast(? AS uuid) IS NULL THEN g.lifecycle='ACTIVE'
                    ELSE g.id=? AND g.generation=? END)
        LEFT JOIN public.direct_text_messages m ON m.id=? AND m.sender_id=?
          AND m.conversation_id=g.conversation_id AND m.authority_binding=g.id
        LEFT JOIN nexa_relationship_candidate.direct_operation_disclosures o
          ON o.message_id=m.id AND o.grant_id=g.id
       WHERE l.user_id=?
      """;
  private final JdbcTemplate jdbc;

  private final boolean requests;
  public PostgresRelationshipReader(JdbcTemplate jdbc) { this(jdbc,false); }
  PostgresRelationshipReader(JdbcTemplate jdbc,boolean requests) {
    this.requests=requests;
    this.jdbc = Objects.requireNonNull(jdbc);
  }

  /**
   * Multi-pair DIRECT operations must prelock the entire account set after the pair, client-key
   * and Auth fences, before their first authority decision. False means missing evidence.
   */
  public boolean lockAccounts(Collection<AccountPair> pairs) {
    var accounts = pairs.stream().flatMap(pair -> Stream.of(pair.low(), pair.high())).toList();
    return RelationshipAccountFence.lockForRead(jdbc, accounts);
  }

  /** Resolves the exact UUID in legacy wire evidence under the caller's existing fences. */
  Optional<GrantKey> findCurrentGrant(UUID actor, AccountPair pair, UUID binding) {
    return read(actor, new Query(pair, Purpose.REQUESTED_SCOPE, null, null))
        .filter(facts -> facts.lifecycle() == Lifecycle.ACTIVE && binding.equals(facts.grant().id()))
        .map(Facts::grant);
  }

  @Override
  public Optional<Facts> read(UUID actor, Query query) {
    RelationshipPairFence.requireTransaction(Objects.requireNonNull(jdbc.getDataSource()));
    var pair = query.pair();
    boolean low = pair.low().equals(actor);
    if (!low && !pair.high().equals(actor)) return Optional.empty();
    if (!RelationshipAccountFence.lockForRead(jdbc, pair)) return Optional.empty();
    if (query.purpose() == Purpose.RETIRED_REPLAY) return Optional.empty();
    GrantKey grant = query.grant();
    UUID grantId = grant == null ? null : grant.id();
    long generation = grant == null ? 0 : grant.generation();
    boolean grantBoundScope = query.purpose() == Purpose.REQUESTED_SCOPE && grant != null;
    // Acceptance authenticates the invitee while rechecking the original invitation direction.
    boolean inviterIsLow = query.purpose() == Purpose.GROUP_ACCEPT ? !low : low;
    return jdbc.query(FACTS, (row, index) -> facts(row, low, grantBoundScope),
        requests && query.purpose() == Purpose.OPEN,requests,requests,query.purpose() == Purpose.HISTORY,
        pair.high(), inviterIsLow ? pair.high() : pair.low(), inviterIsLow, low, low, grantId, grantId,
        generation, query.committedOperationId(), actor, pair.low()).stream().findFirst();
  }

  private static Facts facts(ResultSet row, boolean low, boolean grantBoundScope) throws SQLException {
    var pair = new RelationshipPrivacy.CurrentPair(
        row.getBoolean(low ? "low_eligible" : "high_eligible"),
        row.getBoolean(low ? "high_eligible" : "low_eligible"),
        row.getBoolean(low ? "block_low" : "block_high"),
        row.getBoolean(low ? "block_high" : "block_low"));
    UUID grantId = row.getObject("grant_id", UUID.class);
    Lifecycle lifecycle = grantId == null ? null : Lifecycle.valueOf(row.getString("lifecycle"));
    // The SQL join already matches the exact grant key, actor, pair and eligibility epochs.
    boolean requestedVisible = row.getBoolean("requested_visible")
        && (!grantBoundScope || lifecycle == Lifecycle.ACTIVE);
    return new Facts(pair, row.getBoolean("discoverable"), row.getBoolean("friendship"),
        row.getBoolean("consent"), grantId == null ? null : new GrantKey(grantId, row.getLong("generation")),
        lifecycle,
        row.getBoolean("open_permit"), row.getBoolean("metadata_visible"),
        row.getBoolean("history_visible"), requestedVisible,
        row.getBoolean("original_visible"), false,
        row.getLong("policy_revision"));
  }
}
