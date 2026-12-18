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
}
