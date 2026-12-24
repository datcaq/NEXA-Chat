package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.groups.GroupDirectory;
import com.nexa.chat.backend.groups.GroupProblem;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import java.util.Collection;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Candidate Groups directory sharing the persistent relationship and Auth fences. */
final class PostgresGroupDirectory implements GroupDirectory {
  private final JdbcTemplate jdbc;
  private final TransactionSessionFence sessions;

  private final FencedRelationshipAuthority authority;
  private final PostgresRelationshipReader reader;
  private final RelationshipPairFence pairs;
  private final boolean invitationsEnabled;

  PostgresGroupDirectory(JdbcTemplate jdbc, TransactionSessionFence sessions,
      FencedRelationshipAuthority authority, PostgresRelationshipReader reader, boolean invitationsEnabled) {
    this.jdbc = jdbc;
    this.sessions = sessions;
    this.authority = authority;
    this.reader = reader;
    pairs = new RelationshipPairFence(jdbc);
    this.invitationsEnabled = invitationsEnabled;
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
    throw directoryUnavailable();
  }

  @Override
  public void prepareInvitations(UUID actor, UUID session, UUID inviter, Collection<UUID> invitees) {
    if (!invitationsEnabled || invitees.isEmpty()) return;
    var batch = invitees.stream().map(invitee -> pair(inviter, invitee)).toList();
    try {
      pairs.lock(batch);
      if (session == null || !sessions.lockCurrentSession(actor, session)) requireExistingUser(actor);
      if (!reader.lockAccounts(batch)) throw invitationNotFound();
    } catch (DataAccessException unavailable) {
      throw directoryUnavailable();
    }
  }

  @Override
  public void requireEligibleInvitation(UUID actor, UUID session, UUID inviter, UUID invitee) {
    if (!invitationsEnabled) throw directoryUnavailable();
    if (session == null) requireExistingUser(actor);
    if (!actor.equals(inviter) && !actor.equals(invitee)) throw invitationNotFound();
    var purpose = actor.equals(inviter) ? RelationshipAuthority.Purpose.GROUP_INVITE
        : RelationshipAuthority.Purpose.GROUP_ACCEPT;
    var query = new RelationshipAuthority.Query(pair(inviter, invitee), purpose, null, null);
    switch (authority.decide(actor, session, query).verdict()) {
      case ALLOWED -> { }
      case DENIED -> throw invitationNotFound();
      case UNAVAILABLE -> throw directoryUnavailable();
    }
  }

  private static AccountPair pair(UUID inviter, UUID invitee) {
    return inviter.toString().compareTo(invitee.toString()) < 0
        ? new AccountPair(inviter, invitee) : new AccountPair(invitee, inviter);
  }

  private static GroupProblem invitationNotFound() {
    return new GroupProblem(404, "NOT_FOUND", "Invitation not found");
  }

  private static GroupProblem directoryUnavailable() {
    return new GroupProblem(503, "DIRECTORY_UNAVAILABLE", "User directory integration is unavailable");
  }
}
