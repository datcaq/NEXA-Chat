package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

import com.nexa.chat.backend.media.LocalMediaStaging;
import com.nexa.chat.backend.privacy.AtomicOriginalDisclosure;
import com.nexa.chat.backend.privacy.PostgresDirectAdmission;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.PostgresRelationshipReader;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import com.nexa.chat.backend.privacy.RelationshipAuthority;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.io.IOException;
import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** DIRECT Media candidate, using the existing DIRECT authority and a disposable storage schema. */
@Service
@Profile({"direct-disposable-test","serving-candidate"})
@ConditionalOnProperty(name = {"nexa.media.direct-candidate.enabled",
    "nexa.auth.postgres-candidate.enabled", "nexa.privacy.postgres-candidate.enabled",
    "nexa.messaging.direct-rest.enabled"}, havingValue = "true")
class DirectMediaR1 {
  static final class CapacityExceeded extends RuntimeException {}

  @Value("${nexa.media.direct-candidate.owner-budget:0}")
  private long ownerBudget;

  // In the same transaction as the new row. A replay does not reserve more bytes.
  private void checkCapacity(UUID actor) {
    if (ownerBudget == 0) return;
    if (ownerBudget < 0 || !Boolean.TRUE.equals(jdbc.queryForObject(
        "select current_setting('transaction_isolation')='read committed'", Boolean.class)))
      throw AUTHORITY_UNAVAILABLE.failure();
    jdbc.queryForList("select pg_advisory_xact_lock(1943841362,hashtext(?))",actor.toString());
    Boolean admitted=jdbc.queryForObject("""
        select coalesce(sum(size_bytes),0)<=? from media_candidate_uploads
        where owner_id=? and storage_purged_at is null
        """,Boolean.class,ownerBudget,actor);
    if (!Boolean.TRUE.equals(admitted)) throw new CapacityExceeded();
  }

  static final int CHUNK_BYTES = 65536;
  private final JdbcTemplate jdbc;
  private final DirectMessageStore conversations;
  private final PersistentDirectRestPolicy policy;
  private final LocalMediaStaging staging;
  private final TransactionTemplate tx;

  DirectMediaR1(JdbcTemplate jdbc, PlatformTransactionManager transactions,
      TransactionSessionFence sessions, PostgresRelationshipReader reader,
      RelationshipAuthority authority, PostgresRelationshipWriter writer,
      AtomicOriginalDisclosure disclosure, PostgresHistoryVisibility history,
      PostgresDirectAdmission admission, @Value("${nexa.media.direct-candidate.staging-directory}")
      String stagingDirectory,
      @Value("${nexa.media.direct-candidate.image-max-bytes:8388608}") int imageBytes,
      @Value("${nexa.media.direct-candidate.file-max-bytes:16777216}") int fileBytes,
      @Value("${nexa.media.direct-candidate.video-max-bytes:33554432}") int videoBytes) throws IOException {
    this.jdbc = jdbc;
    this.conversations = new DirectMessageStore(jdbc);
    this.policy = new PersistentDirectRestPolicy(jdbc, sessions, reader, authority, writer,
        disclosure, history, admission);
    this.staging = new LocalMediaStaging(java.nio.file.Path.of(stagingDirectory),
        uploadLimits(imageBytes, fileBytes, videoBytes));
    this.tx = new TransactionTemplate(transactions);
    this.tx.setTimeout(10);
  }

  static LocalMediaStaging.Limits uploadLimits(int imageBytes, int fileBytes, int videoBytes) {
    var ceiling = LocalMediaStaging.Limits.defaults();
    if (imageBytes > ceiling.imageBytes() || fileBytes > ceiling.fileBytes()
        || videoBytes > ceiling.videoBytes()) {
      throw new IllegalArgumentException("Media upload limit exceeds the R1 contract");
    }
    return new LocalMediaStaging.Limits(imageBytes, fileBytes, videoBytes);
  }

  record Metadata(UUID attachmentId, UUID conversationId, UUID messageId, String mediaType,
      String mimeType, String originalFileName, long sizeBytes, String checksum,
      String uploadState, Instant createdAt, Instant expiresAt) {}
  record Outcome(Metadata metadata, boolean created) {}
  record Upload(UUID conversation, UUID binding, UUID key, String mime, String name, String digest) {}
  record Download(Metadata metadata, long revision) {}

  Outcome upload(DirectVerifiedPrincipal actor, Upload request, InputStream body) throws IOException {
    var initialGrant = inTransaction(() -> grant(actor, request));
    var guarded=new java.io.FilterInputStream(body) {
      int left=65536;
      void admit(){
        if(left>0) return;
        if(!initialGrant.equals(inTransaction(()->grant(actor,request)))) throw NOT_FOUND.failure();
        left=65536;
      }
      public int read() throws IOException {admit();left--;return in.read();}
      public int read(byte[] data,int off,int len) throws IOException {
        admit();
        int n=in.read(data,off,Math.min(left,len));
        if(n>0) left-=n;
        return n;
      }
    };
    try (var staged = staging.stageVerified(request.mime(), request.digest(), guarded);
         var validated = staged.open()) {
      var facts = staged.metadata();
      var result = inTransaction(() -> {
        var current = grant(actor, request);
        if (!current.equals(initialGrant)) throw NOT_FOUND.failure();
        int inserted = jdbc.update("""
            insert into media_candidate_uploads
            (id, conversation_id, owner_id, operation_id, grant_id, grant_generation,
             original_file_name, mime_type, media_type, size_bytes, checksum)
            values (?,?,?,?,?,?,?,?,?,?,?)
            on conflict (owner_id, conversation_id, operation_id) do nothing
            """, facts.id(), request.conversation(), actor.userId(), request.key(), current.id(),
            current.generation(), request.name(), facts.contentType(), facts.kind().name(),
            facts.bytes(), facts.sha256());
        if (inserted == 1) {
          checkCapacity(actor.userId());
          insertChunks(facts, validated);
        }
        return inserted == 1;
      });
      // Admission is independent of storage commit. A revoked grant never discloses the result.
      return inTransaction(() -> {
        var current = grant(actor, request);
        return jdbc.query("""
            select * from media_candidate_uploads where conversation_id=? and owner_id=?
              and operation_id=? and upload_expires_at > clock_timestamp()
            """, (rs, row) -> {
          if (!current.id().equals(rs.getObject("grant_id", UUID.class))
              || current.generation() != rs.getLong("grant_generation")
              || rs.getObject("message_id") != null) throw NOT_FOUND.failure();
          var metadata = metadata(rs);
          if (!metadata.mimeType().equals(facts.contentType()) || !metadata.checksum().equals(facts.sha256())
              || metadata.sizeBytes() != facts.bytes() || !metadata.originalFileName().equals(request.name())) {
            throw IDEMPOTENCY_CONFLICT.failure();
          }
          return new Outcome(metadata, result);
        }, request.conversation(), actor.userId(), request.key()).stream().findFirst()
            .orElseThrow(NOT_FOUND::failure);
      });
    }
  }

