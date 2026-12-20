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
      var ledger=new Ledger(db);
      for(boolean group:new boolean[]{false,true}) {
        var room=UUID.randomUUID();
        db.update("insert into conversations values(?)",room);
        var a=new Actor(UUID.randomUUID(),UUID.randomUUID(),new Binding(room,UUID.randomUUID(),1),group);
        var b=new Actor(UUID.randomUUID(),UUID.randomUUID(),new Binding(room,UUID.randomUUID(),1),group);
        db.update("insert into users values(?),(?)",a.user(),b.user());
        var invite=new Command(UUID.randomUUID(),null,Action.INVITE,Mode.VIDEO);
        var call=tx.execute(s->ledger.apply(a,invite,30));
        assertEquals(call,tx.execute(s->ledger.apply(a,invite,30)));
        assertTrue(tx.execute(s->ledger.history(b,null,null,10)).isEmpty());
        var accept=new Command(UUID.randomUUID(),call.id(),group?Action.JOIN:Action.ACCEPT,Mode.VIDEO);
        var active=tx.execute(s->ledger.apply(b,accept,30));
        assertNotNull(active.answered());
        assertEquals(State.ACCEPTED,active.state());
        var stale=new Actor(b.user(),b.session(),new Binding(room,UUID.randomUUID(),2),group);
        assertTrue(tx.execute(s->ledger.history(stale,null,null,10)).isEmpty());
        assertThrows(DirectRestErrors.Failure.class,()->tx.execute(s->ledger.apply(stale,
            new Command(UUID.randomUUID(),call.id(),Action.HANGUP,Mode.VIDEO),30)));
        var end=tx.execute(s->ledger.apply(a,new Command(UUID.randomUUID(),call.id(),Action.HANGUP,Mode.VIDEO),30));
        assertEquals(State.ENDED,end.state());
        assertEquals(end,tx.execute(s->ledger.apply(b,accept,30)));
        assertTrue(tx.execute(s->ledger.history(a,end.started(),end.id(),10)).isEmpty());
        var other=tx.execute(s->ledger.apply(a,new Command(UUID.randomUUID(),null,Action.INVITE,Mode.VOICE),30));
        db.update("update p2_call set deadline=clock_timestamp() where id=?",other.id());
        assertEquals(State.MISSED,tx.execute(s->ledger.history(a,null,null,1)).getFirst().state());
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
