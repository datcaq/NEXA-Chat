package com.nexa.chat.backend.messaging;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;

/** Internal disposable persistence. No public read/receipt binding or peer disclosure. */
final class RecipientProgress {
  record Target(UUID conversation, UUID lineage, long visibility) {}
  record State(UUID throughMessageId, long sequence, long revision, long unread) {}
  private final InboxHost host;
  private final NamedParameterJdbcTemplate sql;

  RecipientProgress(InboxHost host) {
    this.host = host;
    this.sql = new NamedParameterJdbcTemplate(host.storage());
  }

  private static final String KEY = """
      actor_id=:actor and conversation_type=:type and conversation_id=:conversation
      and authority_lineage_id=:lineage and visibility_revision=:visibility
      """;
  private static final String VALUES = ":actor,:type,:conversation,:lineage,:visibility";

  static MapSqlParameterSource params(UUID actor, InboxProjection.Row row) {
    return new MapSqlParameterSource("actor", actor).addValue("type", row.type())
        .addValue("conversation", row.conversation()).addValue("lineage", row.lineage())
        .addValue("visibility", row.visibilityRevision())
        .addValue("maximum", row.last() == null ? 0 : row.last().sequence());
  }

  static String visible(InboxProjection.Row row) {
    return row.type().equals("GROUP") ? """
        select m.id,m.server_sequence,m.sender_id from group_candidate_text_messages m
        join group_candidate_membership_periods p on p.conversation_id=m.conversation_id
        where m.conversation_id=:conversation and p.user_id=:actor and p.id=:lineage
          and p.ended_at is null and m.server_sequence between p.first_visible_sequence and :maximum
        """ : """
        select m.id,m.server_sequence,m.sender_id from direct_text_messages m
        where m.conversation_id=:conversation and m.server_sequence<=:maximum and exists (
          select 1 from nexa_relationship_candidate.direct_authority_grants g
          join nexa_relationship_candidate.direct_history_intervals i
            on i.pair_id=g.pair_id and i.actor_is_low=g.actor_is_low and i.conversation_id=g.conversation_id
          where g.id=:lineage and g.lifecycle='ACTIVE' and g.conversation_id=m.conversation_id
            and i.closed_revision is null and m.server_sequence between i.first_sequence and i.last_sequence)
        """;
  }

  private void lock(MapSqlParameterSource p) {
    sql.update("""
        insert into premium_actor_lineage values (:actor,:type,:conversation,:lineage,
          case when :type='DIRECT' then :lineage end, case when :type='GROUP' then :lineage end)
        on conflict do nothing
        """, p);
    sql.queryForObject("""
        select actor_id from premium_actor_lineage where actor_id=:actor and conversation_id=:conversation
          and conversation_type=:type and authority_lineage_id=:lineage for update
        """, p, UUID.class);
  }

  private State read(MapSqlParameterSource p, InboxProjection.Row row) {
    var states = sql.query("with visible as (" + visible(row) + ") " + """
        select through_message_id,read_through_sequence,revision,
          (select count(*) from visible where sender_id<>:actor and server_sequence>read_through_sequence)
        from premium_read_cursor where
        """ + KEY + " and exists(select 1 from visible where id=through_message_id and server_sequence=read_through_sequence)",
        p, (rs,n) -> new State(rs.getObject(1,UUID.class),rs.getLong(2),rs.getLong(3),rs.getLong(4)));
    return states.isEmpty() ? null : states.getFirst();
  }

  State projected(UUID actor, InboxProjection.Row row) {
    return read(params(actor,row),row);
  }

  // Recipient's own authorized observations only. No peer or GROUP reader list.
  record Receipt(UUID message, String kind) {}
  List<Receipt> reconcile(Authentication auth, Target target, List<UUID> ids) {
    if (ids.isEmpty() || ids.size() > 256) throw DirectRestErrors.INVALID_REQUEST.failure();
    return host.withScope(auth,target.conversation(),target.lineage(),target.visibility(),(actor,row) ->
        sql.query("with visible as (" + visible(row) + ") select message_id,kind from premium_recipient_receipt where "
            + KEY + " and message_id in (:ids) and message_id in (select id from visible where sender_id<>:actor)"
            + " order by message_id,kind",params(actor,row).addValue("ids",List.copyOf(ids)),
            (rs,n) -> new Receipt(rs.getObject(1,UUID.class),rs.getString(2))));
  }

  // Poll only committed changes. A second call at delivery rechecks session and scope.
  record Change(UUID eventId, String kind, long revision) {}
  List<Change> changes(Authentication auth, Target target, long after) {
    return host.withScope(auth,target.conversation(),target.lineage(),target.visibility(),(actor,row) ->
        sql.query("select event_id,kind,revision from premium_invalidation where " + KEY
            + " and revision>:after order by revision,kind limit 256",
            params(actor,row).addValue("after",after),
            (rs,n) -> new Change(rs.getObject(1,UUID.class),rs.getString(2),rs.getLong(3))));
  }

