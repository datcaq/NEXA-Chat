package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Pair advisory locks, sender key (if needed), Auth session, then sorted eligibility rows.
 * Account-only writers never acquire pair or Auth locks after updating eligibility rows.
 */
final class RelationshipAccountFence {
  private RelationshipAccountFence() {}

  static boolean lockForRead(JdbcTemplate jdbc, AccountPair pair) {
    return lockForRead(jdbc, List.of(pair.low(), pair.high()));
  }

  static boolean lockForRead(JdbcTemplate jdbc, Collection<UUID> accounts) {
    RelationshipPairFence.requireTransaction(Objects.requireNonNull(jdbc.getDataSource()));
    var ids = accounts.stream().distinct().toList();
    if (ids.isEmpty()) return true;
    String parameters = ids.stream().map(id -> "?").collect(Collectors.joining(","));
    return jdbc.queryForList("""
        SELECT user_id FROM nexa_relationship_candidate.account_eligibility
         WHERE user_id IN (%s) ORDER BY user_id FOR SHARE
        """.formatted(parameters), UUID.class, ids.toArray()).size() == ids.size();
  }

  static void write(JdbcTemplate jdbc, Map<UUID, Boolean> changes) {
    RelationshipPairFence.requireTransaction(Objects.requireNonNull(jdbc.getDataSource()));
    for (UUID account : changes.keySet().stream().sorted(Comparator.comparing(UUID::toString)).toList()) {
      int updated = jdbc.update("""
          UPDATE nexa_relationship_candidate.account_eligibility
             SET eligible=?, revision=revision+(eligible IS DISTINCT FROM ?)::int
           WHERE user_id=?
          """, changes.get(account), changes.get(account), account);
      if (updated != 1) {
        throw new DataAccessResourceFailureException("Missing account eligibility row");
      }
    }
  }
}
