package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.groups.GroupDirectory;
import com.nexa.chat.backend.groups.GroupProblem;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Candidate account checks for Groups writes that do not authorize a relationship. */
final class PostgresGroupDirectory implements GroupDirectory {
  private final JdbcTemplate jdbc;
  private final TransactionSessionFence sessions;

  PostgresGroupDirectory(JdbcTemplate jdbc, TransactionSessionFence sessions) {
    this.jdbc = jdbc;
    this.sessions = sessions;
  }

  @Override
  public void requireExistingUser(UUID user) {
    throw new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
  }

  @Override
  public void requireExistingUser(UUID user, UUID session) {
    if (session == null) {
      requireExistingUser(user);
    }
    try {
      if (!sessions.lockCurrentSession(user, session)) {
        requireExistingUser(user);
      }
      if (!RelationshipAccountFence.lockForRead(jdbc, List.of(user))
          || !Boolean.TRUE.equals(jdbc.queryForObject("""
              SELECT eligible FROM nexa_relationship_candidate.account_eligibility
              WHERE user_id=?
              """, Boolean.class, user))) {
        throw new GroupProblem(404, "NOT_FOUND", "User not found");
      }
    } catch (DataAccessException unavailable) {
      throw directoryUnavailable();
    }
  }

  @Override
  public void requireEligibleInvitation(UUID inviter, UUID invitee) {
    // The candidate account check does not answer the cross-account invitation policy.
    throw directoryUnavailable();
  }

  private static GroupProblem directoryUnavailable() {
    return new GroupProblem(503, "DIRECTORY_UNAVAILABLE", "User directory integration is unavailable");
  }
}
