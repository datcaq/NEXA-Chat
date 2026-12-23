package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.groups.GroupCandidateOperations;
import com.nexa.chat.backend.groups.GroupContracts;
import com.nexa.chat.backend.groups.GroupProblem;
import com.nexa.chat.backend.groups.GroupService;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "nexa.auth.postgres-candidate.enabled=true",
    "nexa.privacy.postgres-candidate.enabled=true",
    "nexa.groups.postgres-directory-candidate.enabled=true",
    "nexa.groups.relationship-invitations-candidate.enabled=true",
    "nexa.groups.membership-period-candidate.enabled=true",
    "nexa.messaging.group-candidate.enabled=true",
    "nexa.messaging.group-candidate.cursor-ttl-seconds=600",
    "nexa.messaging.group-candidate.max-body-bytes=16000",
    "nexa.messaging.group-candidate.lock-timeout-ms=750",
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate"
})
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
@ActiveProfiles("direct-disposable-test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GroupCandidateOperationsPostgresTest {
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager manager;
  @Autowired GroupCandidateOperations groups;
  @Autowired GroupService membership;
  @Autowired TestRestTemplate http;
  @Autowired JwtDecoder decoder;
  @Autowired PostgresRelationshipWriter relationships;
  static final AtomicInteger phones = new AtomicInteger(7000);
  static final UUID LEGACY_OWNER = UUID.randomUUID(), LEGACY_GROUP = UUID.randomUUID();

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry properties) throws Exception {
    CombinedPersistentBackendPostgresTest.configure(properties);
    byte[] key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
    properties.add("nexa.messaging.group-candidate.cursor-key", () -> Base64.getEncoder().encodeToString(key));
  }

  @BeforeAll
  static void schema(@Autowired JdbcTemplate jdbc, @Autowired PlatformTransactionManager manager) throws Exception {
    assertTrue(jdbc.queryForObject("show server_version", String.class).startsWith("16.16"));
    CombinedPersistentBackendPostgresTest.applyDisposableSchema(jdbc, manager);
    String periods = new ClassPathResource("db/groups-candidate/membership-periods.sql")
        .getContentAsString(StandardCharsets.UTF_8);
    String messages = new ClassPathResource("db/groups-candidate/group-text.sql")
        .getContentAsString(StandardCharsets.UTF_8);
    String currentSend = new ClassPathResource("db/groups-candidate/g14-current-send.sql")
        .getContentAsString(StandardCharsets.UTF_8);
    String prospectiveCutoff = new ClassPathResource("db/groups-candidate/g14-prospective-cutoff.sql")
        .getContentAsString(StandardCharsets.UTF_8);
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.execute(periods);
      jdbc.update("insert into users(id) values (?)", LEGACY_OWNER);
      jdbc.update("insert into conversations(id,type,title,created_at,updated_at) values (?,'GROUP','Legacy history uncertainty',clock_timestamp(),clock_timestamp())", LEGACY_GROUP);
      jdbc.update("insert into conversation_members(id,conversation_id,user_id,role,status,joined_at) values (?,?,?,'OWNER','ACTIVE',clock_timestamp())",
          UUID.randomUUID(), LEGACY_GROUP, LEGACY_OWNER);
      jdbc.execute(messages);
      jdbc.execute(currentSend);
      jdbc.execute(prospectiveCutoff);
    });
  }

  @AfterAll static void stop() throws Exception { CombinedPersistentBackendPostgresTest.stopJwks(); }

  @Test
  void committedSendAndConcurrentReplayAllocateOneSequence() throws Exception {
    Actor owner = actor(), member = actor(), outsider = actor();
    UUID group = group(owner, member), key = UUID.randomUUID();
    var subscription = groups.subscribe(member.caller(), group);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      CountDownLatch start = new CountDownLatch(1);
      var first = pool.submit(() -> { start.await(); return groups.send(owner.caller(), group, key, "Frozen body"); });
      var second = pool.submit(() -> { start.await(); return groups.send(owner.caller(), group, key, "Frozen body"); });
      start.countDown();
      var a = first.get(15, TimeUnit.SECONDS); var b = second.get(15, TimeUnit.SECONDS);
      assertEquals(a.message(), b.message()); assertNotEquals(a.created(), b.created());
      assertEquals("1", a.message().serverSequence());
      assertEquals(1, count(group)); assertEquals(1L, watermark(group));
      assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
      assertEquals(a.message().messageId(), jdbc.queryForObject(
          "select id from group_candidate_text_messages where conversation_id=?", UUID.class, group));
      denied(409, () -> groups.send(owner.caller(), group, key, "Changed body"));
      denied(404, () -> groups.send(outsider.caller(), group, key, "Frozen body"));
      groups.requireDelivery(member.caller(), subscription, a.message().messageId());
      assertEquals(1, groups.history(member.caller(), group, 100, null).items().size());
    }
  }

  @Test
  void fixedWatermarkCursorBindsAccountSessionGroupLimitAndVisibilityRevision() {
    Actor owner = actor(), member = actor(); UUID group = group(owner, member);
    for (int i = 1; i <= 3; i++) groups.send(owner.caller(), group, UUID.randomUUID(), "Message " + i);
    var first = groups.history(member.caller(), group, 1, null);
    assertEquals("3", first.items().getFirst().serverSequence()); assertNotNull(first.nextCursor());
    groups.send(owner.caller(), group, UUID.randomUUID(), "Later than watermark");
    var second = groups.history(member.caller(), group, 1, first.nextCursor());
    assertEquals("2", second.items().getFirst().serverSequence());
    denied(400, () -> groups.history(owner.caller(), group, 1, first.nextCursor()));
    denied(400, () -> groups.history(member.caller(), group, 2, first.nextCursor()));
    UUID another = group(owner, member);
    denied(400, () -> groups.history(member.caller(), another, 1, first.nextCursor()));
    Actor secondSession = login(member.id(), member.phone(), member.password());
    denied(400, () -> groups.history(secondSession.caller(), group, 1, first.nextCursor()));
    jdbc.update("""
        update group_candidate_membership_periods set visibility_revision=visibility_revision+1
        where id=?
        """, first.membership().periodId());
    denied(400, () -> groups.history(member.caller(), group, 1, first.nextCursor()));
    denied(404, () -> groups.requireDelivery(member.caller(), first.membership(), first.items().getFirst().messageId()));
  }

  @Test
  void rejoinCannotReuseOldPeriodHistoryCursorSubscriptionOrSendKey() {
    Actor owner = actor(), member = actor(); UUID group = group(owner, member), key = UUID.randomUUID();
    groups.send(member.caller(), group, key, "Old member message");
    groups.send(owner.caller(), group, UUID.randomUUID(), "Old owner message");
    var old = groups.history(member.caller(), group, 1, null);
    retire(group, member, "REMOVED");
    denied(404, () -> groups.history(member.caller(), group, 1, old.nextCursor()));
    groups.send(owner.caller(), group, UUID.randomUUID(), "Absent period");
    reactivate(group, member);
    var joined = groups.subscribe(member.caller(), group);
    assertNotEquals(old.membership().periodId(), joined.periodId()); assertEquals(4, joined.firstVisibleSequence());
    assertTrue(groups.history(member.caller(), group, 100, null).items().isEmpty());
    denied(400, () -> groups.history(member.caller(), group, 1, old.nextCursor()));
    denied(404, () -> groups.send(member.caller(), group, key, "Old member message"));
    denied(404, () -> groups.requireDelivery(member.caller(), old.membership(), old.items().getFirst().messageId()));
    groups.send(member.caller(), group, UUID.randomUUID(), "New period");
    assertEquals(List.of("4"), groups.history(member.caller(), group, 100, null).items().stream()
        .map(GroupCandidateOperations.Message::serverSequence).toList());
    assertEquals(4, groups.history(owner.caller(), group, 100, null).items().size());
  }

  @Test
  void revokedSenderDoesNotPreventIndependentCurrentRecipientAdmission() {
    Actor owner = actor(), member = actor(); UUID group = group(owner, member);
    var recipient = groups.subscribe(member.caller(), group);
    var sent = groups.send(owner.caller(), group, UUID.randomUUID(), "Committed before logout");
    logout(owner);
    denied(401, () -> groups.requireDelivery(owner.caller(), sent.membership(), sent.message().messageId()));
    groups.requireDelivery(member.caller(), recipient, sent.message().messageId());
    logout(member);
    denied(401, () -> groups.requireDelivery(member.caller(), recipient, sent.message().messageId()));
    assertEquals(1, count(group));
  }

  @Test
  void eligibilityDisableEnableFencesOldCursorAndSubscriptionWithoutRevokingCurrentSession() {
    Actor owner = actor(), member = actor(); UUID group = group(owner, member);
    groups.send(owner.caller(), group, UUID.randomUUID(), "Epoch fence witness");
    groups.send(owner.caller(), group, UUID.randomUUID(), "Second page item");
    var oldPage = groups.history(member.caller(), group, 1, null);
    var oldMembership = oldPage.membership();
    assertTrue(oldMembership.eligibilityEpoch() >= 0);
    relationships.setAccountEligibility(Map.of(member.id(), false));
    relationships.setAccountEligibility(Map.of(member.id(), true));
    assertEquals(2, count(group));
    denied(404, () -> groups.requireDelivery(member.caller(), oldMembership,
        oldPage.items().getFirst().messageId()));
    denied(400, () -> groups.history(member.caller(), group, 1, oldPage.nextCursor()));
    var current = groups.subscribe(member.caller(), group);
    assertTrue(current.eligibilityEpoch() > oldMembership.eligibilityEpoch());
    assertEquals(2, groups.history(member.caller(), group, 100, null).items().size());
  }

  @Test
  void revocationAtEnqueueOrDispatchAndAuthorityOutageFailClosed() {
    Actor owner = actor(), member = actor(); UUID group = group(owner, member);
    var before = groups.subscribe(member.caller(), group);
    var sent = groups.send(owner.caller(), group, UUID.randomUUID(), "Queue witness");
    groups.requireDelivery(member.caller(), before, sent.message().messageId());
    retire(group, member, "LEFT");
    denied(404, () -> groups.requireDelivery(member.caller(), before, sent.message().messageId()));
    denied(404, () -> groups.subscribe(member.caller(), group));
    jdbc.execute("alter table group_candidate_membership_periods rename to group_candidate_periods_unavailable");
    try {
      denied(503, () -> groups.history(owner.caller(), group, 1, null));
      denied(503, () -> groups.send(owner.caller(), group, UUID.randomUUID(), "Outage"));
    } finally {
      jdbc.execute("alter table group_candidate_periods_unavailable rename to group_candidate_membership_periods");
    }
    assertEquals(1, count(group)); assertEquals(1L, watermark(group));
  }

  @Test
  void sendInsertFailureRollsBackSequenceAndCannotReturnAcknowledgement() {
    Actor owner = actor(); UUID group = group(owner);
    jdbc.execute("""
        create function group_test_fail_insert() returns trigger language plpgsql as $$
        begin raise exception 'injected candidate storage failure'; end; $$
        """);
    jdbc.execute("""
        create trigger group_test_fail_insert before insert on group_candidate_text_messages
        for each row execute function group_test_fail_insert()
        """);
    try { denied(503, () -> groups.send(owner.caller(), group, UUID.randomUUID(), "Rollback")); }
    finally {
      jdbc.execute("drop trigger group_test_fail_insert on group_candidate_text_messages");
      jdbc.execute("drop function group_test_fail_insert()");
    }
    assertEquals(0, count(group)); assertEquals(0L, watermark(group));
    assertThrows(IllegalStateException.class, () -> new TransactionTemplate(manager).execute(
        status -> groups.send(owner.caller(), group, UUID.randomUUID(), "Ambient transaction")));
  }

  @Test
  void conversationLockTimeoutFailsClosedWithoutAllocatingSequence() {
    Actor owner = actor(); UUID group = group(owner);
    long result;
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
        long started = System.nanoTime();
        var send = pool.submit(() -> assertThrows(GroupProblem.class,
            () -> groups.send(owner.caller(), group, UUID.randomUUID(), "Lock timeout")));
        assertEquals(503, assertDoesNotThrow(() -> send.get(5, TimeUnit.SECONDS)).status);
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
      });
      result = pending;
    } catch (Exception failure) { throw new AssertionError(failure); }
    assertTrue(result >= 500 && result < 5000, "GROUP lock timeout should be bounded: " + result + "ms");
    assertEquals(0, count(group)); assertEquals(0L, watermark(group));
  }

  @Test
  void nulCharacterIsRejectedBeforePostgresAndDoesNotConsumeSequence() {
    Actor owner = actor(); UUID group = group(owner);
    denied(400, () -> groups.send(owner.caller(), group, UUID.randomUUID(), "invalid\0body"));
    assertEquals(0, count(group)); assertEquals(0L, watermark(group));
  }

  @Test
  void retirementSerializesBeforeWaitingSendAndPreventsCommit() throws Exception {
    Actor owner = actor(), member = actor(); UUID group = group(owner, member);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var send = pool.submit(() -> assertThrows(GroupProblem.class,
            () -> groups.send(member.caller(), group, UUID.randomUUID(), "Must not commit")));
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        boolean waiting = false;
        while (!waiting && System.nanoTime() < deadline) {
          waiting = jdbc.queryForObject("select exists(select 1 from pg_stat_activity where ?=any(pg_blocking_pids(pid)))",
              Boolean.class, holder);
          if (!waiting) java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        assertTrue(waiting, "Expected GROUP conversation-lock contention");
        jdbc.update("update conversation_members set status='REMOVED',left_at=clock_timestamp() where conversation_id=? and user_id=?",
            group, member.id());
        return send;
      });
      assertEquals(404, pending.get(15, TimeUnit.SECONDS).status);
    }
    assertEquals(0, count(group)); assertEquals(0L, watermark(group));
  }

  @Test
  void databaseRejectsCrossAccountPeriodLinkageAndMutation() {
    Actor owner = actor(), member = actor(); UUID group = group(owner, member);
    var ownerPeriod = groups.subscribe(owner.caller(), group);
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update("""
        insert into group_candidate_text_messages
        (id,conversation_id,sender_id,sender_period_id,client_message_id,payload,server_sequence)
        values (?,?,?,?,?,'Invalid account binding',1)
        """, UUID.randomUUID(), group, member.id(), ownerPeriod.periodId(), UUID.randomUUID()));
    groups.send(owner.caller(), group, UUID.randomUUID(), "Immutable");
    assertThrows(org.springframework.dao.DataAccessException.class,
        () -> jdbc.update("update group_candidate_text_messages set payload='Changed' where conversation_id=?", group));
    assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
        update group_candidate_membership_periods set first_visible_sequence=first_visible_sequence+1 where id=?
        """, ownerPeriod.periodId()));
    retire(group, member, "REMOVED");
    assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
        update group_candidate_membership_periods set ended_at=null,end_reason=null
        where conversation_id=? and user_id=?
        """, group, member.id()));
  }

  @Test
  void migrationDoesNotInventHistoryBoundaryForExistingMemberships() throws Exception {
    String phone = "+1202555" + phones.incrementAndGet(), password = UUID.randomUUID().toString();
    jdbc.update("insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled) values (?,?,?,true)",
        LEGACY_OWNER, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password));
    assertTrue(relationships.registerAccountEligibility(LEGACY_OWNER, true));
    Actor owner = login(LEGACY_OWNER, phone, password);
    assertNull(jdbc.queryForObject("select first_visible_sequence from group_candidate_membership_periods where conversation_id=?",
        Long.class, LEGACY_GROUP));
    denied(409, () -> groups.history(owner.caller(), LEGACY_GROUP, 1, null));
    jdbc.execute("alter table group_candidate_cutoff_audit rename to g14_test_audit_outage");
    try {
      denied(503, () -> groups.send(owner.caller(), LEGACY_GROUP, UUID.randomUUID(), "Must wait for cutoff"));
      assertEquals(0L, watermark(LEGACY_GROUP));
      assertNull(jdbc.queryForObject(
          "select first_visible_sequence from group_candidate_membership_periods where conversation_id=?",
          Long.class, LEGACY_GROUP));
    } finally {
      jdbc.execute("alter table g14_test_audit_outage rename to group_candidate_cutoff_audit");
    }
    assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
        update group_candidate_membership_periods set first_visible_sequence=2,visibility_revision=2
        where conversation_id=?
        """, LEGACY_GROUP));
    UUID key = UUID.randomUUID();
    GroupCandidateOperations.Membership subscription;
    GroupCandidateOperations.SendResult sent;
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var cutoff = new java.util.concurrent.atomic.AtomicReference<
          java.util.concurrent.Future<GroupCandidateOperations.Membership>>();
      var pendingSend = new TransactionTemplate(manager).execute(status -> {
        jdbc.queryForObject("select last_sequence from group_candidate_streams where conversation_id=? for update",
            Long.class, LEGACY_GROUP);
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        cutoff.set(workers.submit(() -> groups.subscribe(owner.caller(), LEGACY_GROUP)));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean waiting = false;
        while (!waiting && System.nanoTime() < deadline) {
          waiting = jdbc.queryForObject(
              "select exists(select 1 from pg_stat_activity where ?=any(pg_blocking_pids(pid)))",
              Boolean.class, holder);
          if (!waiting) java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        assertTrue(waiting, "Expected cutoff transaction to wait on the stream allocator lock");
        return workers.submit(() -> groups.send(owner.caller(), LEGACY_GROUP, key, "Current message"));
      });
      subscription = cutoff.get().get(15, TimeUnit.SECONDS);
      sent = pendingSend.get(15, TimeUnit.SECONDS);
    }
    assertEquals(1L, subscription.firstVisibleSequence());
    assertEquals(0L, jdbc.queryForObject(
        "select audited_last_sequence from group_candidate_cutoff_audit where period_id=?",
        Long.class, subscription.periodId()));
    assertTrue(sent.created());
    assertEquals("1", sent.message().serverSequence());
    assertEquals(List.of(sent.message()), groups.history(owner.caller(), LEGACY_GROUP, 1, null).items());
    assertEquals(sent.message(), groups.send(owner.caller(), LEGACY_GROUP, key, "Current message").message());
    denied(404, () -> groups.requireDelivery(owner.caller(),
        groups.subscribe(owner.caller(), LEGACY_GROUP), sent.message().messageId()));
    assertEquals(1, count(LEGACY_GROUP));
  }

  private Actor actor() {
    UUID id = UUID.randomUUID(); String phone = "+1202555" + phones.incrementAndGet();
    String password = UUID.randomUUID().toString();
    jdbc.update("insert into users(id) values (?)", id);
    jdbc.update("insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled) values (?,?,?,true)",
        id, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password));
    assertTrue(relationships.registerAccountEligibility(id, true));
    return login(id, phone, password);
  }
  private Actor login(UUID id, String phone, String password) {
    var response = http.postForEntity("/api/v1/auth/login", Map.of("phoneE164", phone, "password", password), JsonNode.class);
    assertEquals(200, response.getStatusCode().value()); JsonNode auth = response.getBody(); assertNotNull(auth);
    var caller = VerifiedCaller.fromAuthentication(new JwtAuthenticationToken(
        decoder.decode(auth.required("accessToken").asText()), List.of()));
    assertNotNull(caller);
    return new Actor(id, phone, password, auth.required("refreshToken").asText(), caller);
  }
  private UUID group(Actor owner, Actor... members) {
    UUID group = membership.create(owner.id(), owner.caller().sessionId(), UUID.randomUUID().toString(),
        new GroupContracts.Create("Disposable GROUP TEXT", List.of())).group().conversation().id;
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
      for (Actor member : members) jdbc.update("""
          insert into conversation_members(id,conversation_id,user_id,role,status,joined_at)
          values (?,?,?,'MEMBER','ACTIVE',clock_timestamp())
          """, UUID.randomUUID(), group, member.id());
    });
    return group;
  }
  private void retire(UUID group, Actor member, String state) {
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
      jdbc.update("update conversation_members set status=?,left_at=clock_timestamp() where conversation_id=? and user_id=?",
          state, group, member.id());
    });
  }
  private void reactivate(UUID group, Actor member) {
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
      jdbc.update("update conversation_members set status='ACTIVE',left_at=null,joined_at=clock_timestamp() where conversation_id=? and user_id=?",
          group, member.id());
    });
  }
  private void logout(Actor actor) {
    assertEquals(204, http.postForEntity("/api/v1/auth/logout", Map.of("refreshToken", actor.refresh()), Void.class)
        .getStatusCode().value());
  }
  private int count(UUID group) { return jdbc.queryForObject("select count(*) from group_candidate_text_messages where conversation_id=?", Integer.class, group); }
  private long watermark(UUID group) { return jdbc.queryForObject("select last_sequence from group_candidate_streams where conversation_id=?", Long.class, group); }
  private static void denied(int status, org.junit.jupiter.api.function.Executable action) {
    assertEquals(status, assertThrows(GroupProblem.class, action).status);
  }
  private record Actor(UUID id, String phone, String password, String refresh, VerifiedCaller caller) {}
}