  boolean dispatch(Authentication auth, Target target, Change queued, java.util.function.Consumer<Change> sink) {
    return host.withScope(auth,target.conversation(),target.lineage(),target.visibility(),(actor,row) -> {
      var p = params(actor,row).addValue("event",queued.eventId());
      var current = read(p,row);
      if (current == null || current.revision() != queued.revision()) return false;
      var matches = sql.query("select event_id,kind,revision from premium_invalidation where "
          + KEY + " and event_id=:event",p,
          (rs,n) -> new Change(rs.getObject(1,UUID.class),rs.getString(2),rs.getLong(3)));
      if (!matches.equals(List.of(queued))) return false;
      sink.accept(queued);
      return true;
    });
  }

  State current(Authentication auth, Target target) {
    return host.withScope(auth, target.conversation(), target.lineage(), target.visibility(),
        (actor,row) -> read(params(actor,row), row));
  }

  State advance(Authentication auth, Target target, UUID through, List<UUID> observations) {
    var evidence = List.copyOf(observations);
    if (evidence.isEmpty() || evidence.size() > 256 || !evidence.getLast().equals(through)
        || new java.util.HashSet<>(evidence).size() != evidence.size()) throw DirectRestErrors.INVALID_REQUEST.failure();
    return host.withScope(auth, target.conversation(), target.lineage(), target.visibility(), (actor,row) -> {
      var p = params(actor,row).addValue("through", through);
      lock(p);
      State previous = read(p,row);
      long start = previous == null ? 0 : previous.sequence();
      p.addValue("start", start);
      String view = "with visible as (" + visible(row) + ") ";
      var messages = sql.query(view + """
          select id,server_sequence from visible
          where (server_sequence>:start or id=:through)
            and server_sequence <= (select server_sequence from visible where id=:through)
          order by server_sequence limit 257
          """, p, (rs,n) -> new ObservedReadWindow.Persisted(rs.getObject(1,UUID.class),rs.getLong(2)));
      if (messages.size() > 256) throw DirectRestErrors.INVALID_REQUEST.failure();
      var scope = new ObservedReadWindow.Scope(actor, row.conversation(), row.lineage(), target.visibility());
      long next = ObservedReadWindow.resolve(new ObservedReadWindow.Progress(scope,start),scope,messages, evidence,through);
      if (next == start) return previous;
      p.addValue("next",next);
      int written = sql.update("insert into premium_read_cursor (actor_id,conversation_type,conversation_id,"
          + "authority_lineage_id,visibility_revision,read_through_sequence,through_message_id) values ("
          + VALUES + ",:next,:through) " + """
          on conflict (actor_id,conversation_type,conversation_id,authority_lineage_id,visibility_revision)
          do update set read_through_sequence=excluded.read_through_sequence,
            through_message_id=excluded.through_message_id,revision=premium_read_cursor.revision+1,
            updated_at=clock_timestamp()
          where premium_read_cursor.read_through_sequence=:start
          """, p);
      if (written != 1) throw DirectRestErrors.MEMBERSHIP_CHANGED.failure();
      sql.update(view + "insert into premium_recipient_receipt (actor_id,conversation_type,conversation_id,"
          + "authority_lineage_id,visibility_revision,message_id,kind) select " + VALUES
          + ",id,'READ' from visible where sender_id<>:actor and server_sequence>:start"
          + " and server_sequence<=:next on conflict do nothing", p);
      sql.update("insert into premium_invalidation (actor_id,conversation_type,conversation_id,"
          + "authority_lineage_id,visibility_revision,kind,revision) select " + VALUES
          + ",k,revision from premium_read_cursor cross join (values ('READ_ADVANCED'),('SUMMARY_CHANGED')) events(k)"
          + " where " + KEY, p);
      return read(p,row);
    });
  }

  // A recipient must explicitly acknowledge a persisted, visible, incoming message.
  void acknowledgeDelivery(Authentication auth, Target target, UUID messageId) {
    acknowledge(auth, target, messageId, false);
  }

  void acknowledgeDirectDelivery(Authentication auth, Target target, UUID messageId) {
    acknowledge(auth, target, messageId, true);
  }

  private void acknowledge(Authentication auth, Target target, UUID messageId, boolean directOnly) {
    host.withScope(auth, target.conversation(), target.lineage(), target.visibility(), (actor,row) -> {
      if (directOnly && !"DIRECT".equals(row.type())) throw DirectRestErrors.NOT_FOUND.failure();
      var p = params(actor,row).addValue("message",messageId);
      lock(p);
      Boolean incoming = sql.queryForObject("with visible as (" + visible(row)
          + ") select exists(select 1 from visible where id=:message and sender_id<>:actor)",p,Boolean.class);
      if (!Boolean.TRUE.equals(incoming)) throw DirectRestErrors.NOT_FOUND.failure();
      sql.update("insert into premium_recipient_receipt (actor_id,conversation_type,conversation_id,"
          + "authority_lineage_id,visibility_revision,message_id,kind) values (" + VALUES
          + ",:message,'DELIVERED') on conflict do nothing",p);
      return null;
    });
  }
}
