package com.nexa.chat.backend.messaging;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.messaging.DirectMessagingService.Message;
import com.nexa.chat.backend.messaging.DirectMessagingService.Send;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** PostgreSQL operations enlisted in the caller's transaction. */
final class DirectMessageStore {
  private static final int AUTHORITY_LOCK = 0x4e584441;
  private static final int CLIENT_KEY_LOCK = 0x4e58444b;
  private static final String MESSAGE_COLUMNS =
      "id, conversation_id, sender_id, client_message_id, payload, created_at, server_sequence, "
      + "to_jsonb(m)->>'media_items' as items";
  private static final RowMapper<Message> MESSAGE = (rs, row) -> Message.fromStorage(
      rs.getObject("id", UUID.class),
      rs.getObject("conversation_id", UUID.class),
      rs.getObject("sender_id", UUID.class),
      rs.getObject("client_message_id", UUID.class),
      rs.getString("payload"),
      rs.getObject("created_at", OffsetDateTime.class).toInstant(),
      rs.getLong("server_sequence"), rs.getString("items"));

  private final JdbcTemplate jdbc;

  DirectMessageStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  void limitLockWait() {
    jdbc.execute("set local lock_timeout = '8s'");
  }

  void lockAuthority(AccountPair pair) {
    lock(AUTHORITY_LOCK, authorityKey(pair));
  }

  void lockAuthority(AccountPair requested, AccountPair original) {
    int requestedKey = authorityKey(requested);
    int originalKey = requested.equals(original) ? requestedKey : authorityKey(original);
    // Sort the actual PostgreSQL lock resources, including when distinct pairs hash to one key.
    lock(AUTHORITY_LOCK, Math.min(requestedKey, originalKey));
    if (requestedKey != originalKey) {
      lock(AUTHORITY_LOCK, Math.max(requestedKey, originalKey));
    }
  }

  void lockAuthority(List<DirectRow> candidates) {
    var keys = new java.util.TreeSet<Integer>();
    for (DirectRow candidate : candidates) keys.add(authorityKey(candidate.pair()));
    for (int key : keys) lock(AUTHORITY_LOCK, key);
  }

  void lockClientKey(UUID senderId, UUID clientMessageId) {
    lock(CLIENT_KEY_LOCK, lockKey(senderId + ":" + clientMessageId));
  }

  private int authorityKey(AccountPair pair) {
    return lockKey(pair.low() + ":" + pair.high());
  }

  private int lockKey(String value) {
    return jdbc.queryForObject("select hashtext(?)", Integer.class, value);
  }

  private void lock(int namespace, int key) {
    jdbc.query("select pg_advisory_xact_lock(?, ?)", rs -> {}, namespace, key);
  }

  Optional<UUID> findConversation(AccountPair pair) {
    return jdbc.query("""
        select conversation_id from direct_pairs where account_low = ? and account_high = ?
        """, (rs, row) -> rs.getObject(1, UUID.class), pair.low(), pair.high()).stream().findFirst();
  }

