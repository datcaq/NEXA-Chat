package com.nexa.chat.backend.groups;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("serving-candidate & !production & !prod")
@ConditionalOnProperty(name={"nexa.premium.serving.enabled","nexa.package2.isolated",
    "nexa.package2.groups.enabled","nexa.package2.group.qr.enabled"},havingValue="true")
@RequestMapping("/api/v1")
@Transactional
class GroupQrController {
  private final JdbcTemplate db;
  private final GroupService groups;
  private final InvitationRepository invitations;
  private final GroupDirectory directory;
  private final WriteBudget budget;

  GroupQrController(JdbcTemplate db, GroupService groups, InvitationRepository invitations,
                    GroupDirectory directory, WriteBudget budget) {
    this.db=db;
    this.groups=groups;
    this.invitations=invitations;
    this.directory=directory;
    this.budget=budget;
  }

  record Issue(UUID operationId) {}
  record Rotate(UUID operationId, String opaque) {}
  record Scan(String opaque) {}
  record Ticket(UUID opaque, Instant expiresAt) {}
  record Preview(UUID groupId, String title, Instant expiresAt) {}
  record Joined(UUID groupId, UUID invitationId) {}
  private record Target(UUID group, UUID invitation) {}
  private record Gate(UUID period, String title) {}
  private static final String ADMIN="/groups/{group}/invitations/{invitation}/qr/";
  private static GroupProblem missing() {
    return new GroupProblem(404,"NOT_FOUND","Invitation not found");
  }
  static UUID parse(String value) {
    if (value==null || value.length()!=36) throw missing();
    try {
      UUID id=UUID.fromString(value);
      if (id.toString().equals(value)) return id;
    } catch (IllegalArgumentException ignored) {}
    throw missing();
  }

  // All state transitions serialize on the same conversation as respond, disband and transfer.
  private Gate lock(Target t, GroupPrincipal actor, UUID expectedOwner, boolean replay, boolean revoke) {
    String title=db.queryForList("select title from conversations where id=? and type='GROUP' for update",
        String.class,t.group).stream().findFirst().orElseThrow(GroupQrController::missing);
    GroupInvitation i=invitations.lock(t.invitation).orElseThrow(GroupQrController::missing);
    if (!i.conversationId.equals(t.group)
        || !(expectedOwner==null ? i.inviteeUserId : i.inviterUserId).equals(actor.userId())
        || !("PENDING".equals(i.status) || replay && "ACCEPTED".equals(i.status))) throw missing();
    UUID period=db.queryForList("""
        select p.id from conversation_members m join group_candidate_membership_periods p
        using(conversation_id,user_id) where m.conversation_id=? and m.user_id=?
        and m.status='ACTIVE' and m.role='OWNER' and p.ended_at is null
        and not exists(select from p2_group_closures where conversation_id=?) for update of m
        """,UUID.class,t.group,i.inviterUserId,t.group).stream().findFirst().orElseThrow(GroupQrController::missing);
    if (expectedOwner!=null && !period.equals(expectedOwner)) throw missing();
    if (!revoke) directory.prepareInvitations(actor.userId(),actor.sessionId(),i.inviterUserId,List.of(i.inviteeUserId));
    directory.requireExistingUser(actor.userId(),actor.sessionId());
    if (!revoke) directory.requireEligibleInvitation(actor.userId(),actor.sessionId(),i.inviterUserId,i.inviteeUserId);
    return new Gate(period,title);
  }

  @PostMapping(ADMIN+"issue")
  public ResponseEntity<Ticket> issue(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID group,
      @PathVariable UUID invitation,@RequestHeader("X-Membership-Period") UUID period,@RequestBody Issue body) {
    return mint(GroupPrincipal.from(jwt),new Target(group,invitation),period,body.operationId,null);
  }

  @PostMapping(ADMIN+"refresh")
  public ResponseEntity<Ticket> refresh(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID group,
      @PathVariable UUID invitation,@RequestHeader("X-Membership-Period") UUID period,@RequestBody Rotate body) {
    return mint(GroupPrincipal.from(jwt),new Target(group,invitation),period,body.operationId,parse(body.opaque));
  }

