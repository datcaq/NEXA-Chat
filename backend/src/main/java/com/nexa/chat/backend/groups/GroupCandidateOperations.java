package com.nexa.chat.backend.groups;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executable disposable GROUP TEXT operations. Uses the shared conversation lock and current
 * membership authority. No transport or owner lifecycle policy is registered by this class.
 */
public final class GroupCandidateOperations {
  public record Message(UUID messageId, UUID conversationId, UUID senderUserId,
      String serverSequence, Instant createdAt, String messageType, String body) {}
  public record Membership(UUID conversationId, UUID actorId, UUID periodId,
      long visibilityRevision, Long firstVisibleSequence, long eligibilityEpoch, long liveAfter, String role) {}
  public record SendResult(Message message, boolean created, Membership membership) {}
  public record Page(List<Message> items, String nextCursor, Membership membership) {}
  private record Stored(Message message, UUID period) {}
  private record Cursor(long watermark, long before, long expiresAt) {}
  private record Admission<T>(UUID period, T result) {}

  private static final String COLUMNS =
      "id,conversation_id,sender_id,sender_period_id,payload,created_at,server_sequence ";
  private static final byte[] PURPOSE = "NEXA/GROUP/CANDIDATE/CURSOR/1"
      .getBytes(StandardCharsets.US_ASCII);
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;
  private final GroupMessageMembershipFence fence;
  private final SecretKey cursorKey;
  private final Clock clock;
  private final long cursorTtl;
  private final int maxBodyBytes;
  private final int lockTimeoutMillis;
  private final SecureRandom random = new SecureRandom();

  public GroupCandidateOperations(JdbcTemplate jdbc, PlatformTransactionManager manager,
      GroupMessageMembershipFence fence, SecretKey cursorKey, Clock clock,
      long cursorTtlSeconds, int maxBodyBytes, int lockTimeoutMillis) {
    this.jdbc = Objects.requireNonNull(jdbc);
    this.transaction = new TransactionTemplate(Objects.requireNonNull(manager));
    this.fence = Objects.requireNonNull(fence);
    this.cursorKey = Objects.requireNonNull(cursorKey);
    this.clock = Objects.requireNonNull(clock);
    if (!"AES".equals(cursorKey.getAlgorithm()) || cursorKey.getEncoded().length != 32
        || cursorTtlSeconds < 1 || maxBodyBytes < 1 || lockTimeoutMillis < 1 || lockTimeoutMillis > 8000) {
      throw new IllegalArgumentException("Explicit GROUP cursor/body configuration required");
    }
    this.cursorTtl = cursorTtlSeconds;
    this.maxBodyBytes = maxBodyBytes;
    this.lockTimeoutMillis = lockTimeoutMillis;
  }

  public SendResult send(VerifiedCaller caller, UUID conversationId, UUID clientMessageId, String body) {
    return send(caller, conversationId, null, clientMessageId, body);
  }

  public SendResult send(VerifiedCaller caller, UUID conversationId, UUID expectedPeriod,
      UUID clientMessageId, String body) {
    return send(caller, conversationId, expectedPeriod, clientMessageId, body, membership -> {});
  }

  public SendResult sendSubscribed(VerifiedCaller caller, Membership binding, UUID clientMessageId,
      String body, Runnable checkSubscription) {
    return send(caller, binding.conversationId(), binding.periodId(), clientMessageId, body, membership -> {
      requireSameBinding(membership, binding);
      checkSubscription.run();
    });
  }

