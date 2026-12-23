package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Internal projection only. Inputs must come from the host's fenced metadata/history
 * admission in this transaction. Never bind scopes from an HTTP request. Not a bean.
 */
final class InboxProjection {
  record Scope(UUID conversation, UUID lineage, long watermark, long revision, String title, String avatarRef,
               UUID senderMessage, String senderName) {
    Scope(UUID conversation, UUID lineage, long watermark, long revision, String title, String avatarRef) {
      this(conversation,lineage,watermark,revision,title,avatarRef,null,null);
    }
    Scope(UUID conversation, UUID lineage, long watermark, long revision, String title) {
      this(conversation,lineage,watermark,revision,title,null);
    }
    Scope(UUID conversation, UUID lineage, long watermark) { this(conversation, lineage, watermark, 0, ""); }
    Scope {
      if (conversation == null || lineage == null || watermark < 0) throw new IllegalArgumentException();
    }
  }
  record Preview(UUID id, long sequence, boolean own, String kind, String excerpt, String senderName) {
    Preview(UUID id, long sequence, boolean own, String kind, String excerpt) {
      this(id,sequence,own,kind,excerpt,null);
    }
    @Override public String toString() { return "Preview[redacted]"; }
  }
  record Row(UUID conversation, String type, UUID lineage, long visibilityRevision,
             Instant visibleUpdatedAt, Preview last, String admittedTitle) {}

  private final JdbcTemplate jdbc;

  private final boolean unified;
  InboxProjection(JdbcTemplate jdbc) { this(jdbc,false); }
  InboxProjection(JdbcTemplate jdbc,boolean unified) { this.jdbc=jdbc;this.unified=unified; }

  List<Row> load(VerifiedCaller actor, List<Scope> admitted) {
    if (!TransactionSynchronizationManager.hasResource(jdbc.getDataSource())
        || !TransactionSynchronizationManager.isActualTransactionActive()
        || !actor.withinTokenLifetime()) throw new IllegalStateException("Live admission required");
    var scopes = List.copyOf(admitted);
    if (scopes.isEmpty()) return List.of();
    if (scopes.stream().map(Scope::conversation).distinct().count() != scopes.size())
      throw new IllegalArgumentException("Invalid admission batch");
    String statement=unified?SQL.replace("revision,message,seq,own,kind,excerpt,",
        "revision,message,seq,own,coalesce(k.kind,s.kind) kind,case when k.kind is null then excerpt end excerpt,")
        .replace("from summaries","from summaries s left join premium_kinds k on k.mid=s.message"):SQL;
    var names = new java.util.HashMap<UUID,String>();
    scopes.forEach(scope -> {
      if (scope.senderName() != null) names.put(scope.senderMessage(),scope.senderName());
    });
    var titles = new java.util.HashMap<UUID, String>();
    scopes.forEach(scope -> titles.put(scope.conversation(), scope.title()));
    var rows = jdbc.query(statement, ps -> {
      var connection = ps.getConnection();
      ps.setObject(1, actor.userId());
      ps.setObject(2, actor.sessionId());
      ps.setArray(3, connection.createArrayOf("uuid", scopes.stream().map(Scope::conversation).toArray()));
      ps.setArray(4, connection.createArrayOf("uuid", scopes.stream().map(Scope::lineage).toArray()));
      ps.setArray(5, connection.createArrayOf("bigint", scopes.stream().map(Scope::watermark).toArray()));
    }, (rs, index) -> {
      UUID message = rs.getObject("message", UUID.class);
      return new Row(rs.getObject("conversation_id", UUID.class), rs.getString("type"),
          rs.getObject("lineage", UUID.class), rs.getLong("revision"),
          rs.getTimestamp("visible_at").toInstant(), message == null ? null :
              new Preview(message, rs.getLong("seq"), rs.getBoolean("own"), rs.getString("kind"), rs.getString("excerpt"),
                  names.get(message)),
          titles.get(rs.getObject("conversation_id", UUID.class)));
    });
    if (!actor.withinTokenLifetime()) throw new IllegalStateException("Expired admission");
    return List.copyOf(rows);
  }

