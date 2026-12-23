package com.nexa.chat.backend.messaging;

import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;

/** Isolated candidate. No controller or socket registration. */
final class PremiumEvents {
  private final InboxHost host;
  private final NamedParameterJdbcTemplate db;

  PremiumEvents(InboxHost host) {
    this.host = host;
    db = new NamedParameterJdbcTemplate(host.storage());
  }

  static boolean negotiated(List<String> offered, String selected) {
    return "nexa.premium.v1".equals(selected) && List.of(selected).equals(offered);
  }

  record Delivery(UUID eventId, long revision, UUID message) {}
  List<Delivery> pending(Authentication auth, Target scope, long after) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row) -> {
      if (!row.type().equals("DIRECT")) return List.of();
      return db.query("with visible as ("+RecipientProgress.visible(row)+") "+"""
          select e.event_id,e.revision,e.message_id from candidate_delivery e
          join visible v on v.id=e.message_id and v.sender_id<>:actor
          where e.actor_id=:actor and e.conversation_id=:conversation and e.lineage=:lineage
          and e.visibility=:visibility and e.revision>:after order by e.revision limit 128
          """,RecipientProgress.params(actor,row).addValue("after",after),
          (rs,n)->new Delivery(rs.getObject(1,UUID.class),rs.getLong(2),rs.getObject(3,UUID.class)));
    });
  }

  // One subscription per authenticated socket and authority generation. Resume from REST on reconnect.
  final class Subscription {
    private final Authentication auth;
    private final Target scope;
    private long delivered;
    private final Map<String,Long> read = new HashMap<>();
    Subscription(Authentication auth,Target scope,List<String> offered,String selected) {
      if (!negotiated(offered,selected)) throw INVALID_REQUEST.failure();
      this.auth=auth;
      this.scope=scope;
    }
    synchronized boolean emit(Delivery event,java.util.function.Consumer<Delivery> sink) {
      if (event.revision()<=delivered) return false;
      return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)-> {
        if (!row.type().equals("DIRECT")) return false;
        boolean valid=Boolean.TRUE.equals(db.queryForObject("with visible as ("+RecipientProgress.visible(row)+") "+"""
            select exists(select 1 from candidate_delivery e join visible v on v.id=e.message_id
              where v.sender_id<>:actor and e.actor_id=:actor and e.conversation_id=:conversation
              and e.lineage=:lineage and e.visibility=:visibility and e.event_id=:event
              and e.revision=:rev and e.message_id=:message)
            """,RecipientProgress.params(actor,row).addValue("event",event.eventId())
            .addValue("rev",event.revision()).addValue("message",event.message()),Boolean.class));
        if (!valid) return false;
        sink.accept(event);
        delivered=event.revision();
        return true;
      });
    }

    synchronized boolean emit(RecipientProgress.Change change,java.util.function.Consumer<RecipientProgress.Change> sink) {
      if (change.revision()<=read.getOrDefault(change.kind(),0L)) return false;
      if (!new RecipientProgress(host).dispatch(auth,scope,change,sink)) return false;
      read.put(change.kind(),change.revision());
      return true;
    }
  }

  // Only an original DIRECT sender may reconcile. No actor identities in the result.
  enum Status { UNKNOWN, DELIVERED, SEEN }

  // Wire shape stays compatible with the TV2 lab parser. State is derived, never inferred from SEND.
  record Evidence(UUID messageId, java.time.Instant deliveredAt, java.time.Instant readAt) {
    Status status() {
      return readAt != null ? Status.SEEN : deliveredAt != null ? Status.DELIVERED : Status.UNKNOWN;
    }
  }

  Evidence evidence(Authentication auth, Target scope, UUID message) {
    return summarize(message,facts(auth,scope,message));
  }

  static Evidence summarize(UUID message,List<Fact> facts) {
    java.time.Instant delivered = null, read = null;
    for (var fact : facts) {
      if ("READ".equals(fact.kind())) read = fact.at();
      if ("DELIVERED".equals(fact.kind())) delivered = fact.at();
    }
    return new Evidence(message, delivered, read);
  }

  record Fact(String kind,java.time.Instant at) {}
  List<String> states(Authentication auth,Target scope,UUID message) {
    return facts(auth,scope,message).stream().map(Fact::kind).toList();
  }
  List<Fact> facts(Authentication auth,Target scope,UUID message) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      return facts(actor,row,message);
    });
  }

  Evidence current(UUID actor,InboxProjection.Row row,UUID message) {
    return summarize(message,facts(actor,row,message));
  }

  private List<Fact> facts(UUID actor,InboxProjection.Row row,UUID message) {
      if (!row.type().equals("DIRECT")) throw NOT_FOUND.failure();
      // Never collapse a concealed message into an authorized UNKNOWN response.
      var params = RecipientProgress.params(actor,row).addValue("message",message);
      if (!Boolean.TRUE.equals(db.queryForObject("with visible as ("+RecipientProgress.visible(row)+") "
          +"select exists(select 1 from visible where id=:message and sender_id=:actor)",params,Boolean.class)))
        throw NOT_FOUND.failure();
      return db.query("with visible as ("+RecipientProgress.visible(row)+") "+"""
          select distinct r.kind,r.recorded_at from visible v
          join direct_text_messages m on m.id=v.id and m.authority_binding=:lineage
          join premium_recipient_receipt r on r.conversation_id=:conversation and r.message_id=v.id
            and r.conversation_type='DIRECT' and r.actor_id<>:actor
          join nexa_relationship_candidate.direct_authority_grants g on g.id=r.authority_lineage_id
            and g.lifecycle='ACTIVE' and g.conversation_id=:conversation
          join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=g.pair_id
            and d.actor_is_low=g.actor_is_low and d.metadata_visible and d.history_visible
            and d.history_revision=r.visibility_revision
          join nexa_relationship_candidate.direct_history_intervals i on i.pair_id=g.pair_id
            and i.actor_is_low=g.actor_is_low and i.conversation_id=:conversation and i.closed_revision is null
            and v.server_sequence between i.first_sequence and i.last_sequence
          where v.id=:message and v.sender_id=:actor and (r.kind='DELIVERED' or exists(
            select 1 from premium_read_cursor c where c.actor_id=r.actor_id
              and c.conversation_id=r.conversation_id and c.authority_lineage_id=g.id
              and c.visibility_revision=r.visibility_revision and c.read_through_sequence>=v.server_sequence))
          order by r.kind
          """,RecipientProgress.params(actor,row).addValue("message",message),(rs,n)->new Fact(rs.getString(1),rs.getTimestamp(2).toInstant()));
  }

  record HistoryEntry(@com.fasterxml.jackson.annotation.JsonUnwrapped DirectRestContracts.TextMessage message,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      Evidence receipt) {}

  DirectRestContracts.Page<HistoryEntry> project(Authentication auth,Target scope,
      DirectRestContracts.Page<DirectRestContracts.TextMessage> page) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      if (!row.type().equals("DIRECT")) throw NOT_FOUND.failure();
      return new DirectRestContracts.Page<>(page.items().stream().map(item ->
          new HistoryEntry(item,actor.equals(item.senderId()) ?
              summarize(item.messageId(),facts(actor,row,item.messageId())) : null)).toList(),page.nextCursor());
    });
  }
}
