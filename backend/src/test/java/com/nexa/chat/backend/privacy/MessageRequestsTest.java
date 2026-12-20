package com.nexa.chat.backend.privacy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.containers.PostgreSQLContainer;

class MessageRequestsTest {
  @Test void hiddenPrefixIsNotAnEndOfListOrACursor(){
    var windows=new ArrayList<Integer>();
    var expected=new MessageRequests.Page(List.of(),null);
    assertSame(expected,MessageRequests.scan(1,n->{windows.add(n);return n<8?null:expected;}));
    assertEquals(List.of(2,4,8),windows);
    assertThrows(ContactsFailure.Problem.class,()->MessageRequests.scan(50,n->null));
  }
  @Test void canonical() {
    UUID a=UUID.randomUUID(), b=UUID.randomUUID();
    assertEquals(MessageRequests.ordered(a,b),MessageRequests.ordered(b,a));
    assertThrows(ContactsFailure.Problem.class,()->MessageRequests.ordered(a,a));
  }
  VerifiedCaller actor(UUID id){
    var actor=mock(VerifiedCaller.class);
    when(actor.userId()).thenReturn(id);
    when(actor.sessionId()).thenReturn(UUID.randomUUID());
    when(actor.withinTokenLifetime()).thenReturn(true);
    return actor;
  }
  @Test void policyScope(){
    var policy=new MessageRequestPolicy(null);
    UUID a=UUID.randomUUID(),b=UUID.randomUUID();
    assertEquals(Duration.ofHours(24),policy.cooldown(null,a));
    assertEquals(Duration.ofDays(7),policy.ttl());
    assertEquals(Set.of(a),policy.consentActors(a,b));
  }
  @Test void lifecycle()throws Exception{
    try(var pg=new PostgreSQLContainer<>("postgres:16-alpine")){
      pg.start();
      var ds=new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
      var db=new JdbcTemplate(ds);
      assertTrue(db.queryForObject("show server_version",String.class).startsWith("16.16"));
      db.execute("""
          create schema nexa_auth_candidate;
          create table nexa_auth_candidate.accounts(user_id uuid primary key);
          create schema nexa_relationship_candidate;
          create table nexa_relationship_candidate.relationship_pairs(id uuid primary key,account_low uuid, account_high uuid);
          create table nexa_relationship_candidate.direct_consents(pair_id uuid,actor_is_low boolean);
          create table nexa_relationship_candidate.user_blocks(pair_id uuid);
          """);
      db.execute(new String(new ClassPathResource("package2/V20261222_501__requests.sql").getContentAsByteArray(),java.nio.charset.StandardCharsets.UTF_8));
      UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID(),op=UUID.randomUUID();
      for(var id:List.of(a,b,c))db.update("insert into nexa_auth_candidate.accounts values (?)",id);
      var sessions=mock(TransactionSessionFence.class);
      when(sessions.lockCurrentSession(any(),any())).thenReturn(true);
      var policy=mock(MessageRequests.Policy.class);
      when(policy.ttl()).thenReturn(Duration.ofHours(1));
      var writer=mock(PostgresRelationshipWriter.class);
      var pair=MessageRequests.ordered(a,b);
      db.update("insert into nexa_relationship_candidate.relationship_pairs values(?,?,?)",op,pair.low(),pair.high());
      var service=new MessageRequests(db,new DataSourceTransactionManager(ds),sessions,
          (user,query)->new RelationshipAuthority.Decision(RelationshipAuthority.Verdict.ALLOWED,1L),
          writer,policy);
      var owner=actor(a);var recipient=actor(b);var other=actor(c);
      var row=service.command(owner,op,b,"SEND",0);
      assertEquals(row,service.command(owner,op,b,"SEND",0));
      assertThrows(ContactsFailure.Problem.class,()->service.command(owner,UUID.randomUUID(),b,"SEND",0));
      assertThrows(ContactsFailure.Problem.class,()->service.command(recipient,UUID.randomUUID(),a,"SEND",0));
      assertThrows(ContactsFailure.Problem.class,()->service.command(other,UUID.randomUUID(),row.id(),"ACCEPTED",1));
      when(policy.consentActors(a,b)).thenReturn(Set.of(c));
      assertThrows(ContactsFailure.Problem.class,()->service.command(recipient,UUID.randomUUID(),row.id(),"ACCEPTED",1));
      verifyNoInteractions(writer);
      when(policy.consentActors(a,b)).thenReturn(Set.of(a));
      assertThrows(ContactsFailure.Problem.class,()->service.command(recipient,UUID.randomUUID(),row.id(),"ACCEPTED",1));
      assertEquals(row,service.command(owner,op,b,"SEND",0));
      doAnswer(call->{
        db.update("insert into nexa_relationship_candidate.direct_consents values(?,?)",op,a.equals(pair.low()));
        return null;
      }).when(writer).grantConsent(pair,a);
      var barrier=new CyclicBarrier(2);
      try(var pool=Executors.newFixedThreadPool(2)){
        var results=List.of("ACCEPTED","REJECTED").stream().map(state->pool.submit(()->{
          barrier.await(5,TimeUnit.SECONDS);
          try{return service.command(recipient,UUID.randomUUID(),row.id(),state,1).status();}
          catch(ContactsFailure.Problem e){return e.failure.code();}
        })).toList();
        var values=List.of(results.getFirst().get(10,TimeUnit.SECONDS),results.getLast().get(10,TimeUnit.SECONDS));
        assertEquals(1,Collections.frequency(values,"CONFLICT"));
      }
      var accepted=service.command(owner,op,b,"SEND",0).status().equals("ACCEPTED");
      assertEquals(accepted?1:0,db.queryForObject("select count(*) from nexa_relationship_candidate.direct_consents",Integer.class));
      db.update("insert into nexa_relationship_candidate.user_blocks values(?)",op);
      db.update("delete from nexa_relationship_candidate.user_blocks");
      assertThrows(ContactsFailure.Problem.class,()->service.command(owner,op,b,"SEND",0));
      var op2=UUID.randomUUID();var fresh=service.command(owner,op2,c,"SEND",0);
      db.update("update p2_message_requests set created_at=now()-interval '2 hours',expires_at=now()-interval '1 hour' where request_id=?",fresh.id());
      assertThrows(ContactsFailure.Problem.class,()->service.command(other,UUID.randomUUID(),fresh.id(),"ACCEPTED",1));
      assertEquals("EXPIRED",service.command(owner,op2,c,"SEND",0).status());
      when(policy.cooldown(any(),eq(a))).thenReturn(Duration.ofHours(2));
      assertThrows(ContactsFailure.Problem.class,()->service.command(owner,UUID.randomUUID(),c,"SEND",0));
      when(policy.cooldown(any(),eq(a))).thenReturn(Duration.ZERO);
      var retry=service.command(owner,UUID.randomUUID(),c,"SEND",0);
      assertNotEquals(fresh.id(),retry.id());
      assertEquals("REJECTED",service.command(other,UUID.randomUUID(),retry.id(),"REJECTED",1).status());
      when(policy.cooldown(any(),eq(a))).thenReturn(Duration.ofHours(24));
      var detail=service.detail(owner,retry.id());
      var h=detail.getHeaders();
      assertEquals(Duration.ofHours(24),Duration.between(Instant.parse(h.getFirst("X-Request-Rejected-At")),
          Instant.parse(h.getFirst("X-Request-Resend-At"))));
      assertEquals(policy.ttl(),Duration.between(Instant.parse(h.getFirst("X-Request-Created-At")),
          Instant.parse(h.getFirst("X-Request-Expires-At"))));
      assertEquals("no-store",h.getCacheControl());
      assertThrows(ContactsFailure.Problem.class,()->service.detail(recipient,retry.id()));
    }
  }
}