  // Restrict visibility before selecting the latest sequence. Never use conversations.updated_at.
  private static final String SQL = """
      with viewer as (
        select s.user_id from nexa_auth_candidate.sessions s
        join nexa_auth_candidate.accounts a using(user_id)
        join nexa_relationship_candidate.account_eligibility e using(user_id)
        where s.user_id=? and s.id=? and s.revoked_at is null and s.absolute_expires_at>clock_timestamp()
          and a.enabled and e.eligible
      ), admitted as (
        select v.user_id, x.*, c.type, c.created_at from viewer v
        cross join unnest(?::uuid[],?::uuid[],?::bigint[]) x(conversation_id,lineage,watermark)
        join conversations c on c.id=x.conversation_id
        join conversation_members cm on cm.conversation_id=x.conversation_id
        where cm.user_id=v.user_id and cm.status='ACTIVE'
      ), summaries as (
        select a.*, p.visibility_revision revision, m.* from admitted a
        join group_candidate_membership_periods p on p.conversation_id=a.conversation_id
          and p.user_id=a.user_id and p.id=a.lineage and p.ended_at is null
        left join lateral (
          select id message, server_sequence seq, sender_id=a.user_id own,
                 'TEXT'::text kind, left(payload,160) excerpt, created_at sent
          from group_candidate_text_messages where conversation_id=a.conversation_id
            and server_sequence between p.first_visible_sequence and a.watermark
          order by server_sequence desc limit 1
        ) m on true where a.type='GROUP'
        union all
        select a.*, d.history_revision, m.* from admitted a
        join nexa_relationship_candidate.direct_authority_grants g on g.id=a.lineage
          and g.conversation_id=a.conversation_id and g.lifecycle='ACTIVE'
        join nexa_relationship_candidate.relationship_pairs p on p.id=g.pair_id
          and p.low_eligible and p.high_eligible
          and a.user_id=case when g.actor_is_low then p.account_low else p.account_high end
        join direct_pairs dp on dp.conversation_id=a.conversation_id
          and dp.account_low=p.account_low and dp.account_high=p.account_high
        join nexa_relationship_candidate.account_eligibility lo on lo.user_id=p.account_low
          and lo.eligible and lo.revision=g.low_eligibility_revision
        join nexa_relationship_candidate.account_eligibility hi on hi.user_id=p.account_high
          and hi.eligible and hi.revision=g.high_eligibility_revision
        join nexa_auth_candidate.accounts peer on peer.user_id=case when g.actor_is_low
          then p.account_high else p.account_low end and peer.enabled
        join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=p.id
          and d.actor_is_low=g.actor_is_low and d.metadata_visible and d.history_visible
        left join lateral (
          select t.id message, t.server_sequence seq, t.sender_id=a.user_id own,
                 case when to_jsonb(t)->>'media_items' is null then 'TEXT'
                      when jsonb_array_length(to_jsonb(t)->'media_items')>=1
                        then to_jsonb(t)->'media_items'->0->>'mediaType'
                      else 'MEDIA' end kind,
                 case when to_jsonb(t)->>'media_items' is null then left(t.payload,160) end excerpt,
                 t.created_at sent
          from direct_text_messages t where t.conversation_id=a.conversation_id
            and t.server_sequence<=a.watermark and exists (
              select 1 from nexa_relationship_candidate.direct_history_intervals i
              where i.pair_id=p.id and i.actor_is_low=g.actor_is_low and i.closed_revision is null
                and i.conversation_id=a.conversation_id and t.server_sequence between i.first_sequence and i.last_sequence)
          order by t.server_sequence desc limit 1
        ) m on true where a.type='DIRECT'
          and not exists(select 1 from nexa_relationship_candidate.user_blocks b where b.pair_id=p.id)
      )
      select conversation_id,type,lineage,revision,message,seq,own,kind,excerpt,
             greatest(created_at,sent) visible_at from summaries
      order by visible_at desc,conversation_id asc
      """;
}
