package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class DirectMediaMaintenancePostgresTest {
  @Container static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16.16-alpine");
  private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final UUID PEER = UUID.fromString("00000000-0000-4000-8000-000000000002");
  private static final byte[] PDF = "%PDF-1.7\n1 0 obj <<>> endobj\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
  private static JdbcTemplate jdbc;
  private static DataSourceTransactionManager manager;
  private TransactionTemplate tx;
  private DirectMediaMaintenance maintenance;
  private UUID conversation;
  private UUID binding;
  private long sequence;

  @BeforeAll
  static void schema() throws Exception {
    var source = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
    jdbc = new JdbcTemplate(source);
    manager = new DataSourceTransactionManager(source);
    assertTrue(jdbc.queryForObject("show server_version", String.class).startsWith("16.16"));
    Flyway.configure().dataSource(source).locations("classpath:db/migration", "classpath:db/direct-candidate")
        .load().migrate();
    jdbc.execute(new ClassPathResource("db/media-candidate/schema-candidate.sql")
        .getContentAsString(StandardCharsets.UTF_8));
  }

  @BeforeEach
  void fixtures() {
    tx = new TransactionTemplate(manager);
    maintenance = new DirectMediaMaintenance(jdbc, manager, "synthetic-test-policy", "PT1H");
    jdbc.execute("truncate users,conversations cascade");
    conversation = UUID.randomUUID();
    binding = UUID.randomUUID();
    sequence = 0;
    tx.executeWithoutResult(status -> {
      jdbc.update("insert into users values (?),(?)", OWNER, PEER);
      jdbc.update("insert into conversations values (?,'DIRECT','Media maintenance',null,now(),now())", conversation);
      jdbc.update("insert into direct_pairs(conversation_id,account_low,account_high) values (?,?,?)",
          conversation, OWNER, PEER);
      for (UUID user : new UUID[] {OWNER, PEER}) {
        jdbc.update("""
            insert into conversation_members(id,conversation_id,user_id,role,status,joined_at)
            values (?,?,?,'MEMBER','ACTIVE',now())
            """, UUID.randomUUID(), conversation, user);
      }
    });
  }

  @Test
  void cleanupPurgesOnlyExpiredUnlinkedBytesAndRetainsIdempotencyTombstone() throws Exception {
    UUID expired = upload(true, false), linked = upload(true, true), pending = upload(false, false);
    var result = maintenance.purgeExpiredUnlinked(10);
    assertEquals(new DirectMediaMaintenance.Cleanup(1, 1, PDF.length), result);
    assertEquals(0, chunks(expired));
    assertEquals(1, chunks(linked));
    assertEquals(1, chunks(pending));
    assertEquals(3, jdbc.queryForObject("select count(*) from media_candidate_uploads", Integer.class));
    assertNotNull(jdbc.queryForObject("select storage_purged_at from media_candidate_uploads where id=?",
        java.sql.Timestamp.class, expired));
    assertEquals(new DirectMediaMaintenance.Cleanup(0, 0, 0), maintenance.purgeExpiredUnlinked(10));
    UUID message = message();
    assertThrows(DataAccessException.class,
        () -> jdbc.update("update media_candidate_uploads set message_id=? where id=?", message, expired));
    System.out.println("MEDIA cleanup expired=1 linked-preserved=1 pending-preserved=1 replay-tombstone=1");
  }

  @Test
  void failedCleanupRollsBackBinaryDeletionAndRetriesSafely() throws Exception {
    UUID expired = upload(true, false);
    jdbc.execute("""
        create function media_test_fail_cleanup() returns trigger language plpgsql as $$
        begin raise exception 'Synthetic metadata write outage'; end; $$;
        create trigger media_test_fail_cleanup before update on media_candidate_uploads
        for each row execute function media_test_fail_cleanup();
        """);
    try {
      assertThrows(DataAccessException.class, () -> maintenance.purgeExpiredUnlinked(10));
      assertEquals(1, chunks(expired));
      assertNull(jdbc.queryForObject("select storage_purged_at from media_candidate_uploads where id=?",
          java.sql.Timestamp.class, expired));
    } finally {
      jdbc.execute("drop trigger media_test_fail_cleanup on media_candidate_uploads");
      jdbc.execute("drop function media_test_fail_cleanup()");
    }
    assertEquals(1, maintenance.purgeExpiredUnlinked(10).uploadsPurged());
    assertEquals(0, chunks(expired));
  }

  @Test
  void cleanupSkipsConcurrentLinkageAndNeverDeletesCommittedMessageBytes() throws Exception {
    UUID pending = upload(true, false), message = message();
    var locked = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var linker = workers.submit(() -> tx.executeWithoutResult(status -> {
        jdbc.queryForObject("select id from media_candidate_uploads where id=? for update", UUID.class, pending);
        locked.countDown();
        try { assertTrue(release.await(10, TimeUnit.SECONDS)); }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new AssertionError(failure); }
        jdbc.update("update media_candidate_uploads set message_id=? where id=?", message, pending);
      }));
      try {
        assertTrue(locked.await(10, TimeUnit.SECONDS));
        assertEquals(0, maintenance.purgeExpiredUnlinked(10).uploadsPurged());
      } finally { release.countDown(); }
      linker.get(10, TimeUnit.SECONDS);
    }
    assertEquals(0, maintenance.purgeExpiredUnlinked(10).uploadsPurged());
    assertEquals(1, chunks(pending));
  }

  @Test
  void reconciliationDetectsMissingAndChangedChunksWithoutDeletingLinkedData() throws Exception {
    UUID valid = upload(false, false), missing = upload(false, false), corruptLinked = upload(true, true);
    jdbc.update("delete from media_candidate_chunks where attachment_id=?", missing);
    jdbc.update("update media_candidate_chunks set payload=? where attachment_id=?",
        new byte[PDF.length], corruptLinked);
    var result = maintenance.inspect(null, 10);
    assertEquals(3, result.checked());
    assertEquals(2, result.inconsistent());
    assertEquals(0, maintenance.inspect(result.nextAfter(), 10).checked());
    assertEquals(1, chunks(valid));
    assertEquals(1, chunks(corruptLinked));
    assertEquals(0, maintenance.purgeExpiredUnlinked(10).uploadsPurged());
  }

  @Test
  void proposedLinkageRollsBackMessageSequenceAndEarlierLinkWhenOneUploadIsUnavailable() throws Exception {
    UUID first = upload(false, false);
    UUID unavailable = upload(true, false);
    UUID fresh = upload(false, false);
    assertThrows(IllegalStateException.class, () -> linkFixture(first, unavailable));
    assertEquals(0, jdbc.queryForObject("select count(*) from direct_text_messages", Integer.class));
    assertEquals(0L, jdbc.queryForObject(
        "select last_sequence from direct_pairs where conversation_id=?", Long.class, conversation));
    assertEquals(0, jdbc.queryForObject(
        "select count(*) from media_candidate_uploads where message_id is not null", Integer.class));
    assertEquals(1, chunks(first));
    assertEquals(1, chunks(unavailable));

    UUID committed = linkFixture(first, fresh);
    assertThrows(IllegalStateException.class, () -> linkFixture(first, fresh));
    assertEquals(1, jdbc.queryForObject("select count(*) from direct_text_messages", Integer.class));
    assertEquals(1L, jdbc.queryForObject(
        "select last_sequence from direct_pairs where conversation_id=?", Long.class, conversation));
    assertEquals(2, jdbc.queryForObject(
        "select count(*) from media_candidate_uploads where message_id=?", Integer.class, committed));
  }

  @Test
  void concurrentLinkageToDistinctMessagesCommitsOnlyOneClaimAndSequence() throws Exception {
    UUID upload = upload(false, false);
    var committedLinkPending = new CountDownLatch(1);
    var releaseCommit = new CountDownLatch(1);
    var competingPid = new java.util.concurrent.CompletableFuture<Integer>();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = workers.submit(() -> tx.execute(status -> {
        UUID message = linkFixture(upload);
        committedLinkPending.countDown();
        await(releaseCommit);
        return message;
      }));
      try {
        await(committedLinkPending);
        var competing = workers.submit(() -> assertThrows(IllegalStateException.class,
            () -> tx.executeWithoutResult(status -> {
              competingPid.complete(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
              linkFixture(upload);
            })));
        int pid = competingPid.get(10, TimeUnit.SECONDS);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean blocked;
        do {
          blocked = Boolean.TRUE.equals(jdbc.queryForObject(
              "select cardinality(pg_blocking_pids(?)) > 0", Boolean.class, pid));
        } while (!blocked && System.nanoTime() < deadline);
        assertTrue(blocked, "The second transaction must wait for the first claim");
        releaseCommit.countDown();
        UUID winner = first.get(10, TimeUnit.SECONDS);
        competing.get(10, TimeUnit.SECONDS);
        assertEquals(winner, jdbc.queryForObject(
            "select message_id from media_candidate_uploads where id=?", UUID.class, upload));
      } finally {
        releaseCommit.countDown();
      }
    }
    assertEquals(1, jdbc.queryForObject("select count(*) from direct_text_messages", Integer.class));
    assertEquals(1L, jdbc.queryForObject(
        "select last_sequence from direct_pairs where conversation_id=?", Long.class, conversation));
    assertEquals(1, chunks(upload));
  }

  @Test
  void duplicateAttachmentListCannotCommitAnyMessageOrLink() throws Exception {
    UUID repeated = upload(false, false);
    assertThrows(IllegalStateException.class, () -> linkFixture(repeated, repeated));
    assertEquals(0, jdbc.queryForObject("select count(*) from direct_text_messages", Integer.class));
    assertEquals(0L, jdbc.queryForObject(
        "select last_sequence from direct_pairs where conversation_id=?", Long.class, conversation));
    assertNull(jdbc.queryForObject(
        "select message_id from media_candidate_uploads where id=?", UUID.class, repeated));
    assertEquals(1, chunks(repeated));
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(10, TimeUnit.SECONDS));
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new AssertionError(interrupted);
    }
  }

  // Database feasibility fixture. The current DIRECT SEND wire still accepts TEXT only.
  private UUID linkFixture(UUID... uploads) {
    return tx.execute(status -> {
      long next = jdbc.queryForObject("""
          update direct_pairs set last_sequence=last_sequence+1
          where conversation_id=? returning last_sequence
          """, Long.class, conversation);
      UUID message = UUID.randomUUID();
      jdbc.update("""
          insert into direct_text_messages(id,conversation_id,sender_id,client_message_id,
            authority_binding,payload,server_sequence) values (?,?,?,?,?,'Linkage fixture',?)
          """, message, conversation, OWNER, UUID.randomUUID(), binding, next);
      for (UUID upload : uploads) {
        int linked = jdbc.update("""
            update media_candidate_uploads set message_id=?
            where id=? and conversation_id=? and owner_id=? and grant_id=? and grant_generation=1
              and message_id is null and storage_purged_at is null
              and upload_expires_at > clock_timestamp()
            """, message, upload, conversation, OWNER, binding);
        if (linked != 1) throw new IllegalStateException("Attachment unavailable");
      }
      return message;
    });
  }

  @Test
  void cleanupRequiresExplicitRetentionApprovalAndBoundedBatches() {
    assertThrows(IllegalArgumentException.class, () -> new DirectMediaMaintenance(jdbc, manager, "", "PT1H"));
    assertThrows(IllegalArgumentException.class,
        () -> new DirectMediaMaintenance(jdbc, manager, "synthetic-test-policy", "PT0S"));
    assertThrows(IllegalArgumentException.class, () -> maintenance.purgeExpiredUnlinked(101));
    assertThrows(IllegalArgumentException.class, () -> maintenance.inspect(null, 0));
  }

  private UUID upload(boolean expired, boolean linked) throws Exception {
    UUID id = UUID.randomUUID();
    UUID message = linked ? message() : null;
    String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(PDF));
    jdbc.update("""
        insert into media_candidate_uploads(id,conversation_id,owner_id,operation_id,grant_id,
          grant_generation,original_file_name,mime_type,media_type,size_bytes,checksum,
          created_at,upload_expires_at,message_id)
        values (?,?,?,?,?,1,'test.pdf','application/pdf','FILE',?,?,
          clock_timestamp()-interval '3 days',clock_timestamp()+(? * interval '1 day'),?)
        """, id, conversation, OWNER, UUID.randomUUID(), binding, PDF.length, checksum, expired ? -2 : 1, message);
    jdbc.update("insert into media_candidate_chunks values (?,0,?)", id, PDF);
    return id;
  }

  private UUID message() {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        insert into direct_text_messages(id,conversation_id,sender_id,client_message_id,
          authority_binding,payload,server_sequence) values (?,?,?,?,?,'Media test fixture',?)
        """, id, conversation, OWNER, UUID.randomUUID(), binding, ++sequence);
    return id;
  }

  private int chunks(UUID id) {
    return jdbc.queryForObject("select count(*) from media_candidate_chunks where attachment_id=?", Integer.class, id);
  }
}
