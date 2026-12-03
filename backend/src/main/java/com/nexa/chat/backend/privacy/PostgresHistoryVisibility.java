package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Query;
import com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Actor-specific durable visibility. No friendship-derived interval or cursor format. */
public final class PostgresHistoryVisibility {
  public record Interval(long first, long last) {
    public Interval {
      if (first < 1 || last < first) throw new IllegalArgumentException("Invalid sequence interval");
    }
  }

  public record VisibleHistory(long revision, List<Interval> intervals) {
    public VisibleHistory {
      intervals = List.copyOf(intervals);
    }
  }

  private final JdbcTemplate jdbc;
  private final TransactionTemplate transactions;
  private final RelationshipPairFence fence;
  private final FencedRelationshipAuthority authority;

  public PostgresHistoryVisibility(JdbcTemplate jdbc, PlatformTransactionManager transactions,
                                   TransactionSessionFence sessions) {
    this.jdbc = Objects.requireNonNull(jdbc);
    this.transactions = new TransactionTemplate(transactions);
    this.fence = new RelationshipPairFence(jdbc);
    this.authority = new FencedRelationshipAuthority(jdbc.getDataSource(), sessions,
        new PostgresRelationshipReader(jdbc));
  }

  /** Replace a single actor's intervals. Adjacent entries in this one policy are equivalent. */
  public void replace(AccountPair pair, UUID actor, UUID conversation, List<Interval> requested) {
    boolean low = actorIsLow(pair, actor);
    var intervals = normalize(requested);
    transactions.executeWithoutResult(status -> {
      jdbc.execute("set local lock_timeout = '8s'");
      fence.lock(List.of(pair));
      UUID pairId = policyPair(pair, low, conversation)
          .orElseThrow(() -> new IllegalArgumentException("Unknown canonical conversation or actor policy"));
      if (current(pairId, low, conversation).equals(intervals)) return;
      long revision = jdbc.queryForObject("""
          UPDATE nexa_relationship_candidate.direct_disclosure_policies
             SET history_revision=history_revision+1 WHERE pair_id=? AND actor_is_low=?
          RETURNING history_revision
          """, Long.class, pairId, low);
      jdbc.update("""
          UPDATE nexa_relationship_candidate.direct_history_intervals
             SET closed_revision=?,closed_at=greatest(opened_at,statement_timestamp())
           WHERE pair_id=? AND actor_is_low=? AND conversation_id=? AND closed_revision IS NULL
          """, revision, pairId, low, conversation);
      for (Interval interval : intervals) {
        jdbc.update("""
            INSERT INTO nexa_relationship_candidate.direct_history_intervals
                (pair_id,actor_is_low,conversation_id,first_sequence,last_sequence,opened_revision)
            VALUES (?,?,?,?,?,?)
            """, pairId, low, conversation, interval.first(), interval.last(), revision);
      }
    });
  }

  /** Caller owns the storage transaction and uses the returned revision for the same snapshot. */
  public Optional<VisibleHistory> read(VerifiedCaller caller, AccountPair pair, UUID conversation, long watermark) {
    Objects.requireNonNull(caller);
    return read(caller.userId(), caller.sessionId(), pair, conversation, watermark);
  }

  Optional<VisibleHistory> read(UUID actor, UUID session, AccountPair pair, UUID conversation, long watermark) {
    if (watermark < 0) throw new IllegalArgumentException("Negative history watermark");
    if (!actor.equals(pair.low()) && !actor.equals(pair.high())) return Optional.empty();
    fence.lock(List.of(pair));
    var decision = authority.decide(actor, session, new Query(pair, Purpose.HISTORY, null, null));
    if (decision.verdict() == Verdict.UNAVAILABLE) {
      throw new DataAccessResourceFailureException("History authority unavailable");
    }
    if (decision.verdict() != Verdict.ALLOWED) return Optional.empty();
    boolean low = actorIsLow(pair, actor);
    return policyPair(pair, low, conversation).map(pairId -> new VisibleHistory(decision.policyRevision(),
        current(pairId, low, conversation).stream()
            .filter(interval -> interval.first() <= watermark)
            .map(interval -> new Interval(interval.first(), Math.min(interval.last(), watermark)))
            .toList()));
  }

  private Optional<UUID> policyPair(AccountPair pair, boolean low, UUID conversation) {
    return jdbc.query("""
        SELECT p.id FROM nexa_relationship_candidate.relationship_pairs p
          JOIN nexa_relationship_candidate.direct_disclosure_policies d ON d.pair_id=p.id AND d.actor_is_low=?
          JOIN public.direct_pairs c USING (account_low,account_high)
          JOIN public.conversation_members cm ON cm.conversation_id=c.conversation_id AND cm.user_id=?
         WHERE p.account_low=? AND p.account_high=? AND c.conversation_id=?
        """, (row, index) -> row.getObject(1, UUID.class),
        low, low ? pair.low() : pair.high(), pair.low(), pair.high(), conversation).stream().findFirst();
  }

  private List<Interval> current(UUID pairId, boolean low, UUID conversation) {
    return jdbc.query("""
        SELECT first_sequence,last_sequence FROM nexa_relationship_candidate.direct_history_intervals
         WHERE pair_id=? AND actor_is_low=? AND conversation_id=? AND closed_revision IS NULL
         ORDER BY first_sequence
        """, (row, index) -> new Interval(row.getLong(1), row.getLong(2)), pairId, low, conversation);
  }

  private static List<Interval> normalize(List<Interval> intervals) {
    var sorted = intervals.stream().sorted(Comparator.comparingLong(Interval::first)).toList();
    var result = new ArrayList<Interval>();
    for (Interval next : sorted) {
      if (!result.isEmpty()) {
        Interval previous = result.getLast();
        if (next.first() <= previous.last()) throw new IllegalArgumentException("Overlapping sequence intervals");
        if (next.first() - previous.last() == 1) {
          result.set(result.size() - 1, new Interval(previous.first(), next.last()));
          continue;
        }
      }
      result.add(next);
    }
    return List.copyOf(result);
  }

  private static boolean actorIsLow(AccountPair pair, UUID actor) {
    if (actor.equals(pair.low())) return true;
    if (actor.equals(pair.high())) return false;
    throw new IllegalArgumentException("Actor must belong to the history pair");
  }
}
