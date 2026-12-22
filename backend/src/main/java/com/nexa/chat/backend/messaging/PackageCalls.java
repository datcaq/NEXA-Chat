package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

/** Internal only. No socket registration until bilateral calling negotiation is specified. */
@Component
@Profile("serving-candidate & !prod & !production")
@ConditionalOnProperty(name="nexa.package2.calls.enabled",havingValue="true")
class PackageCalls {
  enum Action { INVITE, ACCEPT, REJECT, CANCEL, JOIN, LEAVE, HANGUP }
  enum Mode { VOICE, VIDEO }
  enum State { RINGING, ACCEPTED, REJECTED, CANCELLED, ENDED, MISSED, FAILED }
  record Binding(UUID room,UUID lineage,long visibility) {}
  record Actor(UUID user,UUID session,Binding binding,boolean group) {}
  record Snapshot(UUID id,Mode mode,State state,long revision,Instant started,Instant answered,Instant ended) {}
  record Command(UUID operation,UUID call,Action action,Mode mode) {}
  private final InboxHost host;
  private final PersistentDirectRestPolicy policy;
  private final Ledger ledger;
  Ledger ledger(){return ledger;}
  private final int ringSeconds;

  PackageCalls(InboxCandidateController inbox, PlatformTransactionManager tx, TransactionSessionFence sessions,
      @org.springframework.beans.factory.annotation.Value("${nexa.package2.calls.ring-seconds}") int seconds) {
    if(seconds!=30) throw new IllegalArgumentException();
    ringSeconds=seconds;
    host=inbox.host();
    policy=new PersistentDirectRestPolicy(host.storage(),tx,sessions);
    ledger=new Ledger(host.storage());
  }

  @org.springframework.transaction.annotation.Transactional
  public int pruneTerminalBatch() { return ledger.prune(Clock.systemUTC()); }

  <T> T admitted(Authentication auth,Binding binding,java.util.function.Function<Actor,T> work) {
    var principal=DirectVerifiedPrincipal.from(auth);
    return host.withScope(auth,binding.room(),binding.lineage(),binding.visibility(),(user,row)->{
      boolean group="GROUP".equals(row.type());
      if(!group) {
        var pair=new DirectMessageStore(host.storage()).findPair(binding.room()).orElseThrow(NOT_FOUND::failure);
        policy.requireActiveGrant(principal,pair,binding.lineage());
      }
      return work.apply(new Actor(user,principal.sessionId(),binding,group));
    });
  }
  Snapshot change(Authentication auth,Binding binding,Command command) {
    return admitted(auth,binding,a->ledger.apply(a,command,ringSeconds));
  }
  List<Snapshot> history(Authentication auth,Binding binding,Instant before,UUID tie,int limit) {
    return admitted(auth,binding,a->ledger.history(a,before,tie,limit));
  }

  // Both endpoints must come from server-held subscriptions. Run this at enqueue and
  // again at delivery. Never treat this snapshot as a reusable grant.
  Snapshot signalScope(Authentication auth,Binding binding,UUID call,Actor other) {
    return admitted(auth,binding,actor->ledger.signalScope(actor,other,call));
  }

  // Both endpoints are server-held. Revalidate again on the recipient before writing.
  Optional<DirectCallSignals.Event> admitSignal(Authentication auth,CallNegotiation.Endpoint source,
      CallNegotiation.Endpoint destination,DirectCallSignals stream,DirectCallSignals.Input input) {
    return admitted(auth,source.actor().binding(),actor->{
      if(actor.group() || !actor.equals(source.actor()))throw NOT_FOUND.failure();
      var current=ledger.signalScope(actor,destination.actor(),input.callId());
      return stream.admit(current,source,destination,input);
    });
  }

  // The peer must come from the server subscription registry, never from a caller DTO.
  TurnLease.Lease directLease(Authentication auth,Binding binding,UUID call,Actor peer,TurnLease issuer) {
    var principal=DirectVerifiedPrincipal.from(auth);
    return admitted(auth,binding,a->ledger.directLease(a,peer,call,principal.expiresAt(),issuer));
  }

  static State transition(State state,Action action,boolean group,boolean owner,boolean member) {
    if(state==State.RINGING) {
      if(owner && member && action==Action.CANCEL) return State.CANCELLED;
      if(!owner && !member && action==(group?Action.JOIN:Action.ACCEPT)) return State.ACCEPTED;
      if(!group && !owner && !member && action==Action.REJECT) return State.REJECTED;
    } else if(state==State.ACCEPTED) {
      if(group && !member && !owner && action==Action.JOIN) return State.ACCEPTED;
      if(member && action==Action.HANGUP && (!group || owner)) return State.ENDED;
      if(group && member && !owner && action==Action.LEAVE) return State.ACCEPTED;
    }
    throw NOT_FOUND.failure();
  }

