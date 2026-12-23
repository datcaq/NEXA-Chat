package com.nexa.chat.backend.messaging;

import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.security.core.Authentication;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;

/** Actor's own contribution only. Never include a peer without an approved disclosure policy. */
final class Reactions {
  private final InboxHost host;
  private final NamedParameterJdbcTemplate db;
  private static final String KEY="actor=:actor and conversation_id=:conversation and message_id=:message"
      +" and lineage=:lineage and visibility=:visibility";
  private static final Set<String> VALUES=Set.of("\u2764\ufe0f","\ud83d\ude06","\ud83d\ude2e","\ud83d\ude22","\ud83d\ude21","\ud83d\udc4d");
  record View(String mine,long revision) {
    Map<String,Integer> visibleCounts() { return mine==null ? Map.of() : Map.of(mine,1); }
  }
  record Event(UUID id,long revision) {}
  static final class Conflict extends RuntimeException {}

  Reactions(InboxHost host) {
    this.host=host;
    db=new NamedParameterJdbcTemplate(host.storage());
  }

  private <T> T visible(Authentication auth,Target scope,UUID message,
                         java.util.function.Function<MapSqlParameterSource,T> work) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(id,row)->{
      var p=RecipientProgress.params(id,row).addValue("message",message);
      if (db.queryForList("select id from ("+RecipientProgress.visible(row)+") v where id=:message",
          p,UUID.class).isEmpty()) throw NOT_FOUND.failure();
      return work.apply(p);
    });
  }

  // Only compare server-side witnesses. Never send a peer revision, actor or roster.
  record Witness(long own, long peer, long summary, String admittedTitle, UUID invitation, long callRevision,String avatarWitness) {
    Witness(long own,long peer,long summary,String title,UUID invitation,long rev) {
      this(own,peer,summary,title,invitation,rev,null);
    }
    Witness(long own, long peer, long summary, String title) { this(own, peer, summary, title, null, 0); }
    Witness(long own, long peer, long summary) { this(own, peer, summary, null); }
    @Override public String toString() { return "Witness[redacted]"; }
    boolean changedFrom(Witness previous) {
      return !java.util.Objects.equals(avatarWitness,previous.avatarWitness()) || previous.own()!=own || previous.peer()!=peer
          || !java.util.Objects.equals(admittedTitle, previous.admittedTitle())
          || !java.util.Objects.equals(invitation, previous.invitation()) || callRevision!=previous.callRevision();
    }
  }
  Witness witness(UUID actor, InboxProjection.Row row) {
    String peers="DIRECT".equals(row.type()) ? """
          select coalesce(sum(r.revision),0) from candidate_reaction r
          join visible v on v.id=r.message_id
            join direct_text_messages m on m.id=r.message_id and m.conversation_id=r.conversation_id
            join nexa_relationship_candidate.direct_authority_grants g on g.id=r.lineage
              and g.lifecycle='ACTIVE' and g.conversation_id=r.conversation_id
            join nexa_relationship_candidate.relationship_pairs p on p.id=g.pair_id
              and r.actor=case when g.actor_is_low then p.account_low else p.account_high end
            join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=g.pair_id
              and d.actor_is_low=g.actor_is_low and d.history_revision=r.visibility and d.history_visible and d.metadata_visible
            where r.actor<>:actor and r.conversation_id=:conversation
              and exists(select 1 from nexa_relationship_candidate.direct_history_intervals i
                where i.pair_id=g.pair_id and i.actor_is_low=g.actor_is_low and i.closed_revision is null
                and i.conversation_id=:conversation and m.server_sequence between i.first_sequence and i.last_sequence)
          """ : "select 0";
    String sql="with visible as ("+RecipientProgress.visible(row)+") select "+"""
        (select coalesce(sum(r.revision),0) from candidate_reaction r join visible v on v.id=r.message_id
         where r.conversation_id=:conversation and r.actor=:actor and r.lineage=:lineage and r.visibility=:visibility),
        (PEER_SQL),
        coalesce((select revision from premium_read_cursor where actor_id=:actor and conversation_id=:conversation
          and conversation_type=:type and authority_lineage_id=:lineage and visibility_revision=:visibility),1)
        """.replace("PEER_SQL",peers);
    return db.queryForObject(sql,RecipientProgress.params(actor,row),
        (rs,n)->new Witness(rs.getLong(1),rs.getLong(2),rs.getLong(3),row.admittedTitle()));
  }

  private View read(MapSqlParameterSource p) {
    return db.query("select emoji,revision from candidate_reaction where "+KEY,p,
        (rs,n)->new View(rs.getString(1),rs.getLong(2))).stream().findFirst().orElse(new View(null,0));
  }

  View history(Authentication auth,Target scope,UUID message) {
    return visible(auth,scope,message,this::read);
  }

  Event change(Authentication auth,Target scope,UUID message,UUID operation,long expected,String emoji) {
    if (operation==null || expected<0 || emoji!=null && !VALUES.contains(emoji)) throw INVALID_REQUEST.failure();
    return visible(auth,scope,message,p->{
      p.addValue("op",operation).addValue("expected",expected).addValue("emoji",emoji,java.sql.Types.VARCHAR);
      db.queryForObject("select pg_advisory_xact_lock(hashtextextended(cast(:actor as text),94))",p,Object.class);
      var previous=db.query("select event_id,revision,("+KEY+" and expected=:expected and emoji is not distinct from :emoji)"
          +" from candidate_reaction_operation where actor=:actor and operation=:op",p,(rs,n)->{
            if (!rs.getBoolean(3)) throw new Conflict();
            return new Event(rs.getObject(1,UUID.class),rs.getLong(2));
          });
      if (!previous.isEmpty()) return previous.getFirst();
      if (read(p).revision()!=expected) throw new Conflict();
      p.addValue("rev",Math.incrementExact(expected));
      db.update("""
          insert into candidate_reaction(conversation_id,message_id,actor,direct_id,group_id,lineage,visibility,emoji,revision)
          values(:conversation,:message,:actor,case when :type='DIRECT' then :message end,
            case when :type='GROUP' then :message end,:lineage,:visibility,:emoji,:rev)
          on conflict(conversation_id,message_id,actor,lineage,visibility)
          do update set revision=:rev,emoji=:emoji,updated_at=clock_timestamp()
          """,p);
      return db.queryForObject("""
          insert into candidate_reaction_operation(actor,operation,conversation_id,message_id,lineage,visibility,emoji,expected,revision)
          values(:actor,:op,:conversation,:message,:lineage,:visibility,:emoji,:expected,:rev)
          returning event_id,revision
          """,p,(rs,n)->new Event(rs.getObject(1,UUID.class),rs.getLong(2)));
    });
  }

  boolean dispatch(Authentication auth,Target scope,UUID message,Event event,java.util.function.Consumer<Event> sink) {
    return visible(auth,scope,message,p->{
      if (read(p).revision()!=event.revision()) return false;
      if (db.queryForList("select event_id from candidate_reaction_operation where "+KEY+
          " and revision=:rev and event_id=:event",p.addValue("rev",event.revision()).addValue("event",event.id()),
          UUID.class).isEmpty()) return false;
      sink.accept(event);
      return true;
    });
  }
  PremiumLab.Aggregate aggregate(Authentication auth,Target scope,UUID message) {
    return visible(auth,scope,message,p->{
      var own=read(p);
      var counts=new TreeMap<String,String>();
      if(own.mine()!=null) counts.put(own.mine(),"1");
      boolean pair="DIRECT".equals(p.getValue("type"));
      if(pair){
        // Both participants must still hold a grant and see this exact message.
        var peer=db.queryForList("""
            select r.emoji from candidate_reaction r
            join direct_text_messages m on m.id=r.message_id and m.conversation_id=r.conversation_id
            join nexa_relationship_candidate.direct_authority_grants g on g.id=r.lineage
              and g.lifecycle='ACTIVE' and g.conversation_id=r.conversation_id
            join nexa_relationship_candidate.relationship_pairs p on p.id=g.pair_id
              and r.actor=case when g.actor_is_low then p.account_low else p.account_high end
            join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=g.pair_id
              and d.actor_is_low=g.actor_is_low and d.history_revision=r.visibility and d.history_visible and d.metadata_visible
            where r.actor<>:actor and r.conversation_id=:conversation and r.message_id=:message and r.emoji is not null
              and exists(select 1 from nexa_relationship_candidate.direct_history_intervals i
                where i.pair_id=g.pair_id and i.actor_is_low=g.actor_is_low and i.closed_revision is null
                and i.conversation_id=:conversation and m.server_sequence between i.first_sequence and i.last_sequence)
            """,p,String.class);
        if(peer.size()>1) throw AUTHORITY_UNAVAILABLE.failure();
        peer.forEach(value->counts.merge(value,"1",(old,one)->"2"));
      }
      return new PremiumLab.Aggregate(message,Long.toString(own.revision()),own.mine(),counts,pair?"DIRECT_VISIBLE":"SELF_ONLY");
    });
  }
}
