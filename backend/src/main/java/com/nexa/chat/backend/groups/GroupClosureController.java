package com.nexa.chat.backend.groups;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;

@RestController
@org.springframework.context.annotation.Profile("serving-candidate & !production & !prod")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name={"nexa.premium.serving.enabled","nexa.package2.isolated","nexa.package2.groups.enabled"},havingValue="true")
@RequestMapping("/api/v1/groups/{group}")
class GroupClosureController {
  private final JdbcTemplate db;
  private final GroupDirectory directory;

  GroupClosureController(JdbcTemplate db,GroupDirectory directory) {
    this.db=db;
    this.directory=directory;
  }

  private static GroupProblem hidden() {
    return new GroupProblem(404,"NOT_FOUND","Not found");
  }

  private GroupPrincipal lock(Jwt jwt,UUID group) {
    var actor=GroupPrincipal.from(jwt);
    if(db.queryForList("select id from conversations where id=? and type='GROUP' for update",UUID.class,group).isEmpty())
      throw hidden();
    directory.requireExistingUser(actor.userId(),actor.sessionId());
    return actor;
  }

  static void requirePeriod(UUID actual,UUID expected) {
    if(actual==null || !actual.equals(expected)) throw hidden();
  }

  private void owner(UUID group,UUID actor,UUID period) {
    var active=db.queryForList("""
        select p.id from conversation_members m join group_candidate_membership_periods p
        using (conversation_id,user_id) where m.conversation_id=? and m.user_id=?
        and m.role='OWNER' and m.status='ACTIVE' and p.ended_at is null for update of m
        """,UUID.class,group,actor);
    requirePeriod(active.stream().findFirst().orElse(null),period);
  }

  @Transactional
  @DeleteMapping("/invitations/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void cancel(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID group,@PathVariable UUID id,
                     @RequestHeader("X-Membership-Period") UUID period) {
    var actor=lock(jwt,group);
    owner(group,actor.userId(),period);
    var state=db.queryForList("select status from group_invitations where conversation_id=? and id=? for update",
        String.class,group,id).stream().findFirst().orElseThrow(GroupClosureController::hidden);
    if ("CANCELLED".equals(state)) return;
    if (!"PENDING".equals(state)) throw new GroupProblem(409,"INVITATION_PROCESSED","No longer pending");
    db.update("update group_invitations set status='CANCELLED',responded_at=clock_timestamp() where id=?",id);
  }

  @Transactional
  @PutMapping("/disband/{operation}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void close(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID group,@PathVariable UUID operation,
                    @RequestHeader("X-Membership-Period") UUID period) {
    var actor=lock(jwt,group);
    if (!db.queryForList("""
        select conversation_id from p2_group_closures where conversation_id=? and actor_id=?
        and period_id=? and operation_id=?
        """,UUID.class,group,actor.userId(),period,operation).isEmpty()) return;
    owner(group,actor.userId(),period);
    if(db.update("""
        insert into p2_group_closures(conversation_id,actor_id,period_id,operation_id)
        values(?,?,?,?) on conflict do nothing
        """,group,actor.userId(),period,operation)!=1) throw new GroupProblem(409,"CONFLICT","Operation conflict");
    db.update("""
        update group_invitations set status='CANCELLED',responded_at=clock_timestamp()
        where conversation_id=? and status='PENDING'
        """,group);
    db.update("""
        update conversation_members set status='REMOVED',left_at=clock_timestamp(),last_read_message_id=null
        where conversation_id=? and status='ACTIVE'
        """,group);
  }

  @ExceptionHandler(GroupProblem.class)
  ResponseEntity<?> error(GroupProblem e) {
    return ResponseEntity.status(e.status).cacheControl(CacheControl.noStore()).body(Map.of("code",e.code));
  }
}
