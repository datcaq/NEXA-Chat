package com.nexa.chat.backend.messaging;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Operator-invoked maintenance for the disposable PostgreSQL binary store. No HTTP route or timer. */
@Service
@Profile("direct-disposable-test")
@ConditionalOnProperty(name = {"nexa.media.direct-candidate.enabled",
    "nexa.media.direct-candidate.cleanup.enabled"}, havingValue = "true")
final class DirectMediaMaintenance {
  record Cleanup(int uploadsPurged, long chunksDeleted, long bytesDeleted) {}
  record Integrity(int checked, int inconsistent, UUID nextAfter) {}
  private record Stored(UUID id, long bytes, String checksum) {}
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final Duration retention;

  DirectMediaMaintenance(JdbcTemplate jdbc, PlatformTransactionManager transactions,
      @Value("${nexa.media.direct-candidate.cleanup.approved-policy-id:}") String approvedPolicyId,
      @Value("${nexa.media.direct-candidate.cleanup.unlinked-retention:}") String retention) {
    if (approvedPolicyId == null || approvedPolicyId.isBlank()) {
      throw new IllegalArgumentException("An approved Media retention policy identifier is required");
    }
    this.retention = Duration.parse(retention);
    if (this.retention.isNegative() || this.retention.isZero() || this.retention.toMillis() < 1) {
      throw new IllegalArgumentException("Approved unlinked retention must be positive");
    }
    this.jdbc = jdbc;
    tx = new TransactionTemplate(transactions);
    tx.setTimeout(30);
  }

  /**
   * The configured retention and persisted upload expiry must both have elapsed. Row locks
   * serialize against linkage; linked bytes are never selected. PostgreSQL rolls back both
   * binary deletion and its tombstone on failure, so the identical batch can safely retry.
   */
  Cleanup purgeExpiredUnlinked(int batchSize) {
    bounded(batchSize);
    return tx.execute(status -> {
      List<UUID> selected = jdbc.query("""
          select id from media_candidate_uploads
          where message_id is null and storage_purged_at is null
            and upload_expires_at <= clock_timestamp()
            and created_at <= clock_timestamp() - (? * interval '1 millisecond')
          order by upload_expires_at, id limit ? for update skip locked
          """, (rs, row) -> rs.getObject(1, UUID.class), retention.toMillis(), batchSize);
      long chunks = 0;
      long bytes = 0;
      for (UUID id : selected) {
        bytes += jdbc.queryForObject("""
            select coalesce(sum(octet_length(payload)),0) from media_candidate_chunks
            where attachment_id=?
            """, Long.class, id);
        chunks += jdbc.update("delete from media_candidate_chunks where attachment_id=?", id);
        if (jdbc.update("""
            update media_candidate_uploads set storage_purged_at=clock_timestamp()
            where id=? and message_id is null and storage_purged_at is null
            """, id) != 1) throw new IllegalStateException("Media cleanup row fence changed");
      }
      return new Cleanup(selected.size(), chunks, bytes);
    });
  }

  /** Read-only reconciliation. Corruption is reported for owner recovery, never silently deleted. */
  Integrity inspect(UUID after, int batchSize) {
    bounded(batchSize);
    return tx.execute(status -> {
      var selected = jdbc.query("""
          select id,size_bytes,checksum from media_candidate_uploads
          where storage_purged_at is null and (?::uuid is null or id > ?::uuid)
          order by id limit ? for share
          """, (rs, row) -> new Stored(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3)),
          after, after, batchSize);
      int inconsistent = 0;
      for (Stored stored : selected) if (!consistent(stored)) inconsistent++;
      return new Integrity(selected.size(), inconsistent,
          selected.isEmpty() ? after : selected.getLast().id());
    });
  }

  private boolean consistent(Stored stored) {
    MessageDigest digest = sha256();
    long bytes = 0;
    int expectedChunks = Math.toIntExact((stored.bytes() + DirectMediaR1.CHUNK_BYTES - 1)
        / DirectMediaR1.CHUNK_BYTES);
    // A single verified chunk is the memory bound, regardless of attachment size.
    for (int chunk = 0; chunk < expectedChunks; chunk++) {
      var payloads = jdbc.query("""
          select payload from media_candidate_chunks where attachment_id=? and chunk_no=?
          """, (rs, row) -> rs.getBytes(1), stored.id(), chunk);
      if (payloads.size() != 1) return false;
      byte[] payload = payloads.getFirst();
      if (payload.length != Math.min(DirectMediaR1.CHUNK_BYTES, stored.bytes() - bytes)) return false;
      bytes += payload.length;
      digest.update(payload);
    }
    Long chunks = jdbc.queryForObject("select count(*) from media_candidate_chunks where attachment_id=?",
        Long.class, stored.id());
    return chunks == expectedChunks && bytes == stored.bytes()
        && MessageDigest.isEqual(HexFormat.of().parseHex(stored.checksum()), digest.digest());
  }

  private static MessageDigest sha256() {
    try { return MessageDigest.getInstance("SHA-256"); }
    catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  private static void bounded(int batchSize) {
    if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Media batch must be 1-100");
  }
}
