package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectMessagingService.Failure.*;
import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import java.util.zip.CRC32;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = {"spring.flyway.enabled=false", "NEXA_AUTH_ISSUER="})
@Testcontainers
class DirectPostgresTest {
  private static final String V1 = "classpath:db/migration";
  private static final String CANDIDATE = "classpath:db/direct-candidate";
  private static final String CANDIDATE_FILE = "db/direct-candidate/V2__direct_text_candidate.sql";
  private static final String HISTORY =
      "select version, script, checksum, success from flyway_schema_history "
          + "where version is not null order by installed_rank";
  private static final UUID LOW = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID HIGH = UUID.fromString("80000000-0000-0000-0000-000000000001");
  private static final UUID THIRD = UUID.fromString("ffffffff-0000-0000-0000-000000000001");
  private static final AccountPair PAIR = new AccountPair(LOW, HIGH);
  private static final AccountPair OTHER_PAIR = new AccountPair(LOW, THIRD);
  private static final long PAIR_LOCK_NAMESPACE = 0x4e584441L;
  private static final long CLIENT_KEY_LOCK_NAMESPACE = 0x4e58444bL;
  private static final int WAIT_SECONDS = 10;

  @Container static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");

  @BeforeAll
  static void migrate() throws Exception {
    DataSource source = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
    JdbcTemplate jdbc = new JdbcTemplate(source);
    Flyway v1 = Flyway.configure().dataSource(source).locations(V1).load();
    assertEquals(1, v1.migrate().migrationsExecuted);
    var before = jdbc.queryForList(HISTORY);
    assertEquals(1, before.size());
    assertEquals("1", before.getFirst().get("version"));
    assertEquals(true, before.getFirst().get("success"));
    // Preserve a V1 GROUP and membership across the additive candidate.
    UUID group = UUID.randomUUID();
    jdbc.update("insert into users values (?)", LOW);
    jdbc.update("insert into conversations values (?, 'GROUP', 'Legacy', null, now(), now())", group);
    jdbc.update("""
        insert into conversation_members (id, conversation_id, user_id, role, status, joined_at)
        values (?, ?, ?, 'OWNER', 'ACTIVE', now())
        """, UUID.randomUUID(), group, LOW);

    Flyway candidate = Flyway.configure().dataSource(source).locations(V1, CANDIDATE).load();
    assertEquals(1, candidate.migrate().migrationsExecuted);
    candidate.validate();
    var after = jdbc.queryForList(HISTORY);
    assertEquals(2, after.size());
    assertEquals(before.getFirst(), after.getFirst());
    assertEquals("2", after.getLast().get("version"));
    assertEquals(true, after.getLast().get("success"));
    assertEquals(candidateChecksum(), after.getLast().get("checksum"));
    assertEquals("Legacy", jdbc.queryForObject("select title from conversations where id=?", String.class, group));
    assertEquals("OWNER", jdbc.queryForObject(
        "select role from conversation_members where conversation_id=?", String.class, group));
    System.out.println("DIRECT PostgreSQL version: " + jdbc.queryForObject("show server_version", String.class));
    System.out.println("DIRECT Flyway before: " + before);
    System.out.println("DIRECT Flyway after: " + after);
  }

