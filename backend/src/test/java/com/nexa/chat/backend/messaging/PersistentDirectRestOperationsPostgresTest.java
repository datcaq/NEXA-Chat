package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.auth.RelationshipTestAuth;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.messaging.DirectRestContracts.*;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** TV2 Operations against the exact TV3 JDBC writer and Reader on disposable PostgreSQL. */
@Testcontainers
class PersistentDirectRestOperationsPostgresTest {
  @Container static final PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");
  private static final String SCHEMA = "nexa_relationship_candidate.";
  private static final PostgresRelationshipWriter.Disclosure ALL =
      new PostgresRelationshipWriter.Disclosure(true, true, true, true);
  private static JdbcTemplate jdbc;
  private static DataSourceTransactionManager manager;
  private static RelationshipTestAuth auth;
  private static TransactionTemplate separate;
  private static PostgresRelationshipWriter writer;
  private static PostgresHistoryVisibility visibility;
  private static DirectMessageStore store;
  private Actor a, b, c;
  private DirectRestOperations operations;
  private Runnable afterStorage;
  private final LinkedHashSet<Long> transactionIds = new LinkedHashSet<>();

  @BeforeAll
  static void schema() throws Exception {
    var source = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
    jdbc = new JdbcTemplate(source);
    manager = new DataSourceTransactionManager(source);
    auth = new RelationshipTestAuth(source, manager);
    writer = new PostgresRelationshipWriter(jdbc, manager, auth.fence());
    visibility = new PostgresHistoryVisibility(jdbc, manager, auth.fence());
    store = new DirectMessageStore(jdbc);
    separate = new TransactionTemplate(manager);
    separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    Flyway.configure().dataSource(source).locations("classpath:db/migration", "classpath:db/direct-candidate")
        .load().migrate();
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.execute(readSql("auth-schema/schema-candidate.sql"));
      jdbc.execute(readSql("db/relationship-candidate/schema-candidate.sql"));
    });
    System.out.println("TV2 persistent Operations PostgreSQL " + jdbc.queryForObject("show server_version", String.class));
  }

  @BeforeEach
  void accounts() {
    a = actor();
    b = actor();
    c = actor();
    var key = new SecretKeySpec(new byte[32], "AES");
    var cursor = new DirectRestCursor(new DirectRestCursor.Keys() {
      public DirectRestCursor.Key current() { return new DirectRestCursor.Key(1, key); }
      public Optional<javax.crypto.SecretKey> lookup(int id) { return id == 1 ? Optional.of(key) : Optional.empty(); }
    }, Clock.systemUTC());
    var delegate = auth.fence();
    var policy = new PersistentDirectRestPolicy(jdbc, manager, (user, session) -> {
      transactionIds.add(xid());
      Runnable callback = afterStorage;
      if (callback != null) {
        afterStorage = null;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
          @Override public void afterCommit() {
            separate.executeWithoutResult(status -> callback.run());
          }
        });
      }
      return delegate.lockCurrentSession(user, session);
    });
    operations = new DirectRestOperations(jdbc, manager, policy, cursor);
  }

  @Test
  void freshSendCommitsDisclosureInStorageTransactionAndReplaysExactReceipt() {
    Conversation target = open(a, b);
    assertEquals(target.id(), operations.open(b.principal(), a.id()).conversation().id());
    var request = text("atomic");
    transactionIds.clear();
    var result = send(target, request);
    assertFalse(result.replay());
    var ids = List.copyOf(transactionIds);
    assertEquals(2, ids.size());
    var committed = store.findMessage(a.id(), request.clientMessageId()).orElseThrow();
    assertEquals(result.result().message().messageId(), committed.message().id());
    assertEquals(target.directAuthorityId(), committed.authorityBinding());
    assertEquals(1L, committed.message().serverSequence());
    var persisted = jdbc.queryForMap("""
        select m.xmin::text::bigint as storage_xid, d.xmin::text::bigint as writer_xid,
               m.sender_id, m.conversation_id, m.server_sequence, d.grant_id, g.generation
          from direct_text_messages m
          join nexa_relationship_candidate.direct_operation_disclosures d on d.message_id=m.id
          join nexa_relationship_candidate.direct_authority_grants g on g.id=d.grant_id
         where m.id=? and d.original_visible and d.authorized_revision is not null
        """, committed.message().id());
    assertEquals(ids.getFirst(), persisted.get("storage_xid"));
    assertEquals(ids.getFirst(), persisted.get("writer_xid"));
    assertEquals(a.id(), persisted.get("sender_id"));
    assertEquals(target.id(), persisted.get("conversation_id"));
    assertEquals(1L, persisted.get("server_sequence"));
    assertEquals(grant(target).id(), persisted.get("grant_id"));
    assertEquals(grant(target).generation(), persisted.get("generation"));
    var replay = send(target, request);
    assertTrue(replay.replay());
    assertEquals(result.result(), replay.result());
    assertState(target, 1);
    System.out.printf("TV2 atomic binding message=%s grant=%s generation=%s storage=%d disclosure=%s admission=%d%n",
        committed.message().id(), persisted.get("grant_id"), persisted.get("generation"),
        ids.getFirst(), persisted.get("writer_xid"), ids.getLast());
  }

  @Test
  void missingEvidenceAndWriterFailureDoNotConsumeTheMessageKeyOrSequence() {
    Conversation target = open(a, b);
    AccountPair pair = AccountPair.of(a.id(), b.id());
    var request = text("retry afterward");
    writer.setFreshOriginalPermission(pair, a.id(), false);
    expect(NOT_FOUND, () -> send(target, request));
    assertTrue(store.findMessage(a.id(), request.clientMessageId()).isEmpty());
    assertState(target, 0);

    writer.setFreshOriginalPermission(pair, a.id(), true);
    jdbc.execute("alter table " + SCHEMA + "direct_operation_disclosures add constraint tv2_writer_failure "
        + "check (authorized_revision is null) not valid");
    try {
      expect(AUTHORITY_UNAVAILABLE, () -> send(target, request));
      assertTrue(store.findMessage(a.id(), request.clientMessageId()).isEmpty());
      assertState(target, 0);
    } finally {
      jdbc.execute("alter table " + SCHEMA + "direct_operation_disclosures drop constraint tv2_writer_failure");
    }
    assertFalse(send(target, request).replay());
    assertState(target, 1);
  }

  @Test
  void retiredRequestedGrantAfterStorageConcealsConflictAndKeepsOriginal() {
    Conversation original = open(a, b);
    Conversation requested = open(a, c);
    var request = text("immutable");
    send(original, request);
    var saved = store.findMessage(a.id(), request.clientMessageId()).orElseThrow();
    expect(IDEMPOTENCY_CONFLICT, () -> send(requested, request));

    GrantKey requestedGrant = grant(requested);
    long[] revocation = {0};
    afterStorage = () -> {
      revocation[0] = xid();
      writer.retireGrant(AccountPair.of(a.id(), c.id()), a.id(), requestedGrant);
    };
    transactionIds.clear();
    expect(NOT_FOUND, () -> send(requested, request));
    var ids = List.copyOf(transactionIds);
    assertEquals(2, ids.size());
    assertTrue(revocation[0] > 0);
    assertFalse(ids.contains(revocation[0]));
    assertEquals(saved, store.findMessage(a.id(), request.clientMessageId()).orElseThrow());
    assertState(original, 1);
    assertState(requested, 0);
    assertTrue(send(original, request).replay());
    System.out.printf("TV2 requested grant retirement storage=%d revocation=%d admission=%d grant=%s%n",
        ids.getFirst(), revocation[0], ids.getLast(), requestedGrant.id());
  }

  @Test
  void sessionRevocationAfterStorageReturns401AndPreservesCommittedDisclosure() {
    Conversation target = open(a, b);
    var request = text("committed before logout");
    afterStorage = () -> assertTrue(auth.revoke(a.refreshHash()));
    expect(UNAUTHENTICATED, () -> send(target, request));
    assertTrue(store.findMessage(a.id(), request.clientMessageId()).isPresent());
    assertState(target, 1);
  }

  @Test
  void authDatabaseUnavailableAfterStorageSuppressesAcknowledgement() {
    Conversation target = open(a, b);
    var request = text("committed before outage");
    afterStorage = () -> jdbc.execute("alter table nexa_auth_candidate.sessions rename to tv2_unavailable_sessions");
    try {
      expect(AUTHORITY_UNAVAILABLE, () -> send(target, request));
      assertTrue(store.findMessage(a.id(), request.clientMessageId()).isPresent());
      assertState(target, 1);
    } finally {
      jdbc.execute("alter table nexa_auth_candidate.tv2_unavailable_sessions rename to sessions");
    }
  }

  @Test
  void accountRestrictionFencesOpenOnDifferentPair() throws Exception {
    open(a, b);
    AccountPair nextPair = preparePair(a, c);
    var holder = new CompletableFuture<Integer>();
    var release = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var restriction = pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
        writer.setAccountEligibility(Map.of(a.id(), false));
        holder.complete(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
        try {
          assertTrue(release.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          throw new AssertionError(interrupted);
        }
      }));
      Future<?> open;
      try {
        int pid = holder.get(6, TimeUnit.SECONDS);
        open = pool.submit(() -> expect(NOT_FOUND, () -> operations.open(a.principal(), c.id())));
        int waiter = awaitEligibilityWaiter(pid);
        System.out.printf("TV2 persistent account restriction before OPEN waiter=%d blocker=%d%n", waiter, pid);
      } finally {
        release.countDown();
      }
      restriction.get(6, TimeUnit.SECONDS);
      open.get(6, TimeUnit.SECONDS);
    }
    assertTrue(store.findConversation(nextPair).isEmpty());
  }

  @Test
  void persistentHistoryKeepsOtherActorsCursorAndOriginalSnapshot() {
    Conversation target = open(a, b);
    AccountPair pair = AccountPair.of(a.id(), b.id());
    var intervals = List.of(new Interval(1, 2), new Interval(4, 5), new Interval(7, Long.MAX_VALUE));
    visibility.replace(pair, a.id(), target.id(), intervals);
    visibility.replace(pair, b.id(), target.id(), intervals);
    for (int i = 1; i <= 8; i++) send(target, text("message " + i));

    var aFirst = operations.history(a.principal(), target.id(), new PageRequest(2, null));
    var bFirst = operations.history(b.principal(), target.id(), new PageRequest(2, null));
    assertEquals(List.of("7", "8"), sequences(aFirst));
    assertEquals(List.of("7", "8"), sequences(bFirst));
    var aCursor = new PageRequest(2, aFirst.nextCursor());
    var bCursor = new PageRequest(2, bFirst.nextCursor());
    expect(INVALID_CURSOR, () -> operations.history(a.principal(), target.id(), bCursor));
    send(target, text("outside snapshot"));
    assertState(target, 9);

    visibility.replace(pair, a.id(), target.id(), List.of(new Interval(4, 5)));
    expect(MEMBERSHIP_CHANGED, () -> operations.history(a.principal(), target.id(), aCursor));
    var bNext = operations.history(b.principal(), target.id(), bCursor);
    assertEquals(List.of("4", "5"), sequences(bNext));
    var bLast = operations.history(b.principal(), target.id(), new PageRequest(2, bNext.nextCursor()));
    assertEquals(List.of("1", "2"), sequences(bLast));
    assertNull(bLast.nextCursor());

    writer.setDisclosure(pair, a.id(), new PostgresRelationshipWriter.Disclosure(true, true, false, true));
    expect(NOT_FOUND, () -> operations.history(a.principal(), target.id(), aCursor));
  }

  private Conversation open(Actor sender, Actor peer) {
    preparePair(sender, peer);
    return operations.open(sender.principal(), peer.id()).conversation();
  }

  private static int awaitEligibilityWaiter(int holder) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
    do {
      var waiters = jdbc.queryForList("""
          select pid from pg_stat_activity where ?=any(pg_blocking_pids(pid))
            and wait_event_type='Lock' and query like '%account_eligibility%'
          """, Integer.class, holder);
      if (!waiters.isEmpty()) return waiters.getFirst();
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
    } while (System.nanoTime() < deadline);
    return fail("OPEN did not wait on the persistent account eligibility fence");
  }

  private static AccountPair preparePair(Actor sender, Actor peer) {
    var pair = AccountPair.of(sender.id(), peer.id());
    for (UUID member : List.of(sender.id(), peer.id())) {
      writer.setDisclosure(pair, member, ALL);
      writer.grantConsent(pair, member);
      writer.setFreshOriginalPermission(pair, member, true);
    }
    return pair;
  }

  private DirectMessagingController.SendOutcome send(Conversation target, TextRequest request) {
    return operations.sendWithFinalAdmission(a.principal(), target.id(), target.directAuthorityId(), request);
  }

  private static GrantKey grant(Conversation target) {
    return jdbc.queryForObject("select id,generation from " + SCHEMA + "direct_authority_grants where id=?",
        (row, index) -> new GrantKey(row.getObject(1, UUID.class), row.getLong(2)), target.directAuthorityId());
  }

  private static void assertState(Conversation target, long count) {
    assertEquals(count, store.watermark(target.id()));
    assertEquals(count, jdbc.queryForObject("select count(*) from direct_text_messages where conversation_id=?",
        Long.class, target.id()));
    assertEquals(count, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_operation_disclosures d
          join nexa_relationship_candidate.direct_authority_grants g on g.id=d.grant_id
         where g.conversation_id=?
        """, Long.class, target.id()));
  }

  private static long xid() {
    return jdbc.queryForObject("select txid_current()", Long.class);
  }

  private static String readSql(String resource) {
    try {
      return new ClassPathResource(resource).getContentAsString(StandardCharsets.UTF_8);
    } catch (java.io.IOException error) {
      throw new java.io.UncheckedIOException(error);
    }
  }

  private static Actor actor() {
    UUID id = UUID.randomUUID();
    UUID session = UUID.randomUUID();
    String hash = UUID.randomUUID().toString().replace("-", "").repeat(2);
    jdbc.update("insert into users(id) values (?)", id);
    jdbc.update("insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled) values (?,?,?,true)",
        id, "+84" + String.format("%010d", Integer.toUnsignedLong(id.hashCode())), "{noop}disposable");
    assertTrue(writer.registerAccountEligibility(id, true));
    jdbc.update("insert into nexa_auth_candidate.sessions(id,user_id,created_at,absolute_expires_at) "
        + "values (?,?,now(),now()+interval '1 day')", session, id);
    jdbc.update("insert into nexa_auth_candidate.refresh_credentials(token_hash,session_id,generation) values (?,?,0)",
        hash, session);
    var jwt = Jwt.withTokenValue("component").header("alg", "RS256").subject(id.toString())
        .claim("sid", session.toString()).expiresAt(Instant.now().plusSeconds(3600)).build();
    return new Actor(id, DirectVerifiedPrincipal.from(new JwtAuthenticationToken(jwt, List.of())), hash);
  }

  private static TextRequest text(String body) {
    return new TextRequest(UUID.randomUUID(), body);
  }

  private static List<String> sequences(Page<TextMessage> page) {
    return page.items().stream().map(TextMessage::serverSequence).toList();
  }

  private static void expect(DirectRestErrors expected, Runnable call) {
    assertEquals(expected, assertThrows(DirectRestErrors.Failure.class, call::run).error());
  }

  private record Actor(UUID id, DirectVerifiedPrincipal principal, String refreshHash) {}
}