  private ResponseEntity<Ticket> mint(GroupPrincipal actor,Target t,UUID period,UUID op,UUID previous) {
    if (op==null) throw new GroupProblem(400,"VALIDATION_ERROR","operationId required");
    lock(t,actor,period,false,false);
    var prior=db.queryForList("""
        select opaque from p2_group_qr where invitation_id=? and operation_id=? and issuer_period=?
        and previous is not distinct from ? and not retired
        """,UUID.class,t.invitation,op,period,previous);
    if (!prior.isEmpty()) return ticket(t,period,prior.getFirst());
    if (!db.queryForList("select operation_id from p2_group_qr where invitation_id=? and operation_id=?",
        UUID.class,t.invitation,op).isEmpty()) throw missing();
    if (previous!=null) {
      ticket(t,period,previous);
      db.update("update p2_group_qr set retired=true where opaque=?",previous);
    } else {
      db.update("""
          update p2_group_qr set retired=true where invitation_id=? and not retired
          and (issuer_period<>? or issued_at+interval '300 seconds'<=clock_timestamp())
          """,t.invitation,period);
      if (!db.queryForList("select operation_id from p2_group_qr where invitation_id=? and not retired",
          UUID.class,t.invitation).isEmpty()) throw new GroupProblem(409,"QR_EXISTS","Rotate current QR");
    }
    budget.consume(actor.userId());
    UUID key=UUID.randomUUID();
    db.update("insert into p2_group_qr(invitation_id,operation_id,issuer_period,opaque,previous) values (?,?,?,?,?)",
        t.invitation,op,period,key,previous);
    return ticket(t,period,key);
  }

  private ResponseEntity<Ticket> ticket(Target t,UUID period,UUID key) {
    var expiry=db.query("""
        select issued_at+interval '300 seconds' from p2_group_qr where invitation_id=? and issuer_period=?
        and opaque=? and not retired and issued_at+interval '300 seconds'>clock_timestamp()
        """,(r,n)->r.getTimestamp(1).toInstant(),t.invitation,period,key)
        .stream().findFirst().orElseThrow(GroupQrController::missing);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Ticket(key,expiry));
  }

  @PostMapping(ADMIN+"revoke")
  public ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID group,
      @PathVariable UUID invitation,@RequestHeader("X-Membership-Period") UUID period,@RequestBody Scan body) {
    lock(new Target(group,invitation),GroupPrincipal.from(jwt),period,false,true);
    if (db.update("update p2_group_qr set retired=true where invitation_id=? and issuer_period=? and opaque=?",
        invitation,period,parse(body.opaque))!=1) throw missing();
    return ResponseEntity.noContent().build();
  }

  private Target resolve(UUID key, UUID user) {
    return db.query("""
        select i.conversation_id,i.id from p2_group_qr q join group_invitations i on i.id=q.invitation_id
        where q.opaque=? and i.invitee_user_id=? and not q.retired
        """,(r,n)->new Target(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),key,user)
        .stream().findFirst().orElseThrow(GroupQrController::missing);
  }

  @PostMapping("/group-invitations/qr/preview")
  public ResponseEntity<Preview> preview(@AuthenticationPrincipal Jwt jwt,@RequestBody Scan body) {
    var actor=GroupPrincipal.from(jwt);
    UUID key=parse(body.opaque);
    Target t=resolve(key,actor.userId());
    Gate g=lock(t,actor,null,false,false);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(new Preview(t.group,g.title,ticket(t,g.period,key).getBody().expiresAt));
  }

  @PostMapping("/group-invitations/qr/confirm")
  public Joined confirm(@AuthenticationPrincipal Jwt jwt,@RequestBody Scan body) {
    var actor=GroupPrincipal.from(jwt);
    UUID key=parse(body.opaque);
    Target t=resolve(key,actor.userId());
    Gate g=lock(t,actor,null,true,false);
    ticket(t,g.period,key);
    if ("PENDING".equals(invitations.findById(t.invitation).orElseThrow().status)) {
      groups.respond(actor.userId(),actor.sessionId(),t.invitation,true);
      invitations.flush();
      if (db.update("""
          update p2_group_qr set accepted_period=p.id from group_candidate_membership_periods p
          where opaque=? and p.conversation_id=? and p.user_id=? and p.ended_at is null
          and issued_at+interval '300 seconds'>clock_timestamp()
          """,key,t.group,actor.userId())!=1) throw missing();
    } else if (db.queryForList("""
        select p.id from p2_group_qr q join group_candidate_membership_periods p on p.id=q.accepted_period
        where q.opaque=? and p.ended_at is null
        """,UUID.class,key).isEmpty()) throw missing();
    return new Joined(t.group,t.invitation);
  }
}