  private void insertChunks(LocalMediaStaging.Metadata facts, InputStream validated) {
    try {
      long left = facts.bytes();
      for (int chunk = 0; left > 0; chunk++) {
        int count = (int) Math.min(left, CHUNK_BYTES);
        byte[] bytes = validated.readNBytes(count);
        if (bytes.length != count) throw AUTHORITY_UNAVAILABLE.failure();
        jdbc.update("insert into media_candidate_chunks values (?,?,?)", facts.id(), chunk, bytes);
        left -= count;
      }
    } catch (IOException failedRead) {
      throw AUTHORITY_UNAVAILABLE.failure();
    }
  }

  private RelationshipAuthority.GrantKey grant(DirectVerifiedPrincipal actor, Upload request) {
    return policy.requireActiveGrant(actor, pair(actor, request.conversation()), request.binding());
  }

  private DirectMessagingService.AccountPair pair(DirectVerifiedPrincipal actor, UUID conversation) {
    var pair = conversations.findPair(conversation).filter(value -> value.contains(actor.userId()));
    pair.ifPresent(conversations::lockAuthority);
    policy.requireCurrentSession(actor, actor.userId());
    return pair.orElseThrow(NOT_FOUND::failure);
  }

  Download admitDownload(DirectVerifiedPrincipal actor, UUID conversation, UUID message, UUID attachment) {
    return inTransaction(() -> visibleAttachment(actor, conversation, message, attachment));
  }

  byte[] downloadChunk(DirectVerifiedPrincipal actor, Download expected, int chunk) {
    return inTransaction(() -> {
      var actual = expected.metadata();
      var current = visibleAttachment(actor, actual.conversationId(), actual.messageId(), actual.attachmentId());
      if (!expected.equals(current)) throw NOT_FOUND.failure();
      var payload = jdbc.query("""
          select payload from media_candidate_chunks where attachment_id=? and chunk_no=?
          """, (rs, row) -> rs.getBytes(1), actual.attachmentId(), chunk)
          .stream().findFirst().orElseThrow(AUTHORITY_UNAVAILABLE::failure);
      long expectedBytes = Math.min(CHUNK_BYTES, actual.sizeBytes() - (long) chunk * CHUNK_BYTES);
      if (payload.length != expectedBytes) throw AUTHORITY_UNAVAILABLE.failure();
      return payload;
    });
  }

  private Download visibleAttachment(DirectVerifiedPrincipal actor, UUID conversation, UUID message,
      UUID attachment) {
    var pair = pair(actor, conversation);
    long watermark = conversations.watermark(conversation);
    var visibility = policy.history(actor, pair, conversation, watermark).orElseThrow(NOT_FOUND::failure);
    return jdbc.query("""
        select a.*, m.server_sequence from media_candidate_uploads a
        join direct_text_messages m on m.id=a.message_id
        where a.id=? and a.conversation_id=? and a.message_id=?
        """, (rs, row) -> {
      long sequence = rs.getLong("server_sequence");
      if (sequence > watermark || visibility.intervals().stream()
          .noneMatch(interval -> sequence >= interval.first() && sequence <= interval.last())) {
        throw NOT_FOUND.failure();
      }
      return new Download(metadata(rs), visibility.revision());
    }, attachment, conversation, message).stream().findFirst().orElseThrow(NOT_FOUND::failure);
  }

  private static Metadata metadata(ResultSet rs) throws SQLException {
    UUID message = rs.getObject("message_id", UUID.class);
    return new Metadata(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class),
        message, rs.getString("media_type"), rs.getString("mime_type"), rs.getString("original_file_name"),
        rs.getLong("size_bytes"), rs.getString("checksum"), message == null ? "UPLOADED" : "LINKED",
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        message == null ? rs.getObject("upload_expires_at", OffsetDateTime.class).toInstant() : null);
  }

  private <T> T inTransaction(Supplier<T> work) {
    try {
      return tx.execute(status -> work.get());
    } catch (DirectMessagingService.Rejected rejected) {
      throw switch (rejected.failure()) {
        case UNAUTHENTICATED -> UNAUTHENTICATED.failure();
        case AUTHORITY_UNAVAILABLE -> AUTHORITY_UNAVAILABLE.failure();
        case DENIED -> NOT_FOUND.failure();
        default -> AUTHORITY_UNAVAILABLE.failure();
      };
    } catch (DataAccessException | TransactionException unavailable) {
      throw AUTHORITY_UNAVAILABLE.failure();
    }
  }
}