  /** Caller owns authenticated session, pair or membership locks, then transaction. */
  static final class Ledger {
    private final JdbcTemplate db;
    Ledger(JdbcTemplate db) { this.db=db; }
    private static final org.springframework.jdbc.core.RowMapper<Snapshot> READ=(rs,n)->new Snapshot(
        rs.getObject("id",UUID.class),Mode.valueOf(rs.getString("mode")),State.valueOf(rs.getString("state")),
        rs.getLong("revision"),rs.getTimestamp("started").toInstant(),
        rs.getTimestamp("answered")==null?null:rs.getTimestamp("answered").toInstant(),
        rs.getTimestamp("ended")==null?null:rs.getTimestamp("ended").toInstant());

    // Only terminal metadata. Row locks serialize parallel workers and prevent partial deletion.
    int prune(Clock clock) {
      if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
        throw new IllegalStateException();
      var ids=db.queryForList("""
          select id from p2_call where ended<=? order by ended,id limit 100 for update skip locked
          """,UUID.class,java.sql.Timestamp.from(clock.instant().minus(Duration.ofDays(90))));
      for(UUID id:ids) {
        db.update("delete from p2_call_op where call_id=?",id);
        db.update("delete from p2_participant where call_id=?",id);
        db.update("delete from p2_call where id=? and ended is not null",id);
      }
      return ids.size();
    }

    void lock(UUID room) {
      if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
        throw new IllegalStateException();
      db.query("select pg_advisory_xact_lock(hashtextextended(?::text,505))",rs->{},room);
      db.update("""
          update p2_call set state='MISSED',ended=deadline,revision=revision+1
          where room=? and state='RINGING' and deadline<=clock_timestamp()
          """,room);
    }
    boolean current(Actor actor) {
      var b=actor.binding();
      String eligibility=actor.group()?"""
          select from group_candidate_membership_periods g
          join conversation_members c using(conversation_id,user_id)
          where g.conversation_id=? and g.id=? and g.user_id=s.user_id
            and c.status='ACTIVE' and g.ended_at is null and g.visibility_revision=?
          """:"""
          select from nexa_relationship_candidate.direct_authority_grants g
          join nexa_relationship_candidate.relationship_pairs p on p.id=g.pair_id
          join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=g.pair_id
            and d.actor_is_low=g.actor_is_low
          where g.conversation_id=? and g.id=? and g.lifecycle='ACTIVE'
            and s.user_id=case when g.actor_is_low then p.account_low else p.account_high end
            and d.history_revision=? and d.history_visible and d.metadata_visible
          """;
      return Boolean.TRUE.equals(db.queryForObject("""
          select exists(select from nexa_auth_candidate.sessions s
          join nexa_auth_candidate.accounts a using(user_id)
          where s.id=? and s.user_id=? and a.enabled and s.revoked_at is null
            and s.absolute_expires_at>clock_timestamp() and exists(
          """+eligibility+"))",Boolean.class,actor.session(),actor.user(),b.room(),b.lineage(),b.visibility()));
    }

    boolean participates(UUID id,Actor actor) {
      var b=actor.binding();
      return Boolean.TRUE.equals(db.queryForObject("""
          select exists(select from p2_participant where call_id=? and actor=? and session_id=?
              and lineage=? and visibility=? and departed is null)
          """,Boolean.class,id,actor.user(),actor.session(),b.lineage(),b.visibility())) && current(actor);
    }

    Snapshot signalScope(Actor actor,Actor other,UUID id) {
      var room=actor.binding().room();
      if(actor.user().equals(other.user()) || !room.equals(other.binding().room()) ||
          actor.group()!=other.group()) throw NOT_FOUND.failure();
      lock(room);
      var call=db.query("select * from p2_call where room=? and id=? and lane=? and state='ACCEPTED'",
          READ,room,id,actor.group()?"GROUP":"DIRECT").stream().findFirst().orElseThrow(NOT_FOUND::failure);
      if(!participates(id,actor) || !participates(id,other)) throw NOT_FOUND.failure();
      return call;
    }

    TurnLease.Lease directLease(Actor actor,Actor peer,UUID call,Instant tokenExpiry,TurnLease issuer) {
      if(actor.group() || tokenExpiry==null)throw NOT_FOUND.failure();
      signalScope(actor,peer,call);
      var expiry=db.queryForObject("""
          select absolute_expires_at from nexa_auth_candidate.sessions
          where id=? and user_id=? and revoked_at is null
          """,java.sql.Timestamp.class,actor.session(),actor.user()).toInstant();
      try {
        return issuer.issue(actor.user(),actor.session(),call,expiry.isBefore(tokenExpiry)?expiry:tokenExpiry);
      } catch(SecurityException denied) {
        throw NOT_FOUND.failure();
      } catch(java.security.GeneralSecurityException unavailable) {
        throw UNAVAILABLE.failure();
      }
    }

