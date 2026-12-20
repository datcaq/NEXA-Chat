package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.PackageCalls.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import static com.nexa.chat.backend.messaging.CallNegotiation.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

class PackageCallsTest {
  @Test void terminalAndDirection() {
    for(var state:State.values()) if(state!=State.RINGING && state!=State.ACCEPTED)
      for(var action:Action.values())
        assertThrows(DirectRestErrors.Failure.class,()->transition(state,action,false,false,false));
    assertThrows(DirectRestErrors.Failure.class,()->transition(State.RINGING,Action.ACCEPT,false,true,true));
    assertThrows(DirectRestErrors.Failure.class,()->transition(State.ACCEPTED,Action.HANGUP,true,false,true));
    assertEquals(State.REJECTED,transition(State.RINGING,Action.REJECT,false,false,false));
  }

  @Test void pairwiseNegotiation() {
    for(boolean group:new boolean[]{false,true}) {
      var room=UUID.randomUUID();
      var a=new Endpoint(new Actor(UUID.randomUUID(),UUID.randomUUID(),new Binding(room,UUID.randomUUID(),1),group),
          UUID.randomUUID(),UUID.randomUUID());
      var b=new Endpoint(new Actor(UUID.randomUUID(),UUID.randomUUID(),new Binding(room,UUID.randomUUID(),1),group),
          UUID.randomUUID(),UUID.randomUUID());
      var replaced=new Endpoint(b.actor(),UUID.randomUUID(),b.subscription());
      UUID call=UUID.randomUUID(),negotiation=UUID.randomUUID();
      var gate=new CallNegotiation(call,negotiation,a,b,1);
      var active=new Snapshot(call,Mode.VOICE,State.ACCEPTED,2,java.time.Instant.EPOCH,java.time.Instant.EPOCH,null);
      if(!group){
        var relay=new DirectCallSignals(call,a,b,2,10);
        var raw=new DirectCallSignals.Input(call,room,a.actor().binding().lineage(),a.generation(),
            UUID.randomUUID(),Kind.OFFER,"v=0",null);
        var event=relay.admit(active,a,b,raw).orElseThrow();
        assertEquals(3,event.revision());
        assertEquals(b.generation(),event.connectionGeneration());
        assertEquals(b.actor().binding().lineage(),event.authorityId());
        assertEquals(a.actor().user(),event.sender());
        assertFalse(event.toString().contains("v=0"));
        assertTrue(relay.admit(active,a,b,raw).isEmpty());
        var response=new DirectCallSignals.Input(call,room,b.actor().binding().lineage(),b.generation(),
            UUID.randomUUID(),Kind.ANSWER,"v=0",null);
        assertThrows(DirectRestErrors.Failure.class,()->relay.admit(active,replaced,a,response));
        assertEquals(4,relay.admit(active,b,a,response).orElseThrow().revision());
        var trickle=new DirectCallSignals.Input(call,room,a.actor().binding().lineage(),a.generation(),
            UUID.randomUUID(),Kind.ICE,null,new DirectCallSignals.Ice(null,0,"candidate:1"));
        assertEquals(5,relay.admit(active,a,b,trickle).orElseThrow().revision());
        relay.retire();
        assertThrows(DirectRestErrors.Failure.class,()->relay.admit(active,a,b,trickle));
      }
      var offer=new Step(negotiation,UUID.randomUUID(),Kind.OFFER,a,b,"1".repeat(64));
      var answer=new Step(negotiation,UUID.randomUUID(),Kind.ANSWER,b,a,"2".repeat(64));
      assertThrows(DirectRestErrors.Failure.class,()->gate.advance(active,answer));
      assertTrue(gate.advance(active,offer));
      assertFalse(gate.advance(active,offer));
      assertThrows(DirectRestErrors.Failure.class,()->gate.advance(active,
          new Step(negotiation,offer.operation(),Kind.OFFER,a,b,"4".repeat(64))));
      assertThrows(DirectRestErrors.Failure.class,()->gate.advance(active,
          new Step(negotiation,UUID.randomUUID(),Kind.ANSWER,replaced,a,"2".repeat(64))));
      assertTrue(gate.advance(active,answer));
      assertTrue(gate.advance(active,new Step(negotiation,UUID.randomUUID(),Kind.ICE,a,b,"3".repeat(64))));
      assertThrows(DirectRestErrors.Failure.class,()->gate.advance(active,
          new Step(negotiation,UUID.randomUUID(),Kind.ICE,a,b,"5".repeat(64))));
      gate.retire();
      assertThrows(DirectRestErrors.Failure.class,()->gate.advance(active,answer));
    }
  }

