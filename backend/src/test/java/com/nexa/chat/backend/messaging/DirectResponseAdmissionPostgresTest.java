package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectResponseAdmission.Failure.AUTHORITY_UNAVAILABLE;
import static com.nexa.chat.backend.messaging.DirectResponseAdmission.Failure.DENIED;
import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.messaging.DirectMessagingService.Admission;
import com.nexa.chat.backend.messaging.DirectMessagingService.Authority;
import com.nexa.chat.backend.messaging.DirectMessagingService.Caller;
import com.nexa.chat.backend.messaging.DirectMessagingService.Message;
import com.nexa.chat.backend.messaging.DirectMessagingService.Send;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(properties = {
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate",
    "NEXA_AUTH_ISSUER="
})
@Testcontainers
class DirectResponseAdmissionPostgresTest {
  @Container static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");
  private static final UUID SENDER = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID PEER = UUID.fromString("80000000-0000-0000-0000-000000000001");
  private static final UUID THIRD = UUID.fromString("ffffffff-0000-0000-0000-000000000001");
  private static final AccountPair PAIR = AccountPair.of(SENDER, PEER);
  private static final AccountPair OTHER_PAIR = AccountPair.of(SENDER, THIRD);
  private static final long PAIR_LOCK_NAMESPACE = 0x4e584441L;
  private static final int WAIT_SECONDS = 8;

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", db::getJdbcUrl);
    registry.add("spring.datasource.username", db::getUsername);
    registry.add("spring.datasource.password", db::getPassword);
  }

  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager manager;
  private ExecutorService workers;
  private DirectMessageStore store;
  private FixtureAuthority fixture;
  private DirectMessagingService storage;
  private DirectResponseAdmission response;
  private Ticket sender;
  private UUID conversation;
  private UUID binding;

  @BeforeEach
  void seed() {
    jdbc.execute("""
        create table if not exists response_authority_fixture (
          actor uuid not null, scope text not null, state text not null, primary key (actor, scope)
        )
        """);
    jdbc.execute("truncate response_authority_fixture, conversations, users cascade");
    jdbc.update("insert into users(id) values (?), (?), (?)", SENDER, PEER, THIRD);
    workers = Executors.newFixedThreadPool(2);
    store = new DirectMessageStore(jdbc);
    fixture = new FixtureAuthority();
    storage = new DirectMessagingService(jdbc, manager, fixture);
    response = new DirectResponseAdmission(jdbc, manager, fixture);
    sender = new Ticket(SENDER, UUID.randomUUID());
    binding = UUID.randomUUID();
    fixture.put(sessionScope(sender), "ACTIVE");
    fixture.put(pairScope(PAIR), "VISIBLE");
    fixture.put(pairScope(OTHER_PAIR), "VISIBLE");
    fixture.put(grantScope(PAIR, binding), "ACTIVE");
    conversation = storage.open(sender, PEER);
  }

  @AfterEach
  void stopWorkers() throws InterruptedException {
    workers.shutdownNow();
    assertTrue(workers.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
  }

  @Test
  void revocationCommitsBeforeStorageCanWrite() throws Exception {
    Send operation = operation();
    var publisher = new Pause();
    Future<?> revoker = workers.submit(() -> fixture.write(
        PAIR, pairScope(PAIR), "HIDDEN", () -> publisher.hold(transaction())));
    Future<Message> sending;
    var trace = new Trace();
    try {
      Tx writer = publisher.awaitReached();
      sending = workers.submit(() -> traced(trace, () -> response.send(sender, operation)));
      awaitPairWait("revocation before storage", writer);
      assertState(conversation, 0, 0);
    } finally {
      publisher.release();
    }
    revoker.get(WAIT_SECONDS, TimeUnit.SECONDS);
    assertStorageDenied(senderFailure(sending));
    assertEquals(1, trace.admissions.size());
    assertState(conversation, 0, 0);
  }

  @Test
  void revocationWaitingDuringPersistencePreventsResponseAndKeepsCommittedRow() throws Exception {
    Send operation = operation();
    var inserting = new Pause();
    var committed = new Pause();
    var trace = new Trace();
    trace.beforeStorageCommit = inserting::hold;
    trace.afterStorageCommit = committed::hold;
    Future<Message> sending = workers.submit(() -> traced(trace, () -> response.send(sender, operation)));
    try {
      Tx storageTx = inserting.awaitReached();
      assertState(conversation, 0, 0);
      Future<?> revoker = workers.submit(() -> fixture.write(PAIR, pairScope(PAIR), "HIDDEN"));
      awaitPairWait("revocation during persistence", storageTx);
      inserting.release();
      committed.awaitReached();
      revoker.get(WAIT_SECONDS, TimeUnit.SECONDS);
      assertState(conversation, 1, 1);
    } finally {
      inserting.release();
      committed.release();
    }

    assertResponseFailure(DENIED, senderFailure(sending));
    assertTwoTransactions(trace);
    Message first = persisted(operation);
    fixture.write(PAIR, pairScope(PAIR), "VISIBLE");
    fixture.write(PAIR, grantScope(PAIR, binding), "RETIRED");
    assertEquals(first, response.send(sender, operation));
    assertState(conversation, 1, 1);
  }

  @Test
  void sessionRevokedAfterStorageCommitIsRecheckedUnderResponseFence() throws Exception {
    Send operation = operation();
    var stored = new Pause();
    var revoking = new Pause();
    var trace = new Trace();
    trace.afterStorageCommit = stored::hold;
    Future<Message> sending = workers.submit(() -> traced(trace, () -> response.send(sender, operation)));
    Future<?> revoker;
    Message first;
    try {
      Tx storageTx = stored.awaitReached();
      first = persisted(operation);
      revoker = workers.submit(() -> fixture.write(
          PAIR, sessionScope(sender), "REVOKED", () -> revoking.hold(transaction())));
      Tx writer = revoking.awaitReached();
      assertNotEquals(storageTx.pid(), writer.pid());
      stored.release();
      awaitPairWait("post-commit session revocation", writer);
      assertFalse(sending.isDone());
    } finally {
      stored.release();
      revoking.release();
    }

    revoker.get(WAIT_SECONDS, TimeUnit.SECONDS);
    assertResponseFailure(DENIED, senderFailure(sending));
    assertEquals(first, persisted(operation));
    assertState(conversation, 1, 1);
    assertEquals(1, trace.admissions.size(), "revoked session must fail before grant evaluation");
  }

  @Test
  void admissionCommitsBeforeWaitingRevocationAndReturnsOriginalMessage() throws Exception {
    Send operation = operation();
    var admitting = new Pause();
    var trace = new Trace();
    trace.beforeResponseCommit = admitting::hold;
    Future<Message> sending = workers.submit(() -> traced(trace, () -> response.send(sender, operation)));
    Future<?> revoker;
    Message first;
    try {
      Tx admissionTx = admitting.awaitReached();
      assertTwoTransactions(trace);
      first = persisted(operation);
      revoker = workers.submit(() -> fixture.write(PAIR, pairScope(PAIR), "HIDDEN"));
      awaitPairWait("admission before revocation", admissionTx);
      assertFalse(sending.isDone(), "receipt must wait for the admission transaction to complete");
    } finally {
      admitting.release();
    }

    assertEquals(first, sending.get(WAIT_SECONDS, TimeUnit.SECONDS));
    revoker.get(WAIT_SECONDS, TimeUnit.SECONDS);
    assertStorageDenied(assertThrows(DirectMessagingService.Rejected.class,
        () -> response.send(sender, operation)));
    assertState(conversation, 1, 1);
  }

  @Test
  void responseLossAndGrantChangesKeepExactFrozenRetry() {
    Send operation = operation();
    response.send(sender, operation); // Simulate losing the already admitted result.
    Message first = persisted(operation);
    fixture.write(PAIR, grantScope(PAIR, binding), "RETIRED");

    UUID replacement = UUID.randomUUID();
    fixture.write(PAIR, grantScope(PAIR, replacement), "ACTIVE");
    Send rebound = new Send(conversation, operation.clientMessageId(), replacement, operation.text());
    var conflict = assertThrows(DirectMessagingService.Rejected.class, () -> response.send(sender, rebound));
    assertEquals(DirectMessagingService.Failure.IDEMPOTENCY_CONFLICT, conflict.failure());

    var retry = new Trace();
    assertEquals(first, traced(retry, () -> response.send(sender, operation)));
    assertTwoTransactions(retry);
    assertState(conversation, 1, 1);
    assertEquals(binding, store.findMessage(SENDER, operation.clientMessageId()).orElseThrow().authorityBinding());
  }

  @Test
  void authorityUnavailableAfterStorageCommitReturnsOnlyAnOpaqueFailure() {
    Send operation = operation();
    var trace = new Trace();
    trace.afterStorageCommit = tx -> fixture.available = false;
    assertResponseFailure(AUTHORITY_UNAVAILABLE, assertThrows(DirectResponseAdmission.Rejected.class,
        () -> traced(trace, () -> response.send(sender, operation))));
    Message first = persisted(operation);
    assertState(conversation, 1, 1);
    fixture.available = true;
    assertEquals(first, response.send(sender, operation));
    assertState(conversation, 1, 1);
  }

  @Test
  void hiddenOriginalStaysConcealedAcrossConversations() {
    Send operation = operation();
    Message first = response.send(sender, operation);
    UUID other = storage.open(sender, THIRD);
    UUID otherBinding = UUID.randomUUID();
    fixture.write(OTHER_PAIR, grantScope(OTHER_PAIR, otherBinding), "ACTIVE");
    fixture.write(PAIR, pairScope(PAIR), "HIDDEN");
    var trace = new Trace();
    Send cross = new Send(other, operation.clientMessageId(), otherBinding, "different conversation");
    assertStorageDenied(assertThrows(DirectMessagingService.Rejected.class,
        () -> traced(trace, () -> response.send(sender, cross))));
    assertEquals(1, trace.admissions.size());
    assertEquals(first, persisted(operation));
    assertState(conversation, 1, 1);
    assertState(other, 0, 0);
  }

  @Test
  void storageRollbackAndDeferredCommitFailureNeverEnterResponseAdmission() {
    Send operation = operation();
    var rolledBack = new Trace();
    rolledBack.beforeStorageCommit = tx -> { throw new ForcedRollback(); };
    assertThrows(ForcedRollback.class, () -> traced(rolledBack, () -> response.send(sender, operation)));
    assertEquals(1, rolledBack.admissions.size());
    assertState(conversation, 0, 0);

    var commitFailure = new Trace();
    commitFailure.beforeStorageCommit = tx -> insertDeferredViolation();
    RuntimeException failure = assertThrows(RuntimeException.class,
        () -> traced(commitFailure, () -> response.send(sender, operation)));
    Throwable sql = failure;
    while (sql.getCause() != null) {
      sql = sql.getCause();
    }
    assertTrue(sql.getMessage().contains("DIRECT conversation requires a canonical pair"));
    assertEquals(1, commitFailure.admissions.size());
    assertState(conversation, 0, 0);
    assertEquals(1, response.send(sender, operation).serverSequence());
    assertState(conversation, 1, 1);
  }

  @Test
  void failedAdmissionCommitReturnsNoReceiptAndLeavesStorageCommitted() {
    Send operation = operation();
    var trace = new Trace();
    trace.beforeResponseCommit = tx -> insertDeferredViolation();
    assertResponseFailure(AUTHORITY_UNAVAILABLE, assertThrows(DirectResponseAdmission.Rejected.class,
        () -> traced(trace, () -> response.send(sender, operation))));
    assertTwoTransactions(trace);
    assertState(conversation, 1, 1);
    assertEquals(1L, jdbc.queryForObject("select count(*) from conversations", Long.class));
    assertEquals(persisted(operation), response.send(sender, operation));
  }

  private void insertDeferredViolation() {
    jdbc.update("insert into conversations values (?,'DIRECT','',null,now(),now())", UUID.randomUUID());
  }

  private Send operation() {
    return new Send(conversation, UUID.randomUUID(), binding, "original private text");
  }

  private Message persisted(Send operation) {
    return store.findMessage(SENDER, operation.clientMessageId()).orElseThrow().message();
  }

  private void assertState(UUID id, long count, long sequence) {
    assertEquals(count, jdbc.queryForObject(
        "select count(*) from direct_text_messages where conversation_id=?", Long.class, id));
    assertEquals(sequence, store.watermark(id));
  }

  private static void assertStorageDenied(Throwable failure) {
    var rejected = assertInstanceOf(DirectMessagingService.Rejected.class, failure);
    assertEquals(DirectMessagingService.Failure.DENIED, rejected.failure());
    assertEquals("DENIED", rejected.getMessage());
    assertNull(rejected.getCause());
  }

  private static void assertResponseFailure(DirectResponseAdmission.Failure reason, Throwable failure) {
    var rejected = assertInstanceOf(DirectResponseAdmission.Rejected.class, failure);
    assertEquals(reason, rejected.failure());
    assertEquals(reason.name(), rejected.getMessage());
    assertNull(rejected.getCause());
  }

  private static Throwable senderFailure(Future<Message> sending) {
    return assertThrows(ExecutionException.class, () -> sending.get(WAIT_SECONDS, TimeUnit.SECONDS))
        .getCause();
  }

  private <T> T traced(Trace trace, Supplier<T> operation) {
    fixture.trace.set(trace);
    try {
      return operation.get();
    } finally {
      fixture.trace.remove();
    }
  }

  private void assertTwoTransactions(Trace trace) {
    assertEquals(2, trace.admissions.size());
    Tx storageTx = trace.admissions.getFirst();
    Tx responseTx = trace.admissions.getLast();
    assertNotEquals(storageTx.xid(), responseTx.xid());
    System.out.printf("DIRECT storage xid=%s pid=%d; response admission xid=%s pid=%d%n",
        storageTx.xid(), storageTx.pid(), responseTx.xid(), responseTx.pid());
  }

  private Tx transaction() {
    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
    return jdbc.queryForObject("select pg_backend_pid(), pg_current_xact_id()::text",
        (rs, row) -> new Tx(rs.getInt(1), rs.getString(2)));
  }

  private void awaitPairWait(String schedule, Tx holder) {
    int hash = jdbc.queryForObject("select hashtext(?)", Integer.class, PAIR.low() + ":" + PAIR.high());
    long key = Integer.toUnsignedLong(hash);
    long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
    do {
      List<Blocked> waiting = jdbc.query("""
          select a.pid, a.query from pg_stat_activity a join pg_locks l on l.pid = a.pid
          where a.datname = current_database()
            and ? = any(pg_blocking_pids(a.pid)) and a.wait_event_type = 'Lock'
            and l.locktype = 'advisory' and not l.granted
            -- Activity text and the lock manager are separate snapshots. Require
            -- the same wait and lock statement in one poll, within the original deadline.
            and position('pg_advisory_xact_lock' in a.query)>0
            and l.classid::bigint = ? and l.objid::bigint = ?
          """, (rs, row) -> new Blocked(rs.getInt(1), rs.getString(2)),
          holder.pid(), PAIR_LOCK_NAMESPACE, key);
      if (!waiting.isEmpty()) {
        Blocked blocked = waiting.getFirst();
        assertNotEquals(holder.pid(), blocked.pid());
        assertTrue(blocked.sql().contains("pg_advisory_xact_lock"));
        System.out.printf("DIRECT %s: waiter pid=%d blocked by pid=%d xid=%s on %s (pair key %d)%n",
            schedule, blocked.pid(), holder.pid(), holder.xid(), blocked.sql(), key);
        return;
      }
      LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
    } while (System.nanoTime() < deadline);
    fail("Expected actual DIRECT pair lock contention for " + schedule);
  }

  private static String sessionScope(Ticket ticket) {
    return "session:" + ticket.session();
  }

  private static String pairScope(AccountPair pair) {
    return "pair:" + pair.low() + ":" + pair.high();
  }

  private static String grantScope(AccountPair pair, UUID grant) {
    return pairScope(pair) + ":grant:" + grant;
  }

  private record Ticket(UUID account, UUID session) implements Caller {}
  private record Tx(int pid, String xid) {}
  private record Blocked(int pid, String sql) {}
  private static final class ForcedRollback extends RuntimeException {}

  private static final class Pause {
    private final CompletableFuture<Tx> reached = new CompletableFuture<>();
    private final CountDownLatch released = new CountDownLatch(1);

    void hold(Tx tx) {
      reached.complete(tx);
      try {
        assertTrue(released.await(WAIT_SECONDS + 4, TimeUnit.SECONDS), "pause was not released");
      } catch (InterruptedException failure) {
        Thread.currentThread().interrupt();
        throw new AssertionError(failure);
      }
    }

    Tx awaitReached() throws Exception {
      return reached.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void release() {
      released.countDown();
    }
  }

  private static final class Trace {
    private final List<Tx> admissions = new CopyOnWriteArrayList<>();
    private Consumer<Tx> beforeStorageCommit = tx -> {};
    private Consumer<Tx> afterStorageCommit = tx -> {};
    private Consumer<Tx> beforeResponseCommit = tx -> {};

    void observe(Tx point) {
      admissions.add(point);
      boolean storage = admissions.size() == 1;
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void beforeCommit(boolean readOnly) {
          (storage ? beforeStorageCommit : beforeResponseCommit).accept(point);
        }

        @Override
        public void afterCommit() {
          if (storage) {
            afterStorageCommit.accept(point);
          }
        }
      });
    }
  }

  /** Disposable test data and a fixture ticket only. */
  private final class FixtureAuthority implements Authority {
    private final ThreadLocal<Trace> trace = new ThreadLocal<>();
    private volatile boolean available = true;

    @Override
    public UUID authenticate(Caller caller) {
      if (!available) {
        throw new IllegalStateException("private authority diagnostic");
      }
      return caller instanceof Ticket ticket && current(ticket) ? ticket.account() : null;
    }

    @Override
    public boolean mayOpen(Caller caller, UUID account, AccountPair pair) {
      return mayDisclose(caller, account, pair);
    }

    @Override
    public boolean mayDisclose(Caller caller, UUID account, AccountPair pair) {
      return caller instanceof Ticket ticket && account.equals(ticket.account()) && current(ticket)
          && "VISIBLE".equals(state(account, pairScope(pair)));
    }

    @Override
    public Admission admission(Caller caller, UUID account, AccountPair pair, UUID originalBinding) {
      Trace observation = trace.get();
      if (observation != null) {
        observation.observe(transaction());
      }
      if (!(caller instanceof Ticket ticket) || !account.equals(ticket.account()) || !current(ticket)) {
        return Admission.DENIED;
      }
      String state = state(account, grantScope(pair, originalBinding));
      if ("ACTIVE".equals(state)) {
        return Admission.ACTIVE;
      }
      return "RETIRED".equals(state) ? Admission.RETIRED : Admission.DENIED;
    }

    private boolean current(Ticket ticket) {
      return "ACTIVE".equals(state(ticket.account(), sessionScope(ticket)));
    }

    private String state(UUID actor, String scope) {
      return jdbc.query("select state from response_authority_fixture where actor=? and scope=?",
          (rs, row) -> rs.getString(1), actor, scope).stream().findFirst().orElse(null);
    }

    void put(String scope, String value) {
      jdbc.update("""
          insert into response_authority_fixture(actor, scope, state) values (?, ?, ?)
          on conflict (actor, scope) do update set state=excluded.state
          """, SENDER, scope, value);
    }

    void write(AccountPair pair, String scope, String value) {
      write(pair, scope, value, () -> {});
    }

    void write(AccountPair pair, String scope, String value, Runnable beforeCommit) {
      new TransactionTemplate(manager).executeWithoutResult(tx -> {
        store.limitLockWait();
        store.lockAuthority(pair);
        put(scope, value);
        beforeCommit.run();
      });
    }
  }
}
