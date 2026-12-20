package com.nexa.chat.backend.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** C5 and current grant admission are held by the caller throughout this operation. */
@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile({"direct-disposable-test","serving-candidate"})
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = {
    "nexa.media.direct-candidate.enabled","nexa.media.settlement-candidate.enabled"},havingValue="true")
final class MediaSettlement {
  private final org.springframework.context.ApplicationEventPublisher events;

  MediaSettlement(org.springframework.context.ApplicationEventPublisher events) {
    this.events = events;
  }

  record Committed(Message message) {}
  void notifyCreated(Message message) { events.publishEvent(new Committed(message)); }

  private static final ObjectMapper JSON = new ObjectMapper();
  record Item(UUID attachmentId, String originalFileName, String mimeType, long sizeBytes,
              String checksum, String mediaType) {}

  static String encode(Object value) {
    try { return JSON.writeValueAsString(value); }
    catch (IOException impossible) { throw new IllegalStateException(impossible); }
  }

  static List<Item> decode(String value) {
    if (value == null) return List.of();
    try { return List.of(JSON.readValue(value,Item[].class)); }
    catch (IOException corrupt) { throw new Rejected(Failure.AUTHORITY_UNAVAILABLE); }
  }

  static String fingerprint(UUID sender, Send op, List<Item> items) {
    var pairs = items.stream().map(i -> List.of(i.attachmentId().toString(),i.checksum())).toList();
    var value = List.of("nexa-direct-media-r1",sender,op.conversationId(),op.originalBinding(),
        op.clientMessageId(),"MEDIA",op.text(),pairs);
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
          encode(value).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }

  record Trace(UUID sender, Send op, long generation, UUID session) {
    @Override public String toString() { return "MediaSettlement.Trace[redacted]"; }

    // Failure-only snapshot in the rejecting transaction. No filenames, content, tokens or raw IDs.
    Rejected denied(JdbcTemplate db, UUID id, String phase, Decision decision) {
      var log = org.slf4j.LoggerFactory.getLogger(MediaSettlement.class);
      try {
        var facts = db.queryForMap("""
            with sample as materialized (select clock_timestamp() as observed)
            select observed, transaction_timestamp() as tx_start, statement_timestamp() as stmt_start,
              pg_current_xact_id_if_assigned() as xid, pg_backend_pid() as pid,
              pg_current_snapshot()::text as snapshot, u.id is not null as visible,
              owner_id=? as same_owner, conversation_id=? as same_room,
              grant_id=? as same_grant, grant_generation=? as same_generation,
              message_id is not null as linked, storage_purged_at is not null as purged,
              created_at, upload_expires_at, created_at>observed as future_at_diagnostic,
              upload_expires_at<=greatest(transaction_timestamp(),statement_timestamp(),observed) as expired
            from sample left join media_candidate_uploads u on u.id=?
            """,sender,op.conversationId(),op.originalBinding(),generation,id);
        log.warn("MEDIA_DENIED phase={} request={} session={} authority={} generation={} file={} jvm={} decision={} facts={}",
            phase,tag(op.clientMessageId()),tag(session),tag(op.originalBinding()),generation,tag(id),
            java.time.Instant.now(),decision,facts);
      } catch (RuntimeException failure) {
        log.warn("MEDIA_DENIED phase={} snapshot unavailable {}", phase, failure.getClass().getSimpleName());
      }
      return new Rejected(Failure.DENIED);
    }

    private static String tag(UUID value) {
      if (value == null) return "absent";
      try {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(value.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII)),0,8);
      } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
  }

  // One sample after the row lock. Never infer eligibility from a later diagnostic query.
  record Decision(java.time.Instant observed, boolean future_creation, boolean expired) {
    static Decision read(java.sql.ResultSet rs) throws java.sql.SQLException {
      return new Decision(rs.getTimestamp("observed").toInstant(),
          rs.getBoolean("future_creation"),rs.getBoolean("expired"));
    }
  }
  private record Locked(Item item, Decision decision) {}

  static List<Item> lock(JdbcTemplate db, Trace trace) {
    UUID sender = trace.sender();
    Send op = trace.op();
    long generation = trace.generation();
    var ids = op.attachments();
    if (ids.isEmpty() || ids.size()>10 || new HashSet<>(ids).size()!=ids.size())
      throw new Rejected(Failure.INVALID_TEXT);
    Map<UUID,Item> rows = new HashMap<>();
    for (UUID id : ids.stream().sorted().toList()) {
      var row = db.query("""
          WITH locked AS MATERIALIZED (
            SELECT id,original_file_name,mime_type,size_bytes,checksum,media_type,created_at,upload_expires_at
            FROM media_candidate_uploads WHERE id=? AND owner_id=? AND conversation_id=?
              AND grant_id=? AND grant_generation=? AND message_id IS NULL AND storage_purged_at IS NULL FOR UPDATE
          ), timed AS MATERIALIZED (SELECT *,clock_timestamp() AS observed FROM locked)
          SELECT *,created_at>observed AS future_creation,
                 upload_expires_at<=greatest(transaction_timestamp(),statement_timestamp(),observed) AS expired
          FROM timed
          """, (rs,n) -> new Locked(new Item(id,rs.getString(2),rs.getString(3),rs.getLong(4),
              rs.getString(5),rs.getString(6)),Decision.read(rs)), id,sender,op.conversationId(),op.originalBinding(),generation);
      if (row.size()!=1) throw trace.denied(db,id,"LOCK",null);
      var locked=row.getFirst();
      if (locked.decision().future_creation() || locked.decision().expired())
        throw trace.denied(db,id,"LOCK",locked.decision());
      rows.put(id,locked.item());
    }
    return ids.stream().map(rows::get).toList();
  }

  static void link(JdbcTemplate db, UUID message, List<Item> items, Trace trace) {
    for (Item item : items) {
      // Rows have already been locked in UUID order by lock() in this transaction.
      var decisions=db.query("""
          WITH timed AS MATERIALIZED (
            SELECT id,created_at,upload_expires_at,clock_timestamp() AS observed
            FROM media_candidate_uploads WHERE id=? AND message_id IS NULL AND storage_purged_at IS NULL
          ), verdict AS MATERIALIZED (
            SELECT id,observed,created_at>observed AS future_creation,
                   upload_expires_at<=greatest(transaction_timestamp(),statement_timestamp(),observed) AS expired
            FROM timed
          ), linked AS (
            UPDATE media_candidate_uploads u SET message_id=? FROM verdict v
            WHERE u.id=v.id AND u.message_id IS NULL AND u.storage_purged_at IS NULL
              AND NOT v.future_creation AND NOT v.expired RETURNING u.id
          )
          SELECT v.*, l.id IS NOT NULL AS applied FROM verdict v LEFT JOIN linked l ON v.id=l.id
          """,(rs,n)->Map.entry(Decision.read(rs),rs.getBoolean("applied")),item.attachmentId(),message);
      if (decisions.size()!=1 || !decisions.getFirst().getValue())
        throw trace.denied(db,item.attachmentId(),"LINK",decisions.isEmpty()?null:decisions.getFirst().getKey());
    }
  }
}