  private static int candidateChecksum() throws Exception {
    var stream = Objects.requireNonNull(DirectPostgresTest.class.getClassLoader().getResourceAsStream(CANDIDATE_FILE));
    CRC32 crc = new CRC32();
    try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      for (String line; (line = reader.readLine()) != null; ) {
        crc.update(line.getBytes(StandardCharsets.UTF_8));
      }
    }
    return (int) crc.getValue();
  }

  @DynamicPropertySource
  static void databaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", db::getJdbcUrl);
    registry.add("spring.datasource.username", db::getUsername);
    registry.add("spring.datasource.password", db::getPassword);
  }

  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager manager;
  @Autowired com.nexa.chat.backend.conversation.ConversationRepository conversations;
  private ExecutorService workers;
  private Fixtures authority;
  private DirectMessagingService service;
  private Ticket alice;
  private Ticket bob;
  private Ticket outsider;
  private UUID binding;
  private UUID bobBinding;

  @BeforeEach
  void seed() {
    jdbc.execute("truncate conversations, users cascade");
    jdbc.update("insert into users values (?), (?), (?)", LOW, HIGH, THIRD);
    workers = Executors.newFixedThreadPool(2);
    authority = new Fixtures();
    service = new DirectMessagingService(jdbc, manager, authority);
    alice = authority.ticket(LOW);
    bob = authority.ticket(HIGH);
    outsider = authority.ticket(THIRD);
    binding = authority.grant(alice, PAIR);
    bobBinding = authority.grant(bob, PAIR);
  }

  @AfterEach
  void stopWorkers() throws InterruptedException {
    workers.shutdownNow();
    assertTrue(workers.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
  }

  @Test
  void firstSendAndIdenticalRetryReturnOriginalCommittedResult() {
    UUID conversation = open();
    Send send = send(conversation, "first");
    Message first = service.send(alice, send);
    assertEquals(1L, first.serverSequence());
    assertEquals(LOW, first.senderId());
    assertNotNull(first.id());
    assertEquals(send.clientMessageId(), first.clientMessageId());
    assertEquals(binding, jdbc.queryForObject(
        "select authority_binding from direct_text_messages where id=?", UUID.class, first.id()));
    assertEquals(first, service.send(alice, send));
    assertEquals(List.of(first), service.history(bob, conversation, null, 10).messages());
    assertState(conversation, 1, 1);
  }

  @Test
  void concurrentSameKeyUsesOneMessageAndOneSequence() throws Exception {
    UUID conversation = open();
    Send send = send(conversation, "concurrent");
    var result = contend(() -> service.send(alice, send), () -> service.send(alice, send), false);
    assertEquals(result.first(), result.second());
    assertState(conversation, 1, 1);
  }

  @Test
  void changedTextConversationOrOriginalBindingCannotRebindKey() {
    UUID conversation = open();
    Send send = send(conversation, "frozen");
    Message first = service.send(alice, send);
    rejected(IDEMPOTENCY_CONFLICT, () -> service.send(alice,
        new Send(conversation, send.clientMessageId(), binding, "frozen ")));
    UUID changedBinding = authority.grant(alice, PAIR);
    rejected(IDEMPOTENCY_CONFLICT, () -> service.send(alice,
        new Send(conversation, send.clientMessageId(), changedBinding, send.text())));
    UUID other = service.open(alice, THIRD);
    UUID otherBinding = authority.grant(alice, AccountPair.of(LOW, THIRD));
    rejected(IDEMPOTENCY_CONFLICT, () -> service.send(alice,
        new Send(other, send.clientMessageId(), otherBinding, send.text())));
    assertEquals(first, service.send(alice, send));
    assertState(conversation, 1, 1);
    assertState(other, 0, 0);
  }

  @Test
  void hiddenOriginalConversationDeniesCrossConversationKeyReuse() {
    UUID original = open();
    UUID requested = service.open(alice, THIRD);
    Send first = send(original, "hidden original text");
    Message committed = service.send(alice, first);
    Send crossConversation = new Send(requested, first.clientMessageId(),
        authority.grant(alice, AccountPair.of(LOW, THIRD)), "requested text");

    authority.changeDisclosure(LOW, PAIR, false);
    assertTrue(service.history(alice, requested, null, 10).messages().isEmpty());
    Rejected denied = rejected(DENIED, () -> service.send(alice, crossConversation));
    assertEquals("DENIED", denied.getMessage());
    assertNull(denied.getCause());
    assertEquals(List.of(committed), service.history(bob, original, null, 10).messages());
    assertState(original, 1, 1);
    assertState(requested, 0, 0);
  }

  @Test
  void sameSenderKeySerializesAcrossDistinctConversations() throws Exception {
    UUID conversation = open();
    UUID other = service.open(alice, THIRD);
    Send first = send(conversation, "first");
    Send second = new Send(other, first.clientMessageId(),
        authority.grant(alice, AccountPair.of(LOW, THIRD)), "second");
    var result = contend(() -> service.send(alice, first),
        () -> rejected(IDEMPOTENCY_CONFLICT, () -> service.send(alice, second)), false);
    assertEquals(1L, result.first().serverSequence());
    assertEquals(IDEMPOTENCY_CONFLICT, result.second().failure());
    assertEquals(CLIENT_KEY_LOCK_NAMESPACE, result.waitingLock().namespace());
    assertEquals(2, result.waitingTransactions().size());
    assertNotEquals(result.waitingTransactions().getFirst(), result.waitingTransactions().getLast());
    System.out.println("DIRECT lock set discovery restarted the contender transaction: "
        + result.waitingTransactions());
    assertState(conversation, 1, 1);
    assertState(other, 0, 0);
  }

  @Test
  void oppositeRequestedAndOriginalPairsTakeTheSameFirstLock() throws Exception {
    UUID first = open();
    UUID other = service.open(alice, THIRD);
    UUID otherBinding = authority.grant(alice, OTHER_PAIR);
    Send inFirst = send(first, "original first pair");
    Send inOther = new Send(other, UUID.randomUUID(), otherBinding, "original other pair");
    Message firstMessage = service.send(alice, inFirst);
    Message otherMessage = service.send(alice, inOther);
    Send intoFirst = new Send(first, inOther.clientMessageId(), binding, "conflict into first");
    Send intoOther = new Send(other, inFirst.clientMessageId(), otherBinding, "conflict into other");

    int firstPairKey = pairLockKey(PAIR);
    int otherPairKey = pairLockKey(OTHER_PAIR);
    assertNotEquals(firstPairKey, otherPairKey);
    Send requestingLowerLock = firstPairKey < otherPairKey ? intoFirst : intoOther;
    Send requestingHigherLock = firstPairKey < otherPairKey ? intoOther : intoFirst;
    var result = contend(
        () -> rejected(IDEMPOTENCY_CONFLICT, () -> service.send(alice, requestingLowerLock)),
        () -> rejected(IDEMPOTENCY_CONFLICT, () -> service.send(alice, requestingHigherLock)),
        false, true);

    assertEquals(PAIR_LOCK_NAMESPACE, result.waitingLock().namespace());
    assertEquals(Integer.toUnsignedLong(Math.min(firstPairKey, otherPairKey)),
        result.waitingLock().key());
    assertEquals(1, result.waitingTransactions().size());
    assertEquals(List.of(firstMessage), service.history(alice, first, null, 10).messages());
    assertEquals(List.of(otherMessage), service.history(alice, other, null, 10).messages());
    assertState(first, 1, 1);
    assertState(other, 1, 1);
  }

  @Test
  void originalScopeRevocationBeforeConflictReturnsDenial() throws Exception {
    UUID original = open();
    UUID requested = service.open(alice, THIRD);
    Send first = send(original, "original");
    Message committed = service.send(alice, first);
    Send crossConversation = new Send(requested, first.clientMessageId(),
        authority.grant(alice, OTHER_PAIR), "requested");
    var result = contend(() -> authority.changeDisclosure(LOW, PAIR, false),
        () -> rejected(DENIED, () -> service.send(alice, crossConversation)), false);

    assertEquals(PAIR_LOCK_NAMESPACE, result.waitingLock().namespace());
    assertEquals(Integer.toUnsignedLong(pairLockKey(PAIR)), result.waitingLock().key());
    assertEquals("DENIED", result.second().getMessage());
    assertEquals(List.of(committed), service.history(bob, original, null, 10).messages());
    assertTrue(service.history(alice, requested, null, 10).messages().isEmpty());
    assertState(original, 1, 1);
    assertState(requested, 0, 0);
  }

  @Test
  void differentSendersMayUseSameClientMessageId() {
    UUID conversation = open();
    Send send = send(conversation, "alice");
    Message first = service.send(alice, send);
    Message second = service.send(bob, new Send(conversation, send.clientMessageId(), bobBinding, "bob"));
    assertNotEquals(first.id(), second.id());
    assertEquals(HIGH, second.senderId());
    assertEquals(2L, second.serverSequence());
    assertState(conversation, 2, 2);
  }

  @Test
  void committedHistoryKeepsWatermarkAcrossPages() {
    UUID conversation = open();
    var first = service.send(alice, send(conversation, "first"));
    var second = service.send(alice, send(conversation, "second"));
    var page = service.history(bob, conversation, null, 1);
    assertEquals(List.of(first), page.messages());
    assertEquals(new Continuation(1, 2), page.next());
    var third = service.send(alice, send(conversation, "later"));
    var rest = service.history(bob, conversation, page.next(), 1);
    assertEquals(List.of(second), rest.messages());
    assertEquals(2L, rest.watermark());
    assertNull(rest.next());
    assertEquals(List.of(first, second, third), service.history(bob, conversation, null, 3).messages());
    assertThrows(IllegalArgumentException.class, () -> service.history(bob, conversation, null, 101));
    assertThrows(IllegalArgumentException.class,
        () -> service.history(bob, conversation, new Continuation(0, 100), 1));
  }

  @Test
  void unauthorizedSendAndHistoryDoNotWriteOrDisclose() {
    UUID conversation = open();
    var operation = send(conversation, "denied");
    rejected(DENIED, () -> service.send(outsider, operation));
    rejected(DENIED, () -> service.send(new Ticket(UUID.randomUUID()), operation));
    rejected(DENIED, () -> service.send(bob, operation));
    rejected(DENIED, () -> service.history(outsider, conversation, null, 10));
    assertState(conversation, 0, 0);
  }

  @Test
  void retiredBindingReplaysOnlyWhenExactAndCurrentlyDisclosable() {
    UUID conversation = open();
    Send operation = send(conversation, "original");
    Message first = service.send(alice, operation);
    authority.retire(binding);
    assertEquals(first, service.send(alice, operation));
    UUID replacementBinding = authority.grant(alice, PAIR);
    rejected(IDEMPOTENCY_CONFLICT, () -> service.send(alice,
        new Send(conversation, operation.clientMessageId(), replacementBinding, operation.text())));
    assertEquals(binding, jdbc.queryForObject(
        "select authority_binding from direct_text_messages where id=?", UUID.class, first.id()));
    assertEquals(first, service.send(alice, operation));
    rejected(DENIED, () -> service.send(alice,
        new Send(conversation, operation.clientMessageId(), binding, "changed")));
    rejected(DENIED, () -> service.send(alice, send(conversation, "absent")));
    authority.changeDisclosure(LOW, PAIR, false);
    authority.changeDisclosure(HIGH, PAIR, false);
    var hidden = rejected(DENIED, () -> service.send(alice, operation));
    var absent = rejected(DENIED, () -> service.send(alice, send(conversation, "absent")));
    assertEquals(hidden.getMessage(), absent.getMessage());
    rejected(DENIED, () -> service.history(bob, conversation, null, 10));
    assertState(conversation, 1, 1);
  }

  @Test
  void reverseOpensWaitAndCommitOnePairWithTwoCanonicalMemberships() throws Exception {
    var result = contend(() -> service.open(alice, HIGH), () -> service.open(bob, LOW), false);
    assertEquals(result.first(), result.second());
    assertEquals(1L, count("select count(*) from conversations where type='DIRECT'"));
    assertEquals(1L, count("select count(*) from direct_pairs"));
    assertEquals(List.of(LOW, HIGH), jdbc.queryForList("""
        select user_id from conversation_members where conversation_id=? and role='MEMBER'
        and status='ACTIVE' order by user_id
        """, UUID.class, result.first()));
    assertThrows(IllegalArgumentException.class, () -> service.open(alice, LOW));
  }

  @Test
  void canonicalMembershipAndGroupIsolationAreDatabaseEnforced() {
    UUID direct = open();
    UUID group = UUID.randomUUID();
    jdbc.update("insert into conversations values (?,'GROUP','Study',null,now(),now())", group);
    insertMember(group, LOW, "OWNER");
    insertMember(group, HIGH, "MEMBER");
    insertMember(group, THIRD, "MEMBER");
    assertThrows(DataAccessException.class, () -> insertMember(direct, THIRD, "MEMBER"));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "delete from conversation_members where conversation_id=? and user_id=?", direct, LOW));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "update conversation_members set status='LEFT' where conversation_id=? and user_id=?", direct, LOW));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "insert into direct_pairs (conversation_id, account_low, account_high) values (?, ?, ?)",
        group, LOW, HIGH));
    var missingMember = assertThrows(RuntimeException.class, () -> new TransactionTemplate(manager).executeWithoutResult(tx -> {
      UUID orphan = UUID.randomUUID();
      jdbc.update("insert into conversations values (?,'DIRECT','',null,now(),now())", orphan);
      jdbc.update("insert into direct_pairs (conversation_id, account_low, account_high) values (?, ?, ?)",
          orphan, HIGH, THIRD);
      insertMember(orphan, HIGH, "MEMBER");
    }));
    assertEquals("23503", assertInstanceOf(java.sql.SQLException.class, rootCause(missingMember)).getSQLState());
    assertEquals(1L, count("select count(*) from conversations where type='DIRECT'"));
    assertEquals(List.of(group), conversations.mine(LOW, org.springframework.data.domain.PageRequest.of(0, 10))
        .getContent().stream().map(entry -> entry.id).toList());
    rejected(DENIED, () -> service.send(alice, send(group, "wrong type")));
    rejected(DENIED, () -> service.history(alice, group, null, 10));
  }

  @Test
  void distinctKeysGetUniqueCommittedSequences() throws Exception {
    UUID conversation = open();
    Send first = send(conversation, "one");
    Send second = send(conversation, "two");
    var result = contend(() -> service.send(alice, first), () -> service.send(alice, second), false);
    assertEquals(1L, result.first().serverSequence());
    assertEquals(2L, result.second().serverSequence());
    assertState(conversation, 2, 2);
  }

  @Test
  void rolledBackFirstAttemptLeavesSequenceAvailableToWaitingContender() throws Exception {
    UUID conversation = open();
    Send send = send(conversation, "recover");
    var result = contend(() -> service.send(alice, send), () -> service.send(alice, send), true);
    assertNull(result.first());
    assertEquals(1L, result.second().serverSequence());
    assertEquals(List.of(result.second()), service.history(alice, conversation, null, 10).messages());
    assertState(conversation, 1, 1);
  }

  @Test
  void insertionIsInvisibleUntilCommitAndCommitFailureReturnsNoAck() {
    UUID conversation = open();
    Send send = send(conversation, "deferred failure");
    authority.beforeCommit.set(() -> {
      assertEquals(1L, count("select count(*) from direct_text_messages"));
      assertEquals(1L, jdbc.queryForObject(
          "select last_sequence from direct_pairs where conversation_id=?", Long.class, conversation));
      // A separate connection sees neither the row nor the counter update.
      try {
        assertEquals(0L, workers.submit(() -> count("select count(*) from direct_text_messages"))
            .get(WAIT_SECONDS, TimeUnit.SECONDS));
      } catch (Exception e) {
        throw new AssertionError(e);
      }
      jdbc.update("insert into conversations values (?,'DIRECT','',null,now(),now())", UUID.randomUUID());
    });
    try {
      RuntimeException failure = assertThrows(RuntimeException.class, () -> service.send(alice, send));
      assertTrue(rootCause(failure).getMessage().contains("DIRECT conversation requires a canonical pair"),
          failure.toString());
    } finally {
      authority.beforeCommit.remove();
    }
    assertState(conversation, 0, 0);
    assertTrue(service.history(alice, conversation, null, 10).messages().isEmpty());
    assertEquals(1L, service.send(alice, send).serverSequence());
    assertThrows(IllegalStateException.class, () -> new TransactionTemplate(manager)
        .execute(tx -> service.send(alice, send)));
  }

  @Test
  void revocationBeforeStorageAdmissionDeniesWithoutWrites() throws Exception {
    UUID conversation = open();
    var denied = contend(() -> authority.changeDisclosure(LOW, PAIR, false),
        () -> rejected(DENIED, () -> service.send(alice, send(conversation, "too late"))), false);
    assertEquals(DENIED, denied.second().failure());
    assertState(conversation, 0, 0);
  }

  @Test
  void storageAdmissionBeforeRevocationCommitsThenConcealsReplay() throws Exception {
    UUID conversation = open();
    Send send = send(conversation, "admitted");
    var result = contend(() -> service.send(alice, send), () -> authority.changeDisclosure(LOW, PAIR, false), false);
    assertEquals(1L, result.first().serverSequence());
    rejected(DENIED, () -> service.send(alice, send));
    assertState(conversation, 1, 1);
  }

  @Test
  void exactUnicodeAndUtf8Boundaries() {
    UUID conversation = open();
    String text = "  e\u0301 / é / 😀\t\n";
    assertEquals(text, service.send(alice, send(conversation, text)).text());
    String limit = "😀".repeat(4000);
    assertEquals(limit, service.send(alice, send(conversation, limit)).text());
    assertEquals(List.of(text, limit), service.history(alice, conversation, null, 10)
        .messages().stream().map(Message::text).toList());
    for (String invalid : List.of(limit + "x", "a\0b", String.valueOf((char) 0xd800),
        String.valueOf((char) 0xdc00), "", " \n\t\u00a0\u0085\u202f")) {
      rejected(INVALID_TEXT, () -> service.send(alice, send(conversation, invalid)));
    }
    assertState(conversation, 2, 2);
  }

  @Test
  void sequenceExhaustionDoesNotWrapAndStillAllowsReplay() {
    UUID conversation = open();
    jdbc.update("update direct_pairs set last_sequence=? where conversation_id=?", Long.MAX_VALUE - 1, conversation);
    Send last = send(conversation, "last");
    Message first = service.send(alice, last);
    assertEquals(Long.MAX_VALUE, first.serverSequence());
    rejected(SEQUENCE_EXHAUSTED, () -> service.send(alice, send(conversation, "overflow")));
    assertEquals(first, service.send(alice, last));
    assertState(conversation, 1, Long.MAX_VALUE);
  }

  @Test
  void actualConstraintsIndexesAndInsertOnlyBehavior() {
    UUID conversation = open();
    var first = service.send(alice, send(conversation, "retained"));
    var constraints = jdbc.queryForList("""
        select conname || ': ' || pg_get_constraintdef(oid) from pg_constraint
        where conrelid in ('direct_pairs'::regclass, 'direct_text_messages'::regclass)
        order by conname
        """, String.class);
    var indexes = jdbc.queryForList("""
        select indexdef from pg_indexes where schemaname=current_schema()
        and tablename in ('direct_pairs','direct_text_messages')
        order by indexname
        """, String.class);
    assertTrue(constraints.stream().anyMatch(c -> c.startsWith("direct_low_member:") && c.contains("INITIALLY DEFERRED")));
    assertTrue(constraints.stream().anyMatch(c -> c.startsWith("direct_high_member:") && c.contains("INITIALLY DEFERRED")));
    for (String index : List.of("direct_unique_pair", "direct_sender_client_key", "direct_conversation_sequence")) {
      assertTrue(indexes.stream().anyMatch(c -> c.startsWith("CREATE UNIQUE INDEX " + index + " ")), index);
    }
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "update direct_text_messages set payload='changed' where id=?", first.id()));
    assertThrows(DataAccessException.class, () -> jdbc.update("delete from direct_text_messages where id=?", first.id()));
    System.out.println("DIRECT constraints: " + constraints);
    System.out.println("DIRECT indexes: " + indexes);
  }

  private static Throwable rootCause(Throwable failure) {
    while (failure.getCause() != null) {
      failure = failure.getCause();
    }
    return failure;
  }

  private UUID open() {
    return service.open(alice, HIGH);
  }

  private Send send(UUID conversation, String text) {
    return new Send(conversation, UUID.randomUUID(), binding, text);
  }

  private void insertMember(UUID conversation, UUID account, String role) {
    jdbc.update("""
        insert into conversation_members(id, conversation_id, user_id, role, status, joined_at)
        values (?, ?, ?, ?, 'ACTIVE', now())
        """, UUID.randomUUID(), conversation, account, role);
  }

  private long count(String sql) {
    return jdbc.queryForObject(sql, Long.class);
  }

  private void assertState(UUID conversation, long messages, long sequence) {
    assertEquals(messages, jdbc.queryForObject(
        "select count(*) from direct_text_messages where conversation_id=?", Long.class, conversation));
    assertEquals(sequence, jdbc.queryForObject(
        "select last_sequence from direct_pairs where conversation_id=?", Long.class, conversation));
  }

  private static Rejected rejected(Failure reason, Runnable operation) {
    Rejected rejected = assertThrows(Rejected.class, operation::run);
    assertEquals(reason, rejected.failure());
    return rejected;
  }

  private record AdvisoryWait(long namespace, long key, String query) {}
  private record Results<A, B>(A first, B second, AdvisoryWait waitingLock,
                               List<String> waitingTransactions) {}
  private static final class ForcedRollback extends RuntimeException {}

  private <A, B> Results<A, B> contend(Supplier<A> first, Supplier<B> second, boolean rollBack)
      throws Exception {
    return contend(first, second, rollBack, false);
  }

  private <A, B> Results<A, B> contend(Supplier<A> first, Supplier<B> second, boolean rollBack,
                                      boolean pauseAtStorageAdmission) throws Exception {
    var firstPid = new CompletableFuture<Integer>();
    var secondPid = new CompletableFuture<Integer>();
    var waitingTransactions = new ConcurrentLinkedQueue<String>();
    var release = new CountDownLatch(1);
    Future<A> holder = workers.submit(() -> {
      ThreadLocal<Runnable> pause = pauseAtStorageAdmission
          ? authority.beforeStorageAdmission : authority.beforeCommit;
      pause.set(() -> {
        firstPid.complete(pid());
        try {
          assertTrue(release.await(WAIT_SECONDS + 2, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new AssertionError(e);
        }
        if (rollBack) {
          throw new ForcedRollback();
        }
      });
      try {
        return first.get();
      } finally {
        pause.remove();
      }
    });
    Future<B> waiting;
    AdvisoryWait waitingLock;
    try {
      int blocker = firstPid.get(WAIT_SECONDS, TimeUnit.SECONDS);
      waiting = workers.submit(() -> {
        authority.onEntry.set(() -> {
          waitingTransactions.add(jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
          secondPid.complete(pid());
        });
        try {
          return second.get();
        } finally {
          authority.onEntry.remove();
        }
      });
      int waiter = secondPid.get(WAIT_SECONDS, TimeUnit.SECONDS);
      assertNotEquals(blocker, waiter);
      waitingLock = awaitBlocking(blocker, waiter);
      assertFalse(waiting.isDone());
    } finally {
      release.countDown();
    }
    A committed = null;
    if (rollBack) {
      assertInstanceOf(ForcedRollback.class,
          assertThrows(ExecutionException.class, () -> holder.get(WAIT_SECONDS, TimeUnit.SECONDS)).getCause());
    } else {
      committed = holder.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }
    B outcome = waiting.get(WAIT_SECONDS, TimeUnit.SECONDS);
    return new Results<>(committed, outcome, waitingLock, List.copyOf(waitingTransactions));
  }

  private Integer pid() {
    return jdbc.queryForObject("select pg_backend_pid()", Integer.class);
  }

  private int pairLockKey(AccountPair pair) {
    return jdbc.queryForObject("select hashtext(?)", Integer.class, pair.low() + ":" + pair.high());
  }

  private AdvisoryWait awaitBlocking(int blocker, int waiter) {
    long stop = System.nanoTime() + Duration.ofSeconds(WAIT_SECONDS).toNanos();
    do {
      var active = jdbc.query("""
          select l.classid::bigint, l.objid::bigint, a.query
          from pg_stat_activity a join pg_locks l on l.pid = a.pid
          where a.pid = ? and a.wait_event_type = 'Lock' and l.locktype = 'advisory'
            and not l.granted and ? = any(pg_blocking_pids(a.pid))
          """, (rs, row) -> new AdvisoryWait(rs.getLong(1), rs.getLong(2), rs.getString(3)),
          waiter, blocker);
      if (!active.isEmpty() && active.getFirst().query().contains("pg_advisory_xact_lock")) {
        AdvisoryWait lock = active.getFirst();
        System.out.printf("DIRECT observed waiter %d blocked by %d on %s namespace=%x key=%d%n",
            waiter, blocker, lock.query(), lock.namespace(), lock.key());
        return lock;
      }
      LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
    } while (System.nanoTime() < stop);
    return fail("Did not observe advisory lock from backend " + blocker + " blocking " + waiter);
  }

  private record Ticket(UUID token) implements Caller {}
  private record Grant(Ticket ticket, AccountPair pair, Admission admission) {}
  private record DisclosureScope(UUID account, AccountPair pair) {}

  /** Fixture identities and writes are confined to the disposable test. */
  private final class Fixtures implements Authority {
    private final Map<Ticket, UUID> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, Grant> grants = new ConcurrentHashMap<>();
    private final ThreadLocal<Runnable> onEntry = new ThreadLocal<>();
    private final ThreadLocal<Runnable> beforeCommit = new ThreadLocal<>();
    private final ThreadLocal<Runnable> beforeStorageAdmission = new ThreadLocal<>();
    private final Set<DisclosureScope> hiddenScopes = ConcurrentHashMap.newKeySet();
    private final DirectMessageStore fences = new DirectMessageStore(jdbc);

    Ticket ticket(UUID account) {
      Ticket ticket = new Ticket(UUID.randomUUID());
      sessions.put(ticket, account);
      return ticket;
    }

    UUID grant(Ticket ticket, AccountPair pair) {
      UUID id = UUID.randomUUID();
      return updateAuthority(pair, () -> {
        grants.put(id, new Grant(ticket, pair, Admission.ACTIVE));
        return id;
      });
    }

    void retire(UUID id) {
      Grant grant = grants.get(id);
      updateAuthority(grant.pair(), () -> {
        grants.put(id, new Grant(grant.ticket(), grant.pair(), Admission.RETIRED));
        return null;
      });
    }

    Boolean changeDisclosure(UUID account, AccountPair pair, boolean value) {
      return updateAuthority(pair, () -> {
        var scope = new DisclosureScope(account, pair);
        if (value) {
          hiddenScopes.remove(scope);
        } else {
          hiddenScopes.add(scope);
        }
        return value;
      });
    }

    private <T> T updateAuthority(AccountPair pair, Supplier<T> change) {
      return new TransactionTemplate(manager).execute(tx -> {
        fences.limitLockWait();
        enter();
        fences.lockAuthority(pair);
        return change.get();
      });
    }

    private void enter() {
      if (onEntry.get() != null) {
        onEntry.get().run();
      }
      Runnable callback = beforeCommit.get();
      if (callback != null) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
          @Override
          public void beforeCommit(boolean readOnly) {
            callback.run();
          }
        });
      }
    }

    @Override
    public UUID authenticate(Caller caller) {
      enter();
      return caller instanceof Ticket ticket ? sessions.get(ticket) : null;
    }

    @Override
    public boolean mayOpen(Caller caller, UUID account, AccountPair pair) {
      return !hiddenScopes.contains(new DisclosureScope(account, pair));
    }

    @Override
    public boolean mayDisclose(Caller caller, UUID account, AccountPair pair) {
      return !hiddenScopes.contains(new DisclosureScope(account, pair));
    }

    @Override
    public Admission admission(Caller caller, UUID account, AccountPair pair, UUID originalBinding) {
      Runnable pause = beforeStorageAdmission.get();
      if (pause != null) {
        pause.run();
      }
      Grant grant = grants.get(originalBinding);
      return grant != null && grant.ticket().equals(caller) && grant.pair().equals(pair)
          ? grant.admission() : Admission.DENIED;
    }
  }
}