    List<Snapshot> history(Actor actor,Instant before,UUID tie,int limit) {
      if(limit<1 || limit>100 || (before==null)!=(tie==null)) throw INVALID_REQUEST.failure();
      var b=actor.binding();
      lock(b.room());
      return db.query("""
          select c.* from p2_call c where room=? and exists(
            select from p2_participant p where p.call_id=c.id and actor=? and lineage=? and visibility=?)
          and (c.ended is null or c.ended>clock_timestamp()-interval '2160 hours')
          and (?::timestamp with time zone is null or (started,id)<(?,?))
          order by started desc,id desc limit ?
          """,READ,b.room(),actor.user(),b.lineage(),b.visibility(),before==null?null:java.sql.Timestamp.from(before),
          before==null?null:java.sql.Timestamp.from(before),tie,limit);
    }

    // A live transport may disappear for 60 s. A revoked session cannot reconnect.
    // End only the invalid DIRECT call. V510 releases both reservations atomically.
    static final String INVALID_DIRECT_SESSION = """
          exists (select from p2_participant p
            join nexa_auth_candidate.sessions s on s.id=p.session_id and s.user_id=p.actor
            where p.call_id=c.id and p.departed is null
              and (s.revoked_at is not null or s.absolute_expires_at<=clock_timestamp()))
          """;

    // Leases are optional. Retire ledger participants even before the first SFU admission.
    void retireGroup(UUID room, UUID user) {
      record Slot(UUID call, boolean host, Actor actor) {}
      var slots=db.query("""
          select c.id,p.actor=c.initiator,c.room,p.actor,p.session_id,p.lineage,p.visibility
          from p2_call c join p2_participant p on p.call_id=c.id
          where c.lane='GROUP' and c.ended is null and p.departed is null
            and (c.room=? or c.id in (select call_id from p2_participant where actor=? and departed is null))
          order by c.id,p.actor=c.initiator desc,p.actor for update of c
          """,(rs,i)->new Slot(rs.getObject(1,UUID.class),rs.getBoolean(2),
          new Actor(rs.getObject(4,UUID.class),rs.getObject(5,UUID.class),
              new Binding(rs.getObject(3,UUID.class),rs.getObject(6,UUID.class),rs.getLong(7)),true)),room,user);
      for(var slot:slots) {
        if(current(slot.actor()))continue;
        if(slot.host())db.update("""
            update p2_call set state='ENDED',ended=greatest(started,answered,clock_timestamp()),revision=revision+1
            where id=? and ended is null
            """,slot.call());
        else if(db.update("update p2_participant set departed=clock_timestamp() where call_id=? and actor=? and departed is null",
            slot.call(),slot.actor().user())==1)
          db.update("update p2_call set revision=revision+1 where id=? and ended is null",slot.call());
      }
    }

    void releaseInvalidDirect(UUID user) {
      retireGroup(null,user);
      db.update("""
          update p2_call c set state='FAILED', revision=revision+1,
            ended=greatest(clock_timestamp(), c.started, c.answered)
          where c.lane='DIRECT' and c.ended is null
            and c.id in (select call_id from p2_participant where actor=? and departed is null)
            and
          """ + INVALID_DIRECT_SESSION,user);
    }

    // Shared by the REST read and the metadata-only WSS invalidation witness.
    Snapshot groupInvitation(Actor actor) {
      if (!actor.group()) throw NOT_FOUND.failure();
      UUID room = actor.binding().room();
      lock(room);
      return visibleGroupCall(actor);
    }

    Snapshot visibleGroupCall(Actor actor) {
      if (!actor.group() || !current(actor)) throw NOT_FOUND.failure();
      UUID room = actor.binding().room();
      var call = db.query("""
          select c.* from p2_call c where c.room=? and c.lane='GROUP' and c.ended is null
          and (c.state='ACCEPTED' or c.deadline>clock_timestamp())
          and not exists(select from p2_group_closures where conversation_id=c.room)
          and not exists(select from p2_participant p where p.call_id=c.id and p.actor=?
            and (p.departed is not null or p.session_id<>? or p.lineage<>? or p.visibility<>?))
          """, READ, room, actor.user(), actor.session(), actor.binding().lineage(), actor.binding().visibility())
          .stream().findFirst().orElseThrow(NOT_FOUND::failure);
      requireInitiator(actor, call.id());
      return call;
    }