  Optional<AccountPair> findPair(UUID conversationId) {
    return jdbc.query("""
        select account_low, account_high from direct_pairs where conversation_id = ?
        """, (rs, row) -> new AccountPair(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
        conversationId).stream().findFirst();
  }

  UUID createConversation(AccountPair pair) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        insert into conversations (id, type, title, created_at, updated_at)
        values (?, 'DIRECT', '', statement_timestamp(), statement_timestamp())
        """, id);
    jdbc.update("""
        insert into direct_pairs (conversation_id, account_low, account_high) values (?, ?, ?)
        """, id, pair.low(), pair.high());
    jdbc.update("""
        insert into conversation_members (id, conversation_id, user_id, role, status, joined_at)
        values (?, ?, ?, 'MEMBER', 'ACTIVE', statement_timestamp()),
               (?, ?, ?, 'MEMBER', 'ACTIVE', statement_timestamp())
        """, UUID.randomUUID(), id, pair.low(), UUID.randomUUID(), id, pair.high());
    return id;
  }

  Optional<AccountPair> findMessagePair(UUID sender, UUID clientKey) {
    return jdbc.query("""
        select p.account_low, p.account_high
        from direct_text_messages m join direct_pairs p on p.conversation_id = m.conversation_id
        where m.sender_id = ? and m.client_message_id = ?
        """, (rs, row) -> new AccountPair(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
        sender, clientKey).stream().findFirst();
  }

  record StoredMessage(Message message, UUID authorityBinding) {
    boolean matches(Send operation) {
      return message.conversationId().equals(operation.conversationId())
          && authorityBinding.equals(operation.originalBinding())
          && message.text().equals(operation.text())
          && message.attachments().stream().map(MediaSettlement.Item::attachmentId).toList()
              .equals(operation.attachments());
    }
  }

  Optional<StoredMessage> findMessage(UUID sender, UUID clientKey) {
    return jdbc.query("select " + MESSAGE_COLUMNS + """
        , authority_binding from direct_text_messages m where sender_id = ? and client_message_id = ?
        """, (rs, row) -> new StoredMessage(MESSAGE.mapRow(rs, row),
        rs.getObject("authority_binding", UUID.class)), sender, clientKey).stream().findFirst();
  }

  boolean isLabReply(UUID id) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('candidate_direct_reply') is not null",Boolean.class))
        && Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from candidate_direct_reply where child=? union all select 1 from lab_typed where id=?)",Boolean.class,id,id));
  }

  Optional<Long> allocateSequence(UUID conversationId) {
    return jdbc.query("""
        update direct_pairs set last_sequence = last_sequence + 1
        where conversation_id = ? and last_sequence < 9223372036854775807
        returning last_sequence
        """, (rs, row) -> rs.getLong(1), conversationId).stream().findFirst();
  }

  List<MediaSettlement.Item> lockMedia(MediaSettlement.Trace trace) {
    return MediaSettlement.lock(jdbc,trace);
  }

  Message insertMedia(UUID sender, Send op, long sequence, List<MediaSettlement.Item> items, MediaSettlement.Trace trace) {
    // V2 forbids a zero-byte payload. Only MEDIA rows use a one-byte framing prefix.
    Message result = jdbc.queryForObject("""
        insert into direct_text_messages as m
          (id,conversation_id,sender_id,client_message_id,authority_binding,payload,server_sequence,
           media_items,media_fingerprint)
        values (?,?,?,?,?,?,?,?::jsonb,?) returning
        """ + MESSAGE_COLUMNS,MESSAGE,UUID.randomUUID(),op.conversationId(),sender,op.clientMessageId(),
        op.originalBinding(),"~"+op.text(),sequence,MediaSettlement.encode(items),
        MediaSettlement.fingerprint(sender,op,items));
    MediaSettlement.link(jdbc,result.id(),items,trace);
    return result;
  }

  Message insertMessage(UUID sender, Send operation, long sequence) {
    return jdbc.queryForObject("""
        insert into direct_text_messages as m
          (id, conversation_id, sender_id, client_message_id, authority_binding, payload, server_sequence)
        values (?, ?, ?, ?, ?, ?, ?)
        returning
        """ + MESSAGE_COLUMNS, MESSAGE, UUID.randomUUID(), operation.conversationId(), sender,
        operation.clientMessageId(), operation.originalBinding(), operation.text(), sequence);
  }

  record DirectRow(UUID id, AccountPair pair, java.time.Instant createdAt) {}

  private static final RowMapper<DirectRow> DIRECT_ROW = (rs, row) ->
      new DirectRow(rs.getObject(1, UUID.class),
          new AccountPair(rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)),
          rs.getObject(4, OffsetDateTime.class).toInstant());

  Optional<DirectRow> directRow(UUID conversationId) {
    return jdbc.query("""
        select c.id, p.account_low, p.account_high, c.created_at
        from direct_pairs p join conversations c on c.id=p.conversation_id
        where c.id=? and c.type='DIRECT'
        """, DIRECT_ROW, conversationId).stream().findFirst();
  }

  List<DirectRow> directCandidates(UUID actor, UUID after, int limit) {
    return jdbc.query("""
        select c.id, p.account_low, p.account_high, c.created_at
        from direct_pairs p join conversations c on c.id=p.conversation_id
        where c.type='DIRECT' and (p.account_low=? or p.account_high=?)
          and (cast(? as uuid) is null or c.id>?)
        order by c.id limit ?
        """, DIRECT_ROW, actor, actor, after, after, limit);
  }

  record SequenceInterval(long first, long last) {
    SequenceInterval {
      if (first < 1 || last < first) throw new IllegalArgumentException("Invalid visible interval");
    }
  }

  List<Message> newestVisible(UUID conversationId, long watermark, Long before, int limit,
                             List<SequenceInterval> intervals) {
    if (intervals.isEmpty()) return List.of();
    return jdbc.query(connection -> {
      var statement = connection.prepareStatement("select " + MESSAGE_COLUMNS + " " + """
          from direct_text_messages m
          where conversation_id = ? and server_sequence <= ?
            and (cast(? as bigint) is null or server_sequence < ?)
            and exists (
              select 1 from unnest(cast(? as bigint[]), cast(? as bigint[])) as v(first_seq, last_seq)
              where m.server_sequence between v.first_seq and v.last_seq)
          order by server_sequence desc limit ?
          """);
      statement.setObject(1, conversationId);
      statement.setLong(2, watermark);
      statement.setObject(3, before);
      statement.setObject(4, before);
      statement.setArray(5, connection.createArrayOf("bigint",
          intervals.stream().map(SequenceInterval::first).toArray(Long[]::new)));
      statement.setArray(6, connection.createArrayOf("bigint",
          intervals.stream().map(SequenceInterval::last).toArray(Long[]::new)));
      statement.setInt(7, limit);
      return statement;
    }, MESSAGE);
  }

  long watermark(UUID conversationId) {
    return jdbc.queryForObject(
        "select last_sequence from direct_pairs where conversation_id = ?", Long.class, conversationId);
  }

  List<Message> history(UUID conversationId, long after, long watermark, int limit) {
    return jdbc.query("select " + MESSAGE_COLUMNS + """
         from direct_text_messages m
         where conversation_id = ? and server_sequence > ? and server_sequence <= ?
         order by server_sequence
         limit ?
        """, MESSAGE, conversationId, after, watermark, limit);
  }
}