  @Test void database() throws Exception {
    try(var pg=new PostgreSQLContainer<>("postgres:16.16-alpine")) {
      pg.start();
      var ds=new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());
      var db=new JdbcTemplate(ds);
      var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
      db.execute("create table users(id uuid primary key); create table conversations(id uuid primary key)");
      new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
          new org.springframework.core.io.ClassPathResource("package2/V20261222_505__calls.sql")).execute(ds);
      db.execute("""
          create schema nexa_auth_candidate;
          create table nexa_auth_candidate.sessions(id uuid,user_id uuid,revoked_at timestamptz,absolute_expires_at timestamptz);
          create table nexa_auth_candidate.accounts(user_id uuid,enabled boolean);
          create schema nexa_relationship_candidate;
          create table nexa_relationship_candidate.direct_authority_grants(id uuid,conversation_id uuid,
              pair_id uuid,actor_is_low boolean,lifecycle text);
          create table nexa_relationship_candidate.relationship_pairs(id uuid,account_low uuid,account_high uuid);
          create table nexa_relationship_candidate.direct_disclosure_policies(pair_id uuid,actor_is_low boolean,
              history_revision bigint,history_visible boolean,metadata_visible boolean);
          create table group_candidate_membership_periods(id uuid,conversation_id uuid,user_id uuid,
              ended_at timestamptz,visibility_revision bigint);
          create table conversation_members(user_id uuid,conversation_id uuid,status text);
          """);
      db.execute("create table p2_group_closures(conversation_id uuid primary key)");
      db.execute(new org.springframework.core.io.ClassPathResource("package2/V20261222_510__call_retirement.sql")
          .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
      var ledger=new Ledger(db);
      for(boolean group:new boolean[]{false,true}) {
        var room=UUID.randomUUID();
        db.update("insert into conversations values(?)",room);
        var a=new Actor(UUID.randomUUID(),UUID.randomUUID(),new Binding(room,UUID.randomUUID(),1),group);
        var b=new Actor(UUID.randomUUID(),UUID.randomUUID(),new Binding(room,UUID.randomUUID(),1),group);
        db.update("insert into users values(?),(?)",a.user(),b.user());
        for(var actor:java.util.List.of(a,b)) {
          db.update("insert into nexa_auth_candidate.accounts values(?,true)",actor.user());
          db.update("insert into nexa_auth_candidate.sessions values(?,?,null,now()+interval '1 hour')",actor.session(),actor.user());
          if(group) {
            db.update("insert into group_candidate_membership_periods values(?,?,?,null,1)",actor.binding().lineage(),room,actor.user());
            db.update("insert into conversation_members values(?,?,'ACTIVE')",actor.user(),room);
          } else {
            db.update("insert into nexa_relationship_candidate.direct_authority_grants values(?,?,?,?,'ACTIVE')",
                actor.binding().lineage(),room,room,actor.equals(a));
            db.update("insert into nexa_relationship_candidate.direct_disclosure_policies values(?,?,1,true,true)",room,actor.equals(a));
          }
        }
        if(!group) db.update("insert into nexa_relationship_candidate.relationship_pairs values(?,?,?)",room,a.user(),b.user());
        if(!group)tx.executeWithoutResult(status->{
          var requested=UUID.randomUUID();
          var direct=new Command(UUID.randomUUID(),requested,Action.INVITE,Mode.VIDEO);
          assertEquals(requested,ledger.apply(a,direct,30).id());
          assertEquals(requested,ledger.apply(a,direct,30).id());
          assertThrows(DirectRestErrors.Failure.class,()->ledger.apply(a,
              new Command(direct.operation(),UUID.randomUUID(),Action.INVITE,Mode.VIDEO),30));
          status.setRollbackOnly();
        });
        var invite=new Command(UUID.randomUUID(),null,Action.INVITE,Mode.VIDEO);
        var call=tx.execute(s->ledger.apply(a,invite,30));
        assertEquals(call,tx.execute(s->ledger.apply(a,invite,30)));
        assertTrue(tx.execute(s->ledger.history(b,null,null,10)).isEmpty());
        var accept=new Command(UUID.randomUUID(),call.id(),group?Action.JOIN:Action.ACCEPT,Mode.VIDEO);
        db.update("update nexa_auth_candidate.sessions set revoked_at=now() where id=?",a.session());
        assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.apply(b,accept,30)));
        db.update("update nexa_auth_candidate.sessions set revoked_at=null where id=?",a.session());
        var active=tx.execute(s->ledger.apply(b,accept,30));
        assertEquals(active,tx.execute(s->ledger.signalScope(a,b,call.id())));
        var c=new Actor(UUID.randomUUID(),UUID.randomUUID(),b.binding(),group);
        assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.signalScope(a,c,call.id())));
        if(!group){
          var clock=java.time.Clock.systemUTC();
          var issuer=new TurnLease(java.util.List.of(java.net.URI.create("stun:localhost:3478"),
              java.net.URI.create("turns:localhost:5349")),new byte[32],clock,java.time.Duration.ofMinutes(2),
              (u,s,id)->u.equals(a.user()) && s.equals(a.session()) && id.equals(call.id()));
          var expiry=clock.instant().plusSeconds(45);
          var lease=tx.execute(s->ledger.directLease(a,b,call.id(),expiry,issuer));
          assertTrue(lease.issuedAt().isBefore(lease.expiresAt()));
          assertFalse(lease.expiresAt().isAfter(expiry));
          assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.directLease(a,c,call.id(),expiry,issuer)));
          db.update("update nexa_auth_candidate.sessions set revoked_at=now() where id=?",b.session());
          assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.directLease(a,b,call.id(),expiry,issuer)));
          db.update("update nexa_auth_candidate.sessions set revoked_at=null where id=?",b.session());
        }
        String retire=group?"update group_candidate_membership_periods set ended_at=now() where id=?":
            "update nexa_relationship_candidate.direct_authority_grants set lifecycle='RETIRED' where id=?";
        assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->{
          db.update(retire,b.binding().lineage());
          return ledger.signalScope(a,b,call.id());
        }));
        assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->{
          db.update("update nexa_auth_candidate.sessions set revoked_at=now() where id=?",b.session());
          return ledger.signalScope(a,b,call.id());
        }));
        if(group) {
          tx.executeWithoutResult(status->{
            db.update("insert into p2_group_closures values(?)",room);
            assertEquals("ENDED",db.queryForObject("select state from p2_call where id=?",String.class,call.id()));
            assertEquals(0,db.queryForObject("select count(*) from p2_participant where call_id=? and departed is null",Integer.class,call.id()));
            assertThrows(DirectRestErrors.Failure.class,()->ledger.signalScope(a,b,call.id()));
            status.setRollbackOnly();
          });
          assertNotNull(tx.execute(s->ledger.signalScope(a,b,call.id())));
        }
        assertNotNull(active.answered());
        assertEquals(State.ACCEPTED,active.state());
        var stale=new Actor(b.user(),b.session(),new Binding(room,UUID.randomUUID(),2),group);
        assertTrue(tx.execute(s->ledger.history(stale,null,null,10)).isEmpty());
        assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.apply(stale,
            new Command(UUID.randomUUID(),call.id(),Action.HANGUP,Mode.VIDEO),30)));
        var end=tx.execute(s->ledger.apply(a,new Command(UUID.randomUUID(),call.id(),Action.HANGUP,Mode.VIDEO),30));
        assertEquals(State.ENDED,end.state());
        assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.signalScope(a,b,call.id())));
        assertEquals(end,tx.execute(s->ledger.apply(b,accept,30)));
        var cutoff=end.ended().plus(java.time.Duration.ofDays(90));
        tx.executeWithoutResult(status->{
          ledger.prune(java.time.Clock.fixed(cutoff.minusMillis(1),java.time.ZoneOffset.UTC));
          assertEquals(1,db.queryForObject("select count(*) from p2_call where id=?",Integer.class,call.id()));
          ledger.prune(java.time.Clock.fixed(cutoff,java.time.ZoneOffset.UTC));
          assertEquals(0,db.queryForObject("select count(*) from p2_call where id=?",Integer.class,call.id()));
          status.setRollbackOnly();
        });
        assertTrue(tx.execute(s->ledger.history(a,end.started(),end.id(),10)).isEmpty());
        var other=tx.execute(s->ledger.apply(a,new Command(UUID.randomUUID(),null,Action.INVITE,Mode.VOICE),30));
        // Model two consecutive calls without relying on host clock resolution or UUID tie order.
        db.update("""
            update p2_call set started=statement_timestamp()-interval '2 minutes',
                answered=statement_timestamp()-interval '110 seconds',ended=statement_timestamp()-interval '90 seconds',
                deadline=statement_timestamp()-interval '90 seconds' where id=?
            """,end.id());
        db.update("""
            update p2_call set started=statement_timestamp()-interval '60 seconds',
                deadline=statement_timestamp()-interval '30 seconds' where id=?
            """,other.id());
        assertEquals(other.id(),tx.execute(s->ledger.history(a,null,null,1)).getFirst().id());
        assertEquals(State.MISSED,tx.execute(s->ledger.history(a,null,null,1)).getFirst().state());
        var cancelled=tx.execute(s->ledger.apply(a,new Command(UUID.randomUUID(),null,Action.INVITE,Mode.VOICE),30));
        tx.execute(s->ledger.apply(a,new Command(UUID.randomUUID(),cancelled.id(),Action.CANCEL,Mode.VOICE),30));
        var late=assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.apply(b,
            new Command(UUID.randomUUID(),cancelled.id(),group?Action.JOIN:Action.ACCEPT,Mode.VOICE),30)));
        assertEquals(DirectRestErrors.NOT_FOUND,late.error());
        assertEquals(2L,db.queryForObject("select revision from p2_call where id=?",Long.class,cancelled.id()));
        var race=tx.execute(s->ledger.apply(a,new Command(UUID.randomUUID(),null,Action.INVITE,Mode.VOICE),30));
        var barrier=new java.util.concurrent.CyclicBarrier(2);
        try(var threads=java.util.concurrent.Executors.newFixedThreadPool(2)) {
          var answers=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
          for(var peer:java.util.List.of(a,b)) answers.add(threads.submit(()->{
            barrier.await(5,java.util.concurrent.TimeUnit.SECONDS);
            try {
              tx.execute(s->ledger.apply(peer,new Command(UUID.randomUUID(),race.id(),
                  peer.equals(a)?Action.CANCEL:(group?Action.JOIN:Action.ACCEPT),Mode.VOICE),30));
              return true;
            } catch(DirectRestErrors.Failure denied) {
              assertEquals(DirectRestErrors.NOT_FOUND,denied.error());
              return false;
            }
          }));
          assertNotEquals(answers.get(0).get(),answers.get(1).get());
        }
        assertEquals(2L,db.queryForObject("select revision from p2_call where id=?",Long.class,race.id()));
      }
    }
  }
}
