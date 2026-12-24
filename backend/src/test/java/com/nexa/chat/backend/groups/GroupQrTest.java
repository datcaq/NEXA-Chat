package com.nexa.chat.backend.groups;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.testcontainers.containers.PostgreSQLContainer;

class GroupQrTest {
  @Test void opaqueIsStrict() {
    for(String bad:List.of("","1-2-3-4-5","A0000000-0000-0000-0000-000000000000","not-valid"))
      assertEquals(404,assertThrows(GroupProblem.class,()->GroupQrController.parse(bad)).status);
  }

  private Jwt principal(UUID actor) {
    return Jwt.withTokenValue("fixture").header("alg","none").subject(actor.toString())
        .claim("sid",UUID.randomUUID().toString()).build();
  }

  @Test void postgresRotationAndExpiry() throws Exception {
    try(var pg=new PostgreSQLContainer<>("postgres:16.16-alpine")) {
      pg.start();
      JdbcTemplate db=new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
      db.execute("""
          create table conversations(id uuid primary key,type text,title text);
          create table conversation_members(conversation_id uuid,user_id uuid,role text,status text);
          create table group_candidate_membership_periods(id uuid primary key,conversation_id uuid,user_id uuid,ended_at timestamptz);
          create table p2_group_closures(conversation_id uuid);
          create table group_invitations(id uuid primary key,conversation_id uuid,invitee_user_id uuid);
          """);
      try(var sql=getClass().getResourceAsStream("/package2/V20261222_519__addressed_qr.sql")){
        db.execute(new String(sql.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
      }
      UUID g=UUID.randomUUID(), period=UUID.randomUUID(),a=UUID.randomUUID(),b=UUID.randomUUID();
      var i=new GroupInvitation(g,a,b);
      db.update("insert into conversations values (?,'GROUP','Demo')",g);
      db.update("insert into conversation_members values (?,?,'OWNER','ACTIVE')",g,a);
      db.update("insert into group_candidate_membership_periods values (?,?,?,null)",period,g,a);
      db.update("insert into group_invitations values (?,?,?)",i.id,g,b);
      var invitations=mock(InvitationRepository.class);
      when(invitations.lock(i.id)).thenReturn(Optional.of(i));
      var api=new GroupQrController(db,mock(GroupService.class),invitations,mock(GroupDirectory.class),mock(WriteBudget.class));
      var user=principal(a);
      var peer=principal(b);
      var op=new GroupQrController.Issue(UUID.randomUUID());
      var first=api.issue(user,g,i.id,period,op).getBody();
      assertEquals(first,api.issue(user,g,i.id,period,op).getBody());
      var scan=new GroupQrController.Scan(first.opaque().toString());
      assertEquals("Demo",api.preview(peer,scan).getBody().title());
      assertThrows(GroupProblem.class,()->api.preview(user,scan));
      var next=api.refresh(user,g,i.id,period,new GroupQrController.Rotate(UUID.randomUUID(),scan.opaque())).getBody();
      assertThrows(GroupProblem.class,()->api.preview(peer,scan));
      var current=new GroupQrController.Scan(next.opaque().toString());
      db.update("update conversation_members set role='MEMBER'");
      assertThrows(GroupProblem.class,()->api.confirm(peer,current));
      db.update("update conversation_members set role='OWNER', status='LEFT'");
      assertThrows(GroupProblem.class,()->api.confirm(peer,current));
      db.update("update conversation_members set status='ACTIVE'");
      db.update("update p2_group_qr set issued_at=clock_timestamp()-interval '301 seconds'");
      assertThrows(GroupProblem.class,()->api.preview(peer,current));
      assertThrows(GroupProblem.class,()->api.confirm(peer,current));
    }
  }
}
