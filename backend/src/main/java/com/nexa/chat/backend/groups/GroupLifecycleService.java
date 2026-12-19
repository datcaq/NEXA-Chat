package com.nexa.chat.backend.groups;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** All lifecycle writers serialize with invitation and message admission on the group row. */
@Service
@Profile({"direct-disposable-test","serving-candidate"})
@ConditionalOnProperty(name = {"nexa.groups.lifecycle-candidate.enabled",
    "nexa.groups.membership-period-candidate.enabled",
    "nexa.groups.postgres-directory-candidate.enabled",
    "nexa.auth.postgres-candidate.enabled", "nexa.privacy.postgres-candidate.enabled"},
    havingValue = "true")
class GroupLifecycleService {
  private final JdbcTemplate jdbc;
  private final GroupDirectory directory;

  GroupLifecycleService(JdbcTemplate jdbc, GroupDirectory directory) {
    this.jdbc = jdbc;
    this.directory = directory;
  }

  @Transactional
  public UUID currentPeriod(GroupPrincipal actor, UUID group, UUID target) {
    lock(actor, group);
    var caller = member(group, actor.userId());
    if (!actor.userId().equals(target)) requireOwner(caller);
    var selected = actor.userId().equals(target) ? caller : member(group, target);
    if (!selected.active() || selected.period() == null) throw missing();
    return selected.period();
  }

  @Transactional
  public void leave(GroupPrincipal actor, UUID group, UUID period) {
    lock(actor, group);
    var membership = member(group, actor.userId());
    if (!membership.active() && terminated(group, actor.userId(), period, "LEFT")) return;
    requirePeriod(membership, period);
    rejectOwner(membership);
    retire(membership.id(), "LEFT");
  }

  @Transactional
  public void remove(GroupPrincipal actor, UUID group, UUID target, UUID period) {
    lock(actor, group);
    requireOwner(member(group, actor.userId()));
    var membership = member(group, target);
    rejectOwner(membership);
    if (!membership.active() && terminated(group, target, period, "REMOVED")) return;
    requirePeriod(membership, period);
    retire(membership.id(), "REMOVED");
  }

  @Transactional
  public void transfer(GroupPrincipal actor, UUID group, UUID operation, UUID target, UUID period) {
    lock(actor, group);
    var from = member(group, actor.userId());
    if (!from.active() || from.period() == null) throw missing();
    var prior = jdbc.query("""
        select actor_period, target_id, target_period from group_candidate_owner_transfers
        where conversation_id=? and actor_id=? and operation_id=?
        """, (row, n) -> new TransferReceipt(row.getObject(1, UUID.class),
            row.getObject(2, UUID.class), row.getObject(3, UUID.class)), group, actor.userId(), operation);
    if (!prior.isEmpty()) {
      if (!prior.getFirst().equals(new TransferReceipt(from.period(), target, period))) {
        throw new GroupProblem(409, "TRANSFER_CONFLICT", "Transfer operation already used");
      }
      return;
    }
    requireOwner(from);
    if (target == null || period == null || target.equals(actor.userId())) {
      throw new GroupProblem(400, "INVALID_TRANSFER", "Transfer requires a different active member");
    }
    var to = member(group, target);
    requirePeriod(to, period);
    jdbc.update("update conversation_members set role='MEMBER' where id=?", from.id());
    jdbc.update("update conversation_members set role='OWNER' where id=?", to.id());
    jdbc.update("""
        insert into group_candidate_owner_transfers
          (conversation_id,actor_id,operation_id,actor_period,target_id,target_period)
        values (?,?,?,?,?,?)
        """, group, actor.userId(), operation, from.period(), target, period);
  }

  private void lock(GroupPrincipal actor, UUID group) {
    if (jdbc.query("""
        select id from conversations where id=? and type='GROUP' for update
        """, (r, n) -> r.getObject(1, UUID.class), group).isEmpty()) throw missing();
    directory.requireExistingUser(actor.userId(), actor.sessionId());
  }

  private Membership member(UUID group, UUID user) {
    return jdbc.query("""
        select m.id,m.role,m.status,p.id as period
        from conversation_members m left join group_candidate_membership_periods p
          on p.conversation_id=m.conversation_id and p.user_id=m.user_id and p.ended_at is null
        where m.conversation_id=? and m.user_id=? for update of m
        """, (row, n) -> new Membership(row.getObject("id", UUID.class), row.getString("role"),
            row.getString("status"), row.getObject("period", UUID.class)), group, user)
        .stream().findFirst().orElseThrow(GroupLifecycleService::missing);
  }

  private boolean terminated(UUID group, UUID user, UUID period, String reason) {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select 1 from group_candidate_membership_periods
          where conversation_id=? and user_id=? and id=? and end_reason=?
          and revision=(select max(revision) from group_candidate_membership_periods
                        where conversation_id=? and user_id=?))
        """, Boolean.class, group, user, period, reason, group, user));
  }

  private void retire(UUID member, String status) {
    jdbc.update("""
        update conversation_members set status=?, left_at=clock_timestamp(), last_read_message_id=null
        where id=?
        """, status, member);
  }

  private static void requirePeriod(Membership member, UUID expected) {
    if (!member.active() || expected == null || !expected.equals(member.period())) throw missing();
  }

  private static void requireOwner(Membership member) {
    if (!member.active()) throw missing();
    if (!"OWNER".equals(member.role())) {
      throw new GroupProblem(403, "FORBIDDEN", "Current owner required");
    }
  }

  private static void rejectOwner(Membership member) {
    if ("OWNER".equals(member.role())) {
      throw new GroupProblem(409, "OWNER_TRANSFER_REQUIRED", "Transfer ownership first");
    }
  }

  private static GroupProblem missing() {
    return new GroupProblem(404, "NOT_FOUND", "Group or membership period not found");
  }

  private record Membership(UUID id, String role, String status, UUID period) {
    boolean active() { return "ACTIVE".equals(status); }
  }

  private record TransferReceipt(UUID actorPeriod, UUID target, UUID targetPeriod) {}
}
