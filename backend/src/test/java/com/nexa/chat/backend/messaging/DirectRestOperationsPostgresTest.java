package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.messaging.DirectMessageStore.SequenceInterval;
import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import com.nexa.chat.backend.messaging.DirectRestContracts.*;
import com.nexa.chat.backend.messaging.DirectRestOperations.*;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class DirectRestOperationsPostgresTest {
  @Container static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");
  private static JdbcTemplate jdbc;
  private static DataSourceTransactionManager manager;
  private static final UUID A = new UUID(0, 1);
  private static final UUID B = new UUID(0, 2);
  private static final UUID C = new UUID(0, 3);
  private final DirectVerifiedPrincipal a = actor(A);
  private final DirectVerifiedPrincipal b = actor(B);
  private final ExecutorService workers = Executors.newFixedThreadPool(2);
  private Fixture policy;
  private DirectMessageStore store;
  private DirectRestOperations ops;

  @BeforeAll
  static void schema() {
    var source = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
    Flyway.configure().dataSource(source)
        .locations("classpath:db/migration", "classpath:db/direct-candidate").load().migrate();
    jdbc = new JdbcTemplate(source);
    manager = new DataSourceTransactionManager(source);
    jdbc.execute("""
        create table fixture_grants (
          conversation uuid, actor uuid, grant_id uuid not null, active boolean not null,
          primary key (conversation,actor));
        create table fixture_hidden (conversation uuid primary key);
        """);
    System.out.println("TV2 R1 disposable PostgreSQL " + jdbc.queryForObject("show server_version", String.class));
  }

  @BeforeEach
  void seed() {
    jdbc.execute("truncate fixture_hidden, fixture_grants, conversations, users cascade");
    jdbc.update("insert into users values (?), (?), (?)", A, B, C);
    policy = new Fixture();
    store = new DirectMessageStore(jdbc);
    SecretKey key = new SecretKeySpec(new byte[32], "AES");
    var codec = new DirectRestCursor(new DirectRestCursor.Keys() {
      public DirectRestCursor.Key current() { return new DirectRestCursor.Key(1, key); }
      public Optional<SecretKey> lookup(int id) { return id == 1 ? Optional.of(key) : Optional.empty(); }
    }, Clock.systemUTC());
    ops = new DirectRestOperations(jdbc, manager, policy, codec);
  }

  @AfterEach
  void stop() throws InterruptedException {
    workers.shutdownNow();
    assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS));
  }

  @Test
  void firstOpenAndExistingAreClassifiedByCanonicalTransaction() {
    var first = ops.open(a, B);
    var existing = ops.open(a, B);
    var reverse = ops.open(b, A);
    assertTrue(first.created());
    assertFalse(existing.created());
    assertFalse(reverse.created());
    assertEquals(first.conversation(), existing.conversation());
    assertEquals(first.conversation().id(), reverse.conversation().id());
    assertNotEquals(first.conversation().directAuthorityId(), reverse.conversation().directAuthorityId());
  }

  @Test
  void reverseOpensContendAndReturnOneCreatedAndOneExisting() throws Exception {
    var pause = new Pause();
    var first = workers.submit(() -> observed(pause.atCommit(1), () -> ops.open(a, B)));
    Future<DirectMessagingController.OpenOutcome> second;
    try {
      int holder = pause.await();
      second = workers.submit(() -> ops.open(b, A));
      awaitBlocked(holder, "reverse open");
    } finally {
      pause.release();
    }
    var left = get(first);
    var right = get(second);
    assertTrue(left.created());
    assertFalse(right.created());
    assertEquals(left.conversation().id(), right.conversation().id());
  }

  @Test
  void committedAndReplayCarrySameFrozenResult() {
    var target = ops.open(a, B).conversation();
    var req = text(" exact ");
    var first = send(target, req);
    var again = send(target, req);
    assertFalse(first.replay());
    assertTrue(again.replay());
    assertEquals(first.result(), again.result());
    assertState(target.id(), 1);
  }

  @Test
  void concurrentIdenticalAndChangedTextUseOnlyOneSequencePerKey() throws Exception {
    var target = ops.open(a, B).conversation();
    contend(target, false);
    contend(target, true);
    assertState(target.id(), 2);
  }

  @Test
  void crossConversationConflictRequiresBothScopesAndConcealsHiddenOriginal() {
    var original = ops.open(a, B).conversation();
    var requested = ops.open(a, C).conversation();
    var req = text("frozen");
    send(original, req);
    expect(IDEMPOTENCY_CONFLICT, () -> send(requested, req));
    hide(original.id(), () -> {});
    expect(NOT_FOUND, () -> send(requested, req));
    expect(NOT_FOUND, () -> send(original, req));
    assertState(original.id(), 1);
    assertState(requested.id(), 0);
  }

  @Test
  void retiredBindingCanOnlyReplayItsExactVisibleOriginal() {
    var target = ops.open(a, B).conversation();
    var req = text("frozen");
    var result = send(target, req);
    jdbc.update("update fixture_grants set active=false where conversation=? and actor=?", target.id(), A);
    assertEquals(result.result(), send(target, req).result());
    expect(NOT_FOUND, () -> send(target, text("absent")));
    expect(NOT_FOUND, () -> send(target, new TextRequest(req.clientMessageId(), "changed")));
    hide(target.id(), () -> {});
    expect(NOT_FOUND, () -> send(target, req));
    assertState(target.id(), 1);
  }

  @Test
  void revocationAfterStorageAndBeforeFinalConflictConcealsBothResults() {
    var target = ops.open(a, B).conversation();
    var first = text("committed");
    expect(NOT_FOUND, () -> observed(afterStorage(() -> hide(target.id(), () -> {})),
        () -> send(target, first)));
    assertState(target.id(), 1);
    jdbc.update("delete from fixture_hidden where conversation=?", target.id());
    var changed = new TextRequest(first.clientMessageId(), "changed");
    expect(NOT_FOUND, () -> observed(afterStorage(() -> hide(target.id(), () -> {})),
        () -> send(target, changed)));
    assertState(target.id(), 1);
  }

  @Test
  void finalConflictHoldsTheOriginalFenceUntilAdmissionCommits() throws Exception {
    var original = ops.open(a, B).conversation();
    var requested = ops.open(a, C).conversation();
    var key = text("original");
    send(original, key);
    var pause = new Pause();
    var request = workers.submit(() -> observed(pause.atCommit(2), () -> {
      expect(IDEMPOTENCY_CONFLICT, () -> send(requested, key));
      return true;
    }));
    Future<?> revocation;
    try {
      int holder = pause.await();
      revocation = workers.submit(() -> hide(original.id(), () -> {}));
      awaitBlocked(holder, "final conflict before original revocation");
      assertFalse(request.isDone());
    } finally {
      pause.release();
    }
    assertTrue(get(request));
    get(revocation);
    expect(NOT_FOUND, () -> send(requested, key));
    assertState(original.id(), 1);
    assertState(requested.id(), 0);
  }

  @Test
  void storageRollbackAndCommitFailureAndFinalCommitFailurePreserveBoundaries() {
    var target = ops.open(a, B).conversation();
    var req = text("commit boundaries");
    expect(UNAVAILABLE, () -> observed(beforeCommit(1, () -> {
      throw new org.springframework.dao.DataAccessResourceFailureException("forced rollback");
    }), () -> send(target, req)));
    assertState(target.id(), 0);
    expect(UNAVAILABLE, () -> observed(beforeCommit(1, this::deferredViolation), () -> send(target, req)));
    assertState(target.id(), 0);
    expect(AUTHORITY_UNAVAILABLE,
        () -> observed(beforeCommit(2, this::deferredViolation), () -> send(target, req)));
    assertState(target.id(), 1);
    assertTrue(send(target, req).replay());
  }

  @Test
  void authorityOutageOrInvalidSessionAfterCommitSuppressesAcknowledgement() {
    var target = ops.open(a, B).conversation();
    expect(AUTHORITY_UNAVAILABLE, () -> observed(afterStorage(() -> policy.session = AUTHORITY_UNAVAILABLE),
        () -> send(target, text("outage"))));
    policy.session = null;
    expect(UNAUTHENTICATED, () -> observed(afterStorage(() -> policy.session = UNAUTHENTICATED),
        () -> send(target, text("revoked"))));
    assertState(target.id(), 2);
  }

  @Test
  void directListUsesUnsignedUuidKeysetAndCurrentMetadataOnly() {
    var one = ops.open(a, B).conversation();
    var two = ops.open(a, C).conversation();
    var group = UUID.randomUUID();
    jdbc.update("insert into conversations values (?,'GROUP','Group',null,now(),now())", group);
    jdbc.update("""
        insert into conversation_members (id,conversation_id,user_id,role,status,joined_at)
        values (?, ?, ?, 'OWNER', 'ACTIVE', now())
        """, UUID.randomUUID(), group, A);
    var ordered = java.util.stream.Stream.of(one.id(), two.id())
        .sorted(java.util.Comparator.comparing(UUID::toString)).toList();
    var first = ops.list(a, new PageRequest(1, null));
    assertEquals(ordered.getFirst(), first.items().getFirst().id());
    var next = ops.list(a, new PageRequest(1, first.nextCursor()));
    assertEquals(ordered.getLast(), next.items().getFirst().id());
    assertNull(next.nextCursor());
    hide(ordered.getLast(), () -> {});
    assertTrue(ops.list(a, new PageRequest(1, first.nextCursor())).items().isEmpty());
    assertEquals("GROUP", jdbc.queryForObject("select type from conversations where id=?", String.class, group));
  }

  @Test
  void historyPagesNewestVisibleRowsKeepsWatermarkAndChecksRevisionAndScope() {
    var target = ops.open(a, B).conversation();
    for (int i = 1; i <= 6; i++) send(target, text("message " + i));
    policy.intervals = List.of(new SequenceInterval(1, 2), new SequenceInterval(4, Long.MAX_VALUE));
    var first = ops.history(a, target.id(), new PageRequest(2, null));
    assertEquals(List.of("5", "6"), first.items().stream().map(TextMessage::serverSequence).toList());
    send(target, text("later"));
    var second = ops.history(a, target.id(), new PageRequest(2, first.nextCursor()));
    assertEquals(List.of("2", "4"), second.items().stream().map(TextMessage::serverSequence).toList());
    var third = ops.history(a, target.id(), new PageRequest(2, second.nextCursor()));
    assertEquals(List.of("1"), third.items().stream().map(TextMessage::serverSequence).toList());
    assertNull(third.nextCursor());
    var continuation = new PageRequest(2, first.nextCursor());
    expect(INVALID_CURSOR, () -> ops.history(actor(A), target.id(), continuation));
    policy.revision++;
    expect(MEMBERSHIP_CHANGED, () -> ops.history(a, target.id(), continuation));
    hide(target.id(), () -> {});
    expect(NOT_FOUND, () -> ops.history(a, target.id(), continuation));
  }

  private void contend(Conversation target, boolean changed) throws Exception {
    var pause = new Pause();
    var req = text("original");
    var first = workers.submit(() -> observed(pause.atCommit(1), () -> send(target, req)));
    Future<DirectMessagingController.SendOutcome> second;
    try {
      int holder = pause.await();
      second = workers.submit(() -> {
        if (!changed) return send(target, req);
        expect(IDEMPOTENCY_CONFLICT,
            () -> send(target, new TextRequest(req.clientMessageId(), "different")));
        return null;
      });
      awaitBlocked(holder, changed ? "changed send" : "identical send");
    } finally {
      pause.release();
    }
    var created = get(first);
    var later = get(second);
    assertFalse(created.replay());
    if (!changed) {
      assertTrue(later.replay());
      assertEquals(created.result(), later.result());
    }
  }

  private DirectMessagingController.SendOutcome send(Conversation target, TextRequest request) {
    return ops.sendWithFinalAdmission(a, target.id(), target.directAuthorityId(), request);
  }

  private void hide(UUID conversation, Runnable afterWrite) {
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      store.lockAuthority(store.findPair(conversation).orElseThrow());
      jdbc.update("insert into fixture_hidden values (?)", conversation);
      afterWrite.run();
    });
  }

  private void assertState(UUID conversation, long expected) {
    assertEquals(expected, store.watermark(conversation));
    assertEquals(expected, jdbc.queryForObject(
        "select count(*) from direct_text_messages where conversation_id=?", Long.class, conversation));
  }

  private void deferredViolation() {
    jdbc.update("insert into conversations values (?,'DIRECT','',null,now(),now())", UUID.randomUUID());
  }

  private static DirectVerifiedPrincipal actor(UUID id) {
    var jwt = Jwt.withTokenValue("fixture").header("alg", "RS256").subject(id.toString())
        .claim("sid", UUID.randomUUID().toString()).expiresAt(Instant.now().plusSeconds(3600)).build();
    return DirectVerifiedPrincipal.from(new JwtAuthenticationToken(jwt, List.of()));
  }

  private static TextRequest text(String body) { return new TextRequest(UUID.randomUUID(), body); }

  private static void expect(DirectRestErrors error, Runnable work) {
    assertEquals(error, assertThrows(DirectRestErrors.Failure.class, work::run).error());
  }

  private static <T> T get(Future<T> future) throws Exception { return future.get(10, TimeUnit.SECONDS); }

  private static void awaitBlocked(int holder, String schedule) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
    do {
      var waiters = jdbc.queryForList("""
          select pid from pg_stat_activity where ?=any(pg_blocking_pids(pid))
            and wait_event_type='Lock' and query like '%pg_advisory_xact_lock%'
          """, Integer.class, holder);
      if (!waiters.isEmpty()) {
        System.out.printf("TV2 R1 %s waiter=%s blocker=%d%n", schedule, waiters, holder);
        return;
      }
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
    } while (System.nanoTime() < deadline);
    fail("Expected PostgreSQL advisory lock wait for " + schedule);
  }

  private <T> T observed(Observation observation, Supplier<T> work) {
    policy.observation.set(observation);
    try {
      return work.get();
    } finally {
      policy.observation.remove();
      policy.ordinals.remove();
    }
  }

  private static Observation beforeCommit(int expected, Runnable callback) {
    return (ordinal) -> {
      if (ordinal == expected) TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { callback.run(); }
          });
    };
  }

  private static Observation afterStorage(Runnable callback) {
    return (ordinal) -> {
      if (ordinal == 1) TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override public void afterCompletion(int completion) {
              assertEquals(STATUS_COMMITTED, completion);
              // Suspend the completed resource still bound by Spring during afterCompletion.
              var separate = new TransactionTemplate(manager);
              separate.setPropagationBehavior(
                  org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
              separate.executeWithoutResult(status -> callback.run());
            }
          });
    };
  }

  private interface Observation { void observe(int ordinal); }

  private static final class Pause {
    private final CompletableFuture<Integer> reached = new CompletableFuture<>();
    private final CountDownLatch released = new CountDownLatch(1);

    Observation atCommit(int transaction) {
      return beforeCommit(transaction, () -> {
        reached.complete(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
        try {
          assertTrue(released.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          throw new AssertionError(interrupted);
        }
      });
    }

    int await() throws Exception { return get(reached); }
    void release() { released.countDown(); }
  }

  /** Test-only policy facts. These callbacks are never registered with Spring. */
  private final class Fixture implements Policy {
    final ThreadLocal<Observation> observation = new ThreadLocal<>();
    volatile DirectRestErrors session;
    long revision = 1;
    List<SequenceInterval> intervals = List.of(new SequenceInterval(1, Long.MAX_VALUE));

    @Override public UUID authenticate(Caller caller) { return ((DirectVerifiedPrincipal) caller).userId(); }

    @Override public void requireCurrentSession(Caller caller, UUID account) {
      if (session != null) {
        throw new DirectMessagingService.Rejected(session == UNAUTHENTICATED
            ? DirectMessagingService.Failure.UNAUTHENTICATED : DirectMessagingService.Failure.AUTHORITY_UNAVAILABLE);
      }
      var trace = observation.get();
      if (trace != null) {
        int ordinal = ordinals.get() + 1;
        ordinals.set(ordinal);
        trace.observe(ordinal);
      }
    }
    private final ThreadLocal<Integer> ordinals = ThreadLocal.withInitial(() -> 0);

    @Override public boolean mayOpen(Caller caller, UUID actor, AccountPair pair) { return true; }
    @Override public boolean mayDisclose(Caller caller, UUID actor, AccountPair pair) { return true; }

    @Override public Admission admission(Caller caller, UUID actor, AccountPair pair, UUID binding) {
      return jdbc.query("""
          select active from fixture_grants g join direct_pairs p on p.conversation_id=g.conversation
          where p.account_low=? and p.account_high=? and actor=? and grant_id=?
          """, (rs, row) -> rs.getBoolean(1) ? Admission.ACTIVE : Admission.RETIRED,
          pair.low(), pair.high(), actor, binding).stream().findFirst().orElse(Admission.DENIED);
    }

    @Override public boolean mayDiscloseRequested(Caller caller, UUID actor, AccountPair pair, Send operation) {
      return true;
    }

    @Override public boolean mayDiscloseOriginal(Caller caller, UUID actor, AccountPair pair, Message original,
                                                UUID binding) {
      return visible(original.conversationId());
    }

    @Override public boolean mayReplayRetired(Caller caller, UUID actor, AccountPair pair, Message original,
                                             UUID binding) {
      return visible(original.conversationId());
    }

    @Override public Optional<UUID> issueForOpen(DirectVerifiedPrincipal actor, AccountPair pair, UUID id) {
      jdbc.update("insert into fixture_grants values (?,?,?,true) on conflict do nothing",
          id, actor.userId(), UUID.randomUUID());
      return metadata(actor, pair, id).map(Metadata::activeGrant);
    }

    @Override public Optional<Metadata> metadata(DirectVerifiedPrincipal actor, AccountPair pair, UUID id) {
      if (!visible(id)) return Optional.empty();
      return jdbc.query("select grant_id from fixture_grants where conversation=? and actor=? and active",
          (rs, row) -> new Metadata(rs.getObject(1, UUID.class), null, Instant.EPOCH),
          id, actor.userId()).stream().findFirst();
    }

    @Override public Optional<VisibleHistory> history(DirectVerifiedPrincipal actor, AccountPair pair, UUID id) {
      return visible(id) ? Optional.of(new VisibleHistory(revision, intervals)) : Optional.empty();
    }

    private boolean visible(UUID id) {
      return !Boolean.TRUE.equals(jdbc.queryForObject(
          "select exists(select 1 from fixture_hidden where conversation=?)", Boolean.class, id));
    }
  }
}