  private SendResult send(VerifiedCaller caller, UUID conversationId, UUID expectedPeriod,
      UUID clientMessageId, String body, Consumer<Membership> checkAdmission) {
    return sendAtomic(caller,conversationId,expectedPeriod,clientMessageId,body,checkAdmission, result -> {
      if (!result.created() && Boolean.TRUE.equals(jdbc.queryForObject(
          "select to_regclass('candidate_group_reply') is not null",Boolean.class))) {
        UUID id=result.message().messageId();
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from candidate_group_reply where child=?)",
            Boolean.class,id)) || Boolean.TRUE.equals(jdbc.queryForObject(
            "select exists(select 1 from candidate_group_upload where message_id=? union all select 1 from lab_typed where id=?)",Boolean.class,id,id))) throw concealed();
      }
    });
  }

  SendResult sendAtomic(VerifiedCaller caller, UUID conversationId, UUID expectedPeriod,
      UUID clientMessageId, String body, Consumer<Membership> checkAdmission, Consumer<SendResult> extension) {
    requireOutsideTransaction();
    if (clientMessageId == null || body == null || body.isBlank() || body.indexOf('\0') >= 0
        || body.getBytes(StandardCharsets.UTF_8).length > maxBodyBytes) throw invalid();
    return withDeliveryBoundary(caller, conversationId, expectedPeriod, membership -> {
      checkAdmission.accept(membership);
      List<Stored> prior = jdbc.query("select " + COLUMNS + """
          from group_candidate_text_messages
          where conversation_id=? and sender_id=? and client_message_id=?
          """, GroupCandidateOperations::stored, conversationId, caller.userId(), clientMessageId);
      if (!prior.isEmpty()) {
        Stored original = prior.getFirst();
        if (!original.period().equals(membership.periodId())
            || Long.parseLong(original.message().serverSequence()) < membership.firstVisibleSequence())
          throw concealed();
        if (!original.message().body().equals(body))
          throw new GroupProblem(409, "IDEMPOTENCY_CONFLICT", "Operation payload changed");
        var replay = new SendResult(original.message(), false, membership);
        extension.accept(replay);
        return replay;
      }
      long sequence = jdbc.queryForObject("""
          update group_candidate_streams set last_sequence=last_sequence+1
          where conversation_id=? returning last_sequence
          """, Long.class, conversationId);
      UUID messageId = UUID.randomUUID();
      jdbc.update("""
          insert into group_candidate_text_messages
          (id,conversation_id,sender_id,sender_period_id,client_message_id,payload,server_sequence,current_send)
          values (?,?,?,?,?,?,?,true)
          """, messageId, conversationId, caller.userId(), membership.periodId(), clientMessageId,
          body, sequence);
      Message message = jdbc.queryForObject("select " + COLUMNS
          + " from group_candidate_text_messages where id=?", GroupCandidateOperations::stored,
          messageId).message();
      var created = new SendResult(message, true, membership);
      extension.accept(created);
      return created;
    });
  }

  /** Admission evidence for a subscription. The transport must bind its own connection generation. */
  public Membership subscribe(VerifiedCaller caller, UUID conversationId) {
    return subscribe(caller, conversationId, () -> {});
  }

  /** Reserve only in-memory state here; transport publication must wait for successful return. */
  public Membership subscribe(VerifiedCaller caller, UUID conversationId, Runnable reserve) {
    Objects.requireNonNull(reserve);
    return subscribe(caller, conversationId, membership -> reserve.run());
  }

  /** Bind the reserved transport subscription to this exact admission before transaction commit. */
  public Membership subscribe(VerifiedCaller caller, UUID conversationId, Consumer<Membership> reserve) {
    requireOutsideTransaction();
    Objects.requireNonNull(reserve);
    return withDeliveryBoundary(caller, conversationId, null, membership -> {
      Membership admitted = new Membership(membership.conversationId(), membership.actorId(), membership.periodId(),
          membership.visibilityRevision(), membership.firstVisibleSequence(), membership.eligibilityEpoch(),
          watermark(conversationId), membership.role());
      reserve.accept(admitted);
      return admitted;
    });
  }

  /** Call independently at enqueue and dispatch; successful return owns no database locks. */
  public void requireDelivery(VerifiedCaller caller, Membership expected, UUID messageId) {
    requireDelivery(caller, expected, messageId, () -> {});
  }

  /** Reserve queue space only; never perform a network write from this callback. */
  public void requireDelivery(VerifiedCaller caller, Membership expected, UUID messageId, Runnable reserve) {
    requireOutsideTransaction();
    Objects.requireNonNull(reserve);
    if (expected == null || messageId == null || caller == null
        || !expected.actorId().equals(caller.userId())) throw concealed();
    execute(() -> {
      Membership actual = requireCurrentBinding(caller, expected);
      int count = jdbc.queryForObject("""
          select count(*) from group_candidate_text_messages
          where id=? and conversation_id=? and server_sequence>?
            and server_sequence>=?
          """, Integer.class, messageId, actual.conversationId(), expected.liveAfter(),
          actual.firstVisibleSequence());
      if (count != 1) throw concealed();
      reserve.run();
      return Boolean.TRUE;
    });
  }

  /** Read only committed successors of this connection's server-sampled watermark. */
  public List<Message> liveBatch(VerifiedCaller caller, Membership expected, long after) {
    requireOutsideTransaction();
    return execute(() -> {
      Membership actual = requireCurrentBinding(caller, expected);
      return jdbc.query("select " + COLUMNS + """
          from group_candidate_text_messages where conversation_id=? and server_sequence>=?
          and server_sequence>? and sender_id<>? order by server_sequence limit 16
          """, GroupCandidateOperations::stored, actual.conversationId(), actual.firstVisibleSequence(),
          Math.max(expected.liveAfter(), after), caller.userId()).stream().map(Stored::message).toList();
    });
  }

  public void revalidateSubscription(VerifiedCaller caller, Membership expected) {
    requireOutsideTransaction();
    execute(() -> requireCurrentBinding(caller, expected));
  }

  private Membership requireCurrentBinding(VerifiedCaller caller, Membership expected) {
    if (caller == null || expected == null || !expected.actorId().equals(caller.userId())) throw concealed();
    Membership actual = current(caller, expected.conversationId());
    requireSameBinding(actual, expected);
    return actual;
  }

  private static void requireSameBinding(Membership actual, Membership expected) {
    if (actual.firstVisibleSequence() == null || !actual.actorId().equals(expected.actorId())
        || !actual.periodId().equals(expected.periodId())
        || actual.visibilityRevision() != expected.visibilityRevision()
        || actual.eligibilityEpoch() != expected.eligibilityEpoch()
        || !Objects.equals(actual.firstVisibleSequence(), expected.firstVisibleSequence())) throw concealed();
  }

  public Membership resolveMembership(VerifiedCaller caller, UUID conversationId) {
    requireOutsideTransaction();
    return execute(() -> current(caller, conversationId));
  }

  public Page history(VerifiedCaller caller, UUID conversationId, int limit, String token) {
    requireOutsideTransaction();
    if (limit < 1 || limit > 100) throw invalid();
    return execute(() -> {
      Membership membership = current(caller, conversationId);
      if (membership.firstVisibleSequence() == null) {
        throw new GroupProblem(409, "HISTORY_UNAVAILABLE", "History visibility is unavailable");
      }
      long currentWatermark = watermark(conversationId);
      Cursor cursor = token == null ? new Cursor(currentWatermark, Long.MAX_VALUE,
          Math.addExact(clock.instant().getEpochSecond(), cursorTtl))
          : open(caller, membership, limit, token);
      if (cursor.watermark() > currentWatermark) throw invalidCursor();
      List<Stored> rows = jdbc.query("select " + COLUMNS + """
          from group_candidate_text_messages where conversation_id=? and server_sequence>=?
          and server_sequence<=? and server_sequence<? order by server_sequence desc limit ?
          """, GroupCandidateOperations::stored, conversationId, membership.firstVisibleSequence(),
          cursor.watermark(), cursor.before(), limit + 1);
      boolean more = rows.size() > limit;
      List<Message> messages = new ArrayList<>();
      for (Stored row : rows.subList(0, Math.min(limit, rows.size()))) messages.add(row.message());
      String next = more ? seal(caller, membership, limit, new Cursor(cursor.watermark(),
          Long.parseLong(messages.getLast().serverSequence()), cursor.expiresAt())) : null;
      return new Page(List.copyOf(messages), next, membership);
    });
  }

  private long watermark(UUID conversationId) {
    return jdbc.queryForObject("select last_sequence from group_candidate_streams where conversation_id=?",
        Long.class, conversationId);
  }

  private <T> T withDeliveryBoundary(VerifiedCaller caller, UUID conversationId, UUID expectedPeriod,
      java.util.function.Function<Membership, T> action) {
    Admission<T> admission = execute(() -> {
      Membership membership = current(caller, conversationId);
      if (expectedPeriod != null && !expectedPeriod.equals(membership.periodId())) throw concealed();
      if (membership.firstVisibleSequence() != null) {
        return new Admission<>(membership.periodId(), action.apply(membership));
      }
      // The conversation lock is already held. Lock the authoritative allocator before
      // persisting the prospective boundary and committing this initialization transaction.
      Long boundary = jdbc.queryForObject("""
          select last_sequence+1 from group_candidate_streams where conversation_id=? for update
          """, Long.class, conversationId);
      int updated = jdbc.update("""
          update group_candidate_membership_periods
          set first_visible_sequence=?, visibility_revision=visibility_revision+1
          where id=? and first_visible_sequence is null and ended_at is null
          """, boundary, membership.periodId());
      if (updated != 1) throw unavailable();
      return new Admission<T>(membership.periodId(), null);
    });
    if (admission.result() != null) return admission.result();
    return execute(() -> {
      Membership membership = current(caller, conversationId);
      if (!membership.periodId().equals(admission.period())) throw concealed();
      if (membership.firstVisibleSequence() == null) throw unavailable();
      return action.apply(membership);
    });
  }

  private Membership current(VerifiedCaller caller, UUID conversationId) {
    if (conversationId == null) throw concealed();
    fence.requireActive(caller, conversationId);
    List<Membership> periods = jdbc.query("""
        select cm.role,p.id,p.visibility_revision,p.first_visible_sequence,e.revision as eligibility_epoch
        from group_candidate_membership_periods p
        join conversation_members cm on cm.conversation_id=p.conversation_id
          and cm.user_id=p.user_id and cm.status='ACTIVE'
        join nexa_relationship_candidate.account_eligibility e on e.user_id=p.user_id and e.eligible
        where p.conversation_id=? and p.user_id=? and p.ended_at is null for share of p,e
        """, (row, index) -> {
          Long first = row.getObject("first_visible_sequence", Long.class);
          return new Membership(conversationId, caller.userId(), row.getObject("id", UUID.class),
              row.getLong("visibility_revision"), first, row.getLong("eligibility_epoch"), 0, row.getString("role"));
        }, conversationId, caller.userId());
    if (periods.size() != 1) throw concealed();
    if (!caller.withinTokenLifetime()) throw new GroupProblem(401, "UNAUTHENTICATED", "Authentication required");
    return periods.getFirst();
  }

  private String seal(VerifiedCaller caller, Membership membership, int limit, Cursor cursor) {
    byte[] nonce = new byte[12];
    random.nextBytes(nonce);
    try {
      ByteBuffer data = ByteBuffer.allocate(16 * 4 + 8 * 6 + 4);
      uuid(data, membership.actorId()); uuid(data, caller.sessionId());
      uuid(data, membership.conversationId()); uuid(data, membership.periodId());
      data.putLong(membership.visibilityRevision()).putLong(membership.firstVisibleSequence())
          .putLong(membership.eligibilityEpoch())
          .putLong(cursor.watermark()).putLong(cursor.before()).putLong(cursor.expiresAt()).putInt(limit);
      Cipher cipher = cipher(Cipher.ENCRYPT_MODE, nonce);
      byte[] encrypted = cipher.doFinal(data.array());
      return Base64.getUrlEncoder().withoutPadding().encodeToString(
          ByteBuffer.allocate(1 + nonce.length + encrypted.length).put((byte) 1).put(nonce).put(encrypted).array());
    } catch (GeneralSecurityException failure) { throw unavailable(); }
  }

  private Cursor open(VerifiedCaller caller, Membership membership, int limit, String token) {
    if (token.length() > 1024) throw invalidCursor();
    try {
      byte[] encoded = Base64.getUrlDecoder().decode(token);
      if (encoded.length != 1 + 12 + 16 * 4 + 8 * 6 + 4 + 16
          || !Base64.getUrlEncoder().withoutPadding().encodeToString(encoded).equals(token))
        throw invalidCursor();
      ByteBuffer envelope = ByteBuffer.wrap(encoded);
      if (envelope.get() != 1) throw invalidCursor();
      byte[] nonce = new byte[12]; envelope.get(nonce);
      byte[] encrypted = new byte[envelope.remaining()]; envelope.get(encrypted);
      ByteBuffer data = ByteBuffer.wrap(cipher(Cipher.DECRYPT_MODE, nonce).doFinal(encrypted));
      if (!uuid(data).equals(membership.actorId()) || !uuid(data).equals(caller.sessionId())
          || !uuid(data).equals(membership.conversationId()) || !uuid(data).equals(membership.periodId())
          || data.getLong() != membership.visibilityRevision()
          || data.getLong() != membership.firstVisibleSequence()
          || data.getLong() != membership.eligibilityEpoch()) throw invalidCursor();
      Cursor cursor = new Cursor(data.getLong(), data.getLong(), data.getLong());
      if (data.getInt() != limit || cursor.watermark() < 0 || cursor.before() < 1
          || cursor.before() > cursor.watermark()
          || clock.instant().getEpochSecond() >= cursor.expiresAt()) throw invalidCursor();
      return cursor;
    } catch (GeneralSecurityException | IllegalArgumentException failure) { throw invalidCursor(); }
  }

  private Cipher cipher(int mode, byte[] nonce) throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, cursorKey, new GCMParameterSpec(128, nonce));
    cipher.updateAAD(PURPOSE);
    return cipher;
  }

  private <T> T execute(java.util.function.Supplier<T> action) {
    try { return transaction.execute(status -> {
      jdbc.execute("SET LOCAL lock_timeout = '" + lockTimeoutMillis + "ms'");
      return action.get();
    }); }
    catch (DataAccessException | TransactionException failure) { throw unavailable(failure); }
  }

  private static Stored stored(ResultSet row, int index) throws SQLException {
    return new Stored(new Message(row.getObject("id", UUID.class),
        row.getObject("conversation_id", UUID.class), row.getObject("sender_id", UUID.class),
        Long.toString(row.getLong("server_sequence")), row.getTimestamp("created_at").toInstant(),
        "TEXT", row.getString("payload")), row.getObject("sender_period_id", UUID.class));
  }
  private static void uuid(ByteBuffer data, UUID value) {
    data.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
  }
  private static UUID uuid(ByteBuffer data) { return new UUID(data.getLong(), data.getLong()); }
  private static void requireOutsideTransaction() {
    if (TransactionSynchronizationManager.isActualTransactionActive())
      throw new IllegalStateException("GROUP operations must own their commit boundary");
  }
  private static GroupProblem invalid() { return new GroupProblem(400, "INVALID_REQUEST", "Invalid request"); }
  private static GroupProblem invalidCursor() { return new GroupProblem(400, "INVALID_CURSOR", "Invalid cursor"); }
  private static GroupProblem concealed() { return new GroupProblem(404, "NOT_FOUND", "Group not found"); }
  private static GroupProblem unavailable() {
    return new GroupProblem(503, "AUTHORITY_UNAVAILABLE", "Authority unavailable");
  }
  private static GroupProblem unavailable(Throwable cause) {
    return new GroupProblem(503, "AUTHORITY_UNAVAILABLE", "Authority unavailable", cause);
  }
}