    void requireInitiator(Actor actor, UUID id) {
      var initiator=db.query("""
          select p.actor,p.session_id,p.lineage,p.visibility from p2_participant p
          join p2_call c on c.id=p.call_id and c.initiator=p.actor
          where c.id=? and c.room=? and p.departed is null
          """,(rs,n)->new Actor(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
              new Binding(actor.binding().room(),rs.getObject(3,UUID.class),rs.getLong(4)),actor.group()),
          id, actor.binding().room()).stream().findFirst().orElseThrow(NOT_FOUND::failure);
      if(!current(initiator)) throw NOT_FOUND.failure();
    }

    Snapshot apply(Actor actor,Command cmd,int seconds) {
      var b=actor.binding();
      lock(b.room());
      if(cmd.operation()==null || cmd.mode()==null || cmd.action()==null ||
          (cmd.action()!=Action.INVITE && cmd.call()==null) ||
          (actor.group() && cmd.action()==Action.INVITE && cmd.call()!=null)) throw INVALID_REQUEST.failure();
      if(actor.group() && Boolean.TRUE.equals(db.queryForObject(
          "select exists(select from p2_group_closures where conversation_id=?)",Boolean.class,b.room())))
        throw NOT_FOUND.failure();
      var replay=db.query("""
          select c.* from p2_call_op o join p2_call c on c.id=o.call_id
          where o.actor=? and o.operation=? and o.binding=? and o.visibility=? and o.session_id=?
          and c.room=? and c.mode=? and o.action=? and (?::uuid is null or o.call_id=?)
          """,READ,actor.user(),cmd.operation(),b.lineage(),b.visibility(),actor.session(),b.room(),
          cmd.mode().name(),cmd.action().name(),cmd.call(),cmd.call());
      if(!replay.isEmpty()) return replay.getFirst();
      if(Boolean.TRUE.equals(db.queryForObject("select exists(select from p2_call_op where actor=? and operation=?)",
          Boolean.class,actor.user(),cmd.operation()))) throw IDEMPOTENCY_CONFLICT.failure();
      if (actor.group() && (cmd.action()==Action.INVITE || cmd.action()==Action.JOIN))
        releaseInvalidDirect(actor.user());
      if (actor.group()) retireGroup(b.room(),null);
      UUID id=cmd.call();
      if(cmd.action()==Action.INVITE) {
        if(id==null) id=UUID.randomUUID();
        if(db.update("""
            insert into p2_call(id,room,lane,mode,initiator,state,deadline)
            values(?,?,?,?,?,'RINGING',clock_timestamp()+make_interval(secs=>?)) on conflict do nothing
            """,id,b.room(),actor.group()?"GROUP":"DIRECT",cmd.mode().name(),actor.user(),seconds)!=1)
          throw REVISION_CONFLICT.failure();
      } else {
        var old=db.query("select * from p2_call where id=? and room=? and mode=? for update",READ,
            id,b.room(),cmd.mode().name()).stream().findFirst().orElseThrow(NOT_FOUND::failure);
        boolean owner=actor.user().equals(db.queryForObject("select initiator from p2_call where id=?",UUID.class,id));
        if (!owner && (cmd.action()==Action.ACCEPT || cmd.action()==Action.JOIN)) {
          requireInitiator(actor, id);
        }
        var matches=db.queryForList("""
            select session_id=? and lineage=? and visibility=? and departed is null
            from p2_participant where call_id=? and actor=?
            """,Boolean.class,actor.session(),b.lineage(),b.visibility(),id,actor.user());
        if(matches.contains(false)) throw NOT_FOUND.failure();
        var next=transition(old.state(),cmd.action(),actor.group(),owner,!matches.isEmpty());
        db.update("""
            update p2_call set state=?,revision=revision+1,
            answered=case when ? then coalesce(answered,greatest(started,clock_timestamp())) else answered end,
            ended=case when ? then greatest(started,answered,clock_timestamp()) else null end where id=?
            """,next.name(),next==State.ACCEPTED,next!=State.ACCEPTED,id);
        if(cmd.action()==Action.LEAVE)
          db.update("update p2_participant set departed=clock_timestamp() where call_id=? and actor=?",id,actor.user());
      }
      if(Set.of(Action.INVITE,Action.JOIN,Action.ACCEPT).contains(cmd.action()))
        if(db.update("insert into p2_participant(call_id,actor,session_id,lineage,visibility) values(?,?,?,?,?) on conflict do nothing",
            id,actor.user(),actor.session(),b.lineage(),b.visibility())!=1) throw REVISION_CONFLICT.failure();
      db.update("insert into p2_call_op(actor,operation,call_id,binding,session_id,visibility,action) values(?,?,?,?,?,?,?)",
          actor.user(),cmd.operation(),id,b.lineage(),actor.session(),b.visibility(),cmd.action().name());
      return db.queryForObject("select * from p2_call where id=?",READ,id);
    }
  }
}
