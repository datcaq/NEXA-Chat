package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.groups.GroupCandidateOperations;
import com.nexa.chat.backend.groups.GroupContracts;
import com.nexa.chat.backend.groups.GroupService;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

/** Proposed GROUP framing executed on the existing TLS WSS host; owner wire acceptance is separate. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "nexa.v4.sessions.enabled=true","nexa.v4.work.enabled=true","nexa.v4.archive.enabled=true",
    "nexa.test.progress.enabled=true", "nexa.premium.read-cursor.enabled=true", "nexa.premium.discovery.enabled=true", "nexa.premium.inbox.enabled=true",
    "server.address=127.0.0.1", "nexa.auth.postgres-candidate.enabled=true",
    "nexa.privacy.postgres-candidate.enabled=true", "nexa.groups.postgres-directory-candidate.enabled=true",
    "nexa.groups.membership-period-candidate.enabled=true", "nexa.messaging.group-candidate.enabled=true",
    "nexa.groups.lifecycle-candidate.enabled=true",
    "nexa.messaging.group-history-candidate.enabled=true",
    "nexa.messaging.group-send-candidate.enabled=true",
    "nexa.messaging.group-candidate.idle-revalidation-seconds=2",
    "nexa.contacts.candidate.enabled=true", "nexa.groups.relationship-invitations-candidate.enabled=true",
    "nexa.groups.people-directory-candidate.enabled=true",
    "nexa.messaging.group-candidate.cursor-ttl-seconds=600", "nexa.messaging.group-candidate.max-body-bytes=16000",
    "nexa.messaging.group-candidate.lock-timeout-ms=3000",
    "nexa.messaging.group-wss-candidate.enabled=true", "nexa.messaging.direct-rest.enabled=true",
    "nexa.messaging.direct-wss.enabled=true", "nexa.messaging.direct-wss.max-queue=2",
    "nexa.messaging.direct-wss.max-subscriptions=2", "nexa.messaging.direct-wss.messages-per-second=10",
    "nexa.messaging.direct-wss.heartbeat-seconds=60", "nexa.messaging.direct-wss.idle-seconds=90",
    "nexa.messaging.direct-rest.cursor-key-id=37",
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate"
})
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
@ActiveProfiles("direct-disposable-test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import({CombinedPersistentBackendPostgresTest.ConflictHooks.class, GroupWssCandidatePostgresTest.Hooks.class,
    GroupWssCandidatePostgresTest.SubscriptionHooks.class})
class GroupWssCandidatePostgresTest {
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager manager;
  @Autowired GroupCandidateOperations operations;
  @Autowired GroupService membership;
  @Autowired TestRestTemplate http;
  @Autowired JwtDecoder decoder;
  @Autowired PostgresRelationshipWriter relationships;
  @Autowired org.apache.catalina.connector.Connector wssConnector;
  @Autowired GroupBarrier barrier;
  static final AtomicInteger phones = new AtomicInteger(8000);

  @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
    CombinedPersistentBackendPostgresTest.configure(properties);
    byte[] key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
    byte[] inboxKey = new byte[32]; new java.security.SecureRandom().nextBytes(inboxKey);
    properties.add("nexa.premium.inbox.cursor-key", () -> Base64.getEncoder().encodeToString(inboxKey));
    properties.add("nexa.messaging.group-candidate.cursor-key", () -> Base64.getEncoder().encodeToString(key));
  }
  @BeforeAll static void schema(@Autowired JdbcTemplate jdbc, @Autowired PlatformTransactionManager manager) throws Exception {
    GroupCandidateOperationsPostgresTest.schema(jdbc, manager);
    for (String sql : List.of("db/media-candidate/schema-candidate.sql",
        "media-settlement-candidate/V5__direct_media_projection.sql")) {
      jdbc.execute(new org.springframework.core.io.ClassPathResource(sql)
          .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
    var migrations = org.flywaydb.core.Flyway.configure().dataSource(jdbc.getDataSource())
        .locations("classpath:premium-candidate").table("premium_candidate_history")
        .baselineVersion("0").baselineOnMigrate(true).load();
    var before = jdbc.queryForList("select id from conversations order by id");
    assertFalse(before.isEmpty());
    assertEquals(1, migrations.migrate().migrationsExecuted);
    migrations.validate();
    var v4 = org.flywaydb.core.Flyway.configure().dataSource(jdbc.getDataSource())
        .locations("classpath:v4-candidate").table("v4_candidate_history")
        .baselineVersion("0").baselineOnMigrate(true).load();
    assertEquals(2,v4.migrate().migrationsExecuted);
    v4.validate();
    assertEquals(0,v4.migrate().migrationsExecuted);
    var lab = org.flywaydb.core.Flyway.configure().dataSource(jdbc.getDataSource())
        .locations("classpath:premium-lab").table("premium_lab_history")
        .baselineVersion("0").baselineOnMigrate(true).load();
    assertEquals(9,lab.migrate().migrationsExecuted);
    lab.validate();
    assertEquals(0,lab.migrate().migrationsExecuted);
    jdbc.update("insert into premium_storage_policy values(true,50000000,100000000,33554432,8,100,500000000,1000000) on conflict do nothing");
    assertEquals(0, migrations.migrate().migrationsExecuted);
    assertEquals(before,jdbc.queryForList("select id from conversations order by id"));
    System.out.println("PREMIUM migration=" + migrations.info().current().getVersion()
        + " preserved=" + before.size() + " repeat=0");
    var lifecycle = new org.springframework.core.io.ClassPathResource("db/groups-candidate/lifecycle.sql");
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      try {
        jdbc.execute(lifecycle.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
      } catch (java.io.IOException failure) {
        throw new java.io.UncheckedIOException(failure);
      }
    });
  }
  @AfterAll static void stop() throws Exception { CombinedPersistentBackendPostgresTest.stopJwks(); }

  @Test
  void liveMetadataPreservesCanonicalIdentityWithoutSensitivePayload() {
    var scope=new RecipientProgress.Target(UUID.randomUUID(),UUID.randomUUID(),1);
    var cursor=new DirectWebSocketGateway.LiveCursor(new PremiumLab.Start(scope,9),UUID.randomUUID());
    UUID message=UUID.randomUUID();
    for(String kind:java.util.List.of("TEXT","FILE","VOICE","LOCATION")) {
      var frame=cursor.frame(UUID.randomUUID(),java.util.Map.of("id",message,"sequence","10","kind",kind,
          "latitude",42,"body","private","sha256","secret"));
      var payload=(java.util.Map<?,?>)frame.get("payload");
      assertEquals(message,payload.get("messageId"));
      assertEquals("10",payload.get("serverSequence"));
      assertEquals(kind.equals("FILE")?"MEDIA":kind,payload.get("kind"));
      assertEquals(java.util.Set.of("messageId","serverSequence","kind","createdAt","replyToMessageId"),payload.keySet());
    }
  }

  @Test
  void trialHeaderRejectsDuplicateLineage() {
    var request=new org.springframework.mock.web.MockHttpServletRequest();
    String header="X-Direct-Authority";
    assertThrows(DirectRestErrors.Failure.class,()->PremiumTrialAdapter.header(request,header));
    request.addHeader(header,"first");
    assertEquals("first",PremiumTrialAdapter.header(request,header));
    request.addHeader(header,"second");
    assertThrows(DirectRestErrors.Failure.class,()->PremiumTrialAdapter.header(request,header));
  }

  @Test
  void timelineReplayRequiresSubscriptionAndNonnegativeCheckpoint() {
    var scope=new RecipientProgress.Target(UUID.randomUUID(),UUID.randomUUID(),1);
    var subscription=UUID.randomUUID();
    assertThrows(DirectRestErrors.Failure.class,()->new PremiumLab.Replay(scope,null,0));
    assertThrows(DirectRestErrors.Failure.class,()->new PremiumLab.Replay(scope,subscription,-1));
    assertEquals(0,new PremiumLab.Replay(scope,subscription,0).after());
    assertEquals(Long.MAX_VALUE,new PremiumLab.Replay(scope,subscription,Long.MAX_VALUE).after());
  }

  @Test
  void premiumRequiresExactBilateralSelection() {
    String protocol = "nexa.premium.v1";
    assertTrue(PremiumEvents.negotiated(List.of(protocol),protocol));
    assertFalse(PremiumEvents.negotiated(null,protocol));
    assertFalse(PremiumEvents.negotiated(List.of(protocol,protocol),protocol));
    assertFalse(PremiumEvents.negotiated(List.of(protocol),"nexa.premium.lab.v1"));
    assertFalse(PremiumEvents.negotiated(List.of("nexa.premium.lab.v1"),protocol));
  }

  @Test
  void lifecycleTransfersAtomicallyAndRetiresMembersThroughHttp() throws Exception {
    Actor owner = actor(), member = actor(), other = actor(), administrator = actor();
    UUID group = group(owner, member);
    addMember(group, administrator, "ADMIN");
    UUID ownerPeriod = period(group, owner), memberPeriod = period(group, member);
    UUID adminPeriod = period(group, administrator);
    assertEquals(403, lifecycle(HttpMethod.DELETE, group, "/members/" + member.id() + "/periods/" + memberPeriod,
        administrator, null));
    Long memberBoundary = jdbc.queryForObject(
        "select first_visible_sequence from group_candidate_membership_periods where id=?", Long.class, memberPeriod);
    assertEquals(409, lifecycle(HttpMethod.POST, group, "/membership-periods/" + ownerPeriod + "/leave",
        owner, null));
    assertEquals(409, lifecycle(HttpMethod.DELETE, group, "/members/" + owner.id() + "/periods/" + ownerPeriod,
        owner, null));
    assertEquals(403, lifecycle(HttpMethod.PUT, group, "/ownership/" + UUID.randomUUID(),
        member, Map.of("targetUserId", owner.id(), "targetPeriodId", ownerPeriod)));
    var transfer = Map.of("targetUserId", member.id(), "targetPeriodId", memberPeriod);
    String operation = "/ownership/" + UUID.randomUUID();
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = workers.submit(() -> { start.await(); return lifecycle(HttpMethod.PUT, group, operation, owner, transfer); });
      var second = workers.submit(() -> { start.await(); return lifecycle(HttpMethod.PUT, group, operation, owner, transfer); });
      start.countDown();
      assertEquals(204, first.get(10, TimeUnit.SECONDS));
      assertEquals(204, second.get(10, TimeUnit.SECONDS));
    }
    assertEquals(member.id(), jdbc.queryForObject("""
        select user_id from conversation_members where conversation_id=? and role='OWNER' and status='ACTIVE'
        """, UUID.class, group));
    assertEquals(1, jdbc.queryForObject("select count(*) from group_candidate_owner_transfers where conversation_id=?",
        Integer.class, group));
    assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("""
        update conversation_members set role='MEMBER' where conversation_id=? and user_id=?
        """, group, member.id()));
    assertEquals("OWNER", jdbc.queryForObject("select role from conversation_members where conversation_id=? and user_id=?",
        String.class, group, member.id()));
    assertEquals(memberPeriod, period(group, member));
    assertEquals(memberBoundary, jdbc.queryForObject(
        "select first_visible_sequence from group_candidate_membership_periods where id=?", Long.class, memberPeriod));
    String adminPath = "/members/" + administrator.id() + "/periods/" + adminPeriod;
    assertEquals(404, lifecycle(HttpMethod.DELETE, group, adminPath, other, null));
    assertEquals(403, lifecycle(HttpMethod.DELETE, group, adminPath, owner, null));
    assertEquals(204, lifecycle(HttpMethod.DELETE, group, adminPath, member, null));
    assertEquals("REMOVED", jdbc.queryForObject(
        "select end_reason from group_candidate_membership_periods where id=?", String.class, adminPeriod));
    try (var peer = new Peer(owner); var sender = new Peer(member)) {
      assertEquals(201, subscribe(owner, peer.generation, group).getStatusCode().value());
      String path = "/members/" + owner.id() + "/periods/" + ownerPeriod;
      assertEquals(404, lifecycle(HttpMethod.DELETE, group, path, other, null));
      assertEquals(204, lifecycle(HttpMethod.DELETE, group, path, member, null));
      assertEquals(204, lifecycle(HttpMethod.DELETE, group, path, member, null));
      assertEquals("REMOVED", jdbc.queryForObject(
          "select end_reason from group_candidate_membership_periods where id=?", String.class, ownerPeriod));
      sender.send(group, UUID.randomUUID(), "After removal");
      sender.next("group.message.ack");
      assertNoFrame(peer);
    }
  }

  @Test
  void samePeriodConcurrentLeaveIsIdempotent() throws Exception {
    Actor owner = actor(), member = actor();
    UUID group = group(owner, member);
    UUID period = period(group, member);
    String path = "/membership-periods/" + period + "/leave";
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = workers.submit(() -> { start.await(); return lifecycle(HttpMethod.POST, group, path, member, null); });
      var second = workers.submit(() -> { start.await(); return lifecycle(HttpMethod.POST, group, path, member, null); });
      start.countDown();
      assertEquals(204, first.get(10, TimeUnit.SECONDS));
      assertEquals(204, second.get(10, TimeUnit.SECONDS));
    }
    assertEquals("LEFT", jdbc.queryForObject(
        "select end_reason from group_candidate_membership_periods where id=?", String.class, period));
    assertEquals(0, jdbc.queryForObject("""
        select count(*) from group_candidate_membership_periods
        where conversation_id=? and user_id=? and ended_at is null
        """, Integer.class, group, member.id()));
  }

  @Test
  void competingTransfersToDifferentTargetsCommitOnlyOneOwnerAndRejectAdminRemoval() throws Exception {
    Actor owner = actor(), member = actor(), admin = actor();
    UUID group = group(owner, member);
    addMember(group, admin, "ADMIN");
    UUID memberPeriod = period(group, member), adminPeriod = period(group, admin);
    assertEquals(403, lifecycle(HttpMethod.DELETE, group,
        "/members/" + member.id() + "/periods/" + memberPeriod, admin, null));
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = workers.submit(() -> {
        start.await();
        return lifecycle(HttpMethod.PUT, group, "/ownership/" + UUID.randomUUID(), owner,
            Map.of("targetUserId", member.id(), "targetPeriodId", memberPeriod));
      });
      var second = workers.submit(() -> {
        start.await();
        return lifecycle(HttpMethod.PUT, group, "/ownership/" + UUID.randomUUID(), owner,
            Map.of("targetUserId", admin.id(), "targetPeriodId", adminPeriod));
      });
      start.countDown();
      var outcomes = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
      assertTrue(outcomes.containsAll(List.of(204, 403)), outcomes.toString());
    }
    UUID winner = jdbc.queryForObject("""
        select user_id from conversation_members where conversation_id=? and role='OWNER' and status='ACTIVE'
        """, UUID.class, group);
    assertTrue(List.of(member.id(), admin.id()).contains(winner));
    assertEquals(winner, jdbc.queryForObject(
        "select target_id from group_candidate_owner_transfers where conversation_id=?", UUID.class, group));
    assertEquals("MEMBER", jdbc.queryForObject("select role from conversation_members where conversation_id=? and user_id=?",
        String.class, group, owner.id()));
  }

  private UUID period(UUID group, Actor actor) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(actor.bearer());
    var response = http.exchange("/api/v1/groups/" + group + "/members/" + actor.id() + "/current-period",
        HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    assertEquals(200, response.getStatusCode().value());
    return UUID.fromString(response.getBody().required("periodId").asText());
  }

  @Autowired com.nexa.chat.backend.security.TransactionSessionFence inboxSessions;
  @Autowired com.nexa.chat.backend.groups.GroupMessageMembershipFence inboxFence;

  private InboxHost inbox() throws Exception {
    return new InboxHost(jdbc, manager, inboxSessions, inboxFence, java.time.Clock.systemUTC(),
        javax.crypto.KeyGenerator.getInstance("HmacSHA256").generateKey(), java.time.Duration.ofMinutes(1));
  }

  @Test
  void inboxDiscoversNewestRoomBeyondFirstThousandAndTwentyFourIds() throws Exception {
    Actor owner = actor();
    var auth = new JwtAuthenticationToken(decoder.decode(owner.bearer()), List.of());
    var prefix = UUID.randomUUID().toString().substring(0, 24);
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      assertEquals(1025, jdbc.update("""
          insert into conversations(id,type,title,created_at,updated_at)
          select cast(? || lpad(i::text,12,'0') as uuid),'GROUP','Room '||i,
                 now() - (1025-i)*interval '1 second', now() from generate_series(1,1025) i
          """, prefix));
      assertEquals(1025, jdbc.update("""
          insert into conversation_members(id,conversation_id,user_id,role,status,joined_at)
          select gen_random_uuid(),id,?,'OWNER','ACTIVE',now() from conversations where left(id::text,24)=?
          """, owner.id(), prefix));
    });
    var page = inbox().page(auth, InboxPages.Filter.ALL, 1, null);
    assertEquals("Room 1025", page.items().getFirst().title());
    assertNotNull(page.next());
  }

  @Test
  void staleLeaveAndRemovalCannotRetireConcurrentInvitationAcceptance() throws Exception {
    Actor owner = actor(), member = actor();
    jdbc.update("""
        insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
        values (?,true),(?,true)
        """, owner.id(), member.id());
    UUID friendship = UUID.randomUUID();
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests", owner,
        Map.of("recipientId", member.id(), "operationId", friendship)).getStatusCode().value());
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests/" + friendship + "/accept",
        member, null).getStatusCode().value());
    UUID group = group(owner, member);
    var host = inbox();
    var auth = new JwtAuthenticationToken(decoder.decode(member.bearer()), List.of());
    for (boolean voluntary : List.of(true, false)) {
      operations.send(owner.caller(), group, period(group, owner), UUID.randomUUID(), "prior period");
      assertEquals("prior period", host.page(auth, InboxPages.Filter.GROUP, 1, null)
          .items().getFirst().preview().excerpt());
      UUID old = period(group, member);
      String path = voluntary ? "/membership-periods/" + old + "/leave"
          : "/members/" + member.id() + "/periods/" + old;
      HttpMethod method = voluntary ? HttpMethod.POST : HttpMethod.DELETE;
      Actor retireBy = voluntary ? member : owner;
      assertEquals(204, lifecycle(method, group, path, retireBy, null));
      assertTrue(host.page(auth, InboxPages.Filter.GROUP, 1, null).items().isEmpty());
      var invited = request(HttpMethod.POST, "/api/v1/groups/" + group + "/invitations",
          owner, Map.of("inviteeUserIds", List.of(member.id())));
      assertEquals(200, invited.getStatusCode().value());
      String accept = "/api/v1/group-invitations/" + invited.getBody().get(0).required("id").asText() + "/accept";
      var start = new CountDownLatch(1);
      try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
        var stale = workers.submit(() -> { start.await(); return lifecycle(method, group, path, retireBy, null); });
        var fresh = workers.submit(() -> {
          start.await();
          return request(HttpMethod.POST, accept, member, null).getStatusCode().value();
        });
        start.countDown();
        assertEquals(200, fresh.get(10, TimeUnit.SECONDS));
        assertTrue(List.of(204, 404).contains(stale.get(10, TimeUnit.SECONDS)));
      }
      assertNull(host.page(auth, InboxPages.Filter.GROUP, 1, null).items().getFirst().preview());
      assertNotEquals(old, period(group, member));
      assertEquals(404, lifecycle(method, group, path, retireBy, null));
      assertEquals(voluntary ? "LEFT" : "REMOVED", jdbc.queryForObject(
          "select end_reason from group_candidate_membership_periods where id=?", String.class, old));
      assertEquals(1, jdbc.queryForObject("""
          select count(*) from group_candidate_membership_periods
          where conversation_id=? and user_id=? and ended_at is null
          """, Integer.class, group, member.id()));
    }
  }

  private ResponseEntity<JsonNode> request(HttpMethod method, String path, Actor actor, Object payload) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(actor.bearer());
    return http.exchange(path, method, new HttpEntity<>(payload, headers), JsonNode.class);
  }

  private int lifecycle(HttpMethod method, UUID group, String path, Actor actor, Object payload) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(actor.bearer());
    return http.exchange("/api/v1/groups/" + group + path, method, new HttpEntity<>(payload, headers),
        Void.class).getStatusCode().value();
  }

  @Test
  void legacyHistoryOpensProspectivelyAndFreshWssSendAndLiveStillWork() throws Exception {
    UUID group = GroupCandidateOperationsPostgresTest.LEGACY_GROUP;
    Actor legacy = loginActor(GroupCandidateOperationsPostgresTest.LEGACY_OWNER);
    Actor member = actor(), outsider = actor(), removed = actor();
    addMember(group, member, "MEMBER");
    addMember(group, removed, "MEMBER");
    UUID removedPeriod = period(group, removed);
    jdbc.update("""
        insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
        values (?,true),(?,true)
        """, legacy.id(), outsider.id());
    UUID friendship = UUID.randomUUID();
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests", legacy,
        Map.of("recipientId", outsider.id(), "operationId", friendship)).getStatusCode().value());
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests/" + friendship + "/accept",
        outsider, null).getStatusCode().value());
    var invited = request(HttpMethod.POST, "/api/v1/groups/" + group + "/invitations",
        legacy, Map.of("inviteeUserIds", List.of(outsider.id())));
    assertEquals(200, invited.getStatusCode().value());
    String accept = "/api/v1/group-invitations/" + invited.getBody().get(0).required("id").asText() + "/accept";
    String history = "/api/v1/groups/" + group + "/messages";
    var denied = request(HttpMethod.GET, history, legacy, null);
    assertEquals(409, denied.getStatusCode().value());
    assertEquals("HISTORY_UNAVAILABLE", denied.getBody().required("code").asText());
    assertEquals(404, request(HttpMethod.GET, history, outsider, null).getStatusCode().value());
    assertNull(jdbc.queryForObject("""
        select first_visible_sequence from group_candidate_membership_periods
        where conversation_id=? and user_id=? and ended_at is null
        """, Long.class, group, legacy.id()));
    try (var left = new Peer(legacy); var right = new Peer(member)) {
      right.send(group, UUID.randomUUID(), "Before prospective cutoff");
      assertEquals("1", right.next("group.message.ack").at("/payload/serverSequence").asText());
      try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
        var cutoff = new java.util.concurrent.atomic.AtomicReference<
            java.util.concurrent.Future<ResponseEntity<JsonNode>>>();
        var pending = new TransactionTemplate(manager).execute(status -> {
          jdbc.queryForObject("select last_sequence from group_candidate_streams where conversation_id=? for update",
              Long.class, group);
          int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
          cutoff.set(workers.submit(() -> subscribe(legacy, left.generation, group)));
          awaitCutoffWaiters(holder, 1);
          var historyRead = workers.submit(() -> request(HttpMethod.GET, history, legacy, null).getStatusCode().value());
          var acceptance = workers.submit(() -> request(HttpMethod.POST, accept, outsider, null).getStatusCode().value());
          var removal = workers.submit(() -> lifecycle(HttpMethod.DELETE, group,
              "/members/" + removed.id() + "/periods/" + removedPeriod, legacy, null));
          awaitCutoffWaiters(holder, 4);
          return List.of(historyRead, acceptance, removal);
        });
        assertEquals(201, cutoff.get().get(8, TimeUnit.SECONDS).getStatusCode().value());
        assertEquals(200, pending.get(0).get(8, TimeUnit.SECONDS));
        assertEquals(200, pending.get(1).get(8, TimeUnit.SECONDS));
        assertEquals(204, pending.get(2).get(8, TimeUnit.SECONDS));
      }
      assertEquals(404, request(HttpMethod.GET, history, removed, null).getStatusCode().value());
      assertTrue(request(HttpMethod.GET, history, outsider, null).getBody().required("items").isEmpty());
      assertEquals(201, subscribe(member, right.generation, group).getStatusCode().value());
      assertEquals(2L, jdbc.queryForObject("""
          select first_visible_sequence from group_candidate_membership_periods where id=?
          """, Long.class, period(group, legacy)));
      assertTrue(request(HttpMethod.GET, history, legacy, null).getBody().required("items").isEmpty());
      UUID op = UUID.randomUUID();
      left.send(group, op, "Current legacy send");
      var ack = left.next("group.message.ack").required("payload");
      var live = right.next("group.message.live").required("payload");
      assertEquals(ack.required("messageId"), live.required("messageId"));
      left.send(group, op, "Current legacy send");
      assertEquals(ack, left.next("group.message.ack").required("payload"));
      assertNoFrame(right);
      right.send(group, UUID.randomUUID(), "Current reply");
      var reply = right.next("group.message.ack").required("payload");
      assertEquals(reply.required("messageId"), left.next("group.message.live").required("payload").required("messageId"));
      assertEquals(3, count(group));
      assertEquals("3", jdbc.queryForObject(
          "select last_sequence::text from group_candidate_streams where conversation_id=?", String.class, group));
    }
    var page = request(HttpMethod.GET, history + "?limit=1", member, null);
    assertEquals(200, page.getStatusCode().value());
    assertEquals("3", page.getBody().required("items").get(0).required("serverSequence").asText());
    String cursor = page.getBody().required("nextCursor").asText();
    var older = request(HttpMethod.GET, history + "?limit=1&cursor=" + cursor, member, null);
    assertEquals("2", older.getBody().required("items").get(0).required("serverSequence").asText());
    assertFalse(older.getBody().required("nextCursor").isNull());
    assertEquals(400, request(HttpMethod.GET, history + "?limit=1&cursor=" + cursor, legacy, null)
        .getStatusCode().value(), "A cursor issued to another actor remains invalid");
    var legacyItems = request(HttpMethod.GET, history, legacy, null).getBody().required("items");
    assertEquals(2, legacyItems.size());
    assertEquals("3", legacyItems.get(0).required("serverSequence").asText());
    assertEquals("2", legacyItems.get(1).required("serverSequence").asText());
    jdbc.update("""
        update group_candidate_membership_periods set visibility_revision=visibility_revision+1
        where conversation_id=? and user_id=? and ended_at is null
        """, group, member.id());
    var stale = request(HttpMethod.GET, history + "?limit=1&cursor=" + cursor, member, null);
    assertEquals(400, stale.getStatusCode().value());
    assertEquals("INVALID_CURSOR", stale.getBody().required("code").asText());
    jdbc.execute("alter table group_candidate_streams rename to g14_test_stream_outage");
    try {
      var outage = request(HttpMethod.GET, history, member, null);
      assertEquals(503, outage.getStatusCode().value());
      assertEquals("AUTHORITY_UNAVAILABLE", outage.getBody().required("code").asText());
      assertFalse(outage.getBody().has("items"));
    } finally {
      jdbc.execute("alter table g14_test_stream_outage rename to group_candidate_streams");
    }
    assertEquals(200, request(HttpMethod.GET, history, member, null).getStatusCode().value());
  }

  private void awaitCutoffWaiters(int holder, int expected) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    int waiting;
    do {
      waiting = jdbc.queryForObject("""
          with recursive blocked(pid) as (
            select ?::integer
            union
            select a.pid from pg_stat_activity a join blocked b on b.pid=any(pg_blocking_pids(a.pid))
          )
          select count(*)-1 from blocked
          """, Integer.class, holder);
      if (waiting >= expected) return;
      java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
    } while (System.nanoTime() < deadline);
    fail("Expected " + expected + " PostgreSQL cutoff waiters, observed " + waiting);
  }

  @Test
  void lateFanoutBeforeSubscriptionWatermarkCannotRetireFreshSubscription() throws Exception {
    Actor owner = actor(), member = actor();
    UUID group = group(owner, member);
    try (var sender = new Peer(owner); var recipient = new Peer(member)) {
      var gate = barrier.arm(DirectWebSocketGateway.Stage.COMMITTED, group, owner.id());
      try {
        sender.send(group, UUID.randomUUID(), "Committed before subscribe");
        assertTrue(gate.reached().await(8, TimeUnit.SECONDS));
        assertEquals(1, count(group));
        assertEquals(201, subscribe(member, recipient.generation, group).getStatusCode().value());
      } finally {
        gate.release().countDown();
      }
      sender.next("group.message.ack");
      assertNoFrame(recipient);
      sender.send(group, UUID.randomUUID(), "Committed after subscribe");
      var ack = sender.next("group.message.ack").required("payload");
      var live = recipient.next("group.message.live").required("payload");
      assertEquals(ack.required("messageId"), live.required("messageId"));
      assertEquals("2", live.required("serverSequence").asText());
      assertEquals(2, count(group));
    }
  }

  @Test
  void committedAckLiveExactReplayReconnectAndOutsiderIsolation() throws Exception {
    Actor a = actor(), b = actor(), c = actor(); UUID group = group(a, b), key = UUID.randomUUID();
    try (var left = new Peer(a); var right = new Peer(b); var outsider = new Peer(c)) {
      assertEquals(201, subscribe(b, right.generation, group).getStatusCode().value());
      assertEquals(404, subscribe(c, outsider.generation, group).getStatusCode().value());
      left.send(group, key, "GROUP over shared WSS");
      var ack = left.next("group.message.ack"); var live = right.next("group.message.live");
      assertTrue(ack.at("/payload/persisted").asBoolean());
      assertEquals(key.toString(), ack.at("/payload/clientMessageId").asText());
      assertEquals(ack.at("/payload/messageId"), live.at("/payload/messageId"));
      assertEquals("1", ack.at("/payload/serverSequence").asText());
      assertEquals("GROUP over shared WSS", live.at("/payload/body").asText());
      assertEquals(1, count(group)); assertNoFrame(outsider);
      left.send(group, key, "GROUP over shared WSS");
      assertEquals(ack.at("/payload/messageId"), left.next("group.message.ack").at("/payload/messageId"));
      assertNoFrame(right); assertEquals(1, count(group));
      try (var reconnected = new Peer(b)) {
        assertNotEquals(right.generation, reconnected.generation);
        assertEquals(1000, right.closed.get(8, TimeUnit.SECONDS));
        assertEquals(404, subscribe(b, right.generation, group).getStatusCode().value());
        assertEquals(201, subscribe(b, reconnected.generation, group).getStatusCode().value());
        assertEquals(1, operations.history(b.caller(), group, 100, null).items().size());
        left.send(group, UUID.randomUUID(), "After reconnect"); left.next("group.message.ack");
        var next = reconnected.next("group.message.live");
        assertEquals("2", next.at("/payload/serverSequence").asText());
        assertEquals(reconnected.generation, next.required("connectionGeneration").asText());
      }
    }
  }

  @Test
  void sharedSubscriptionConcealsNonmembershipWithoutConsumingCapacity() throws Exception {
    Actor owner = actor(), member = actor(), outsider = actor();
    UUID hidden = group(owner, member);
    UUID firstAuthorized = group(outsider, owner);
    UUID secondAuthorized = group(outsider, member);
    try (var sender = new Peer(owner); var peer = new Peer(outsider)) {
      var hiddenResponse = subscribe(outsider, peer.generation, hidden);
      var missingResponse = subscribe(outsider, peer.generation, UUID.randomUUID());
      assertEquals(404, hiddenResponse.getStatusCode().value());
      assertEquals(404, missingResponse.getStatusCode().value());
      assertEquals("no-store", hiddenResponse.getHeaders().getCacheControl());
      assertEquals("no-store", missingResponse.getHeaders().getCacheControl());

      var hiddenBody = assertInstanceOf(com.fasterxml.jackson.databind.node.ObjectNode.class,
          hiddenResponse.getBody());
      var missingBody = assertInstanceOf(com.fasterxml.jackson.databind.node.ObjectNode.class,
          missingResponse.getBody());
      UUID.fromString(hiddenBody.required("requestId").asText());
      UUID.fromString(missingBody.required("requestId").asText());
      var concealed = hiddenBody.deepCopy();
      var absent = missingBody.deepCopy();
      concealed.remove("requestId");
      absent.remove("requestId");
      assertEquals("NOT_FOUND", concealed.required("code").asText());
      assertEquals(absent, concealed);

      assertEquals(201, subscribe(outsider, peer.generation, firstAuthorized).getStatusCode().value());
      assertEquals(201, subscribe(outsider, peer.generation, secondAuthorized).getStatusCode().value());
      sender.send(hidden, UUID.randomUUID(), "Hidden GROUP witness");
      sender.next("group.message.ack");
      assertNoFrame(peer);
    }
  }

  @Test
  void membershipRetirementBeforeEnqueuePreventsProtectedLive() throws Exception {
    checkRetirement(DirectWebSocketGateway.Stage.BEFORE_ENQUEUE);
  }

  @Test
  void membershipRetirementBeforeDispatchDropsAlreadyQueuedLive() throws Exception {
    checkRetirement(DirectWebSocketGateway.Stage.BEFORE_DELIVERY);
  }

  @Test
  void voluntaryLeaveBeforeDispatchDropsAlreadyQueuedLive() throws Exception {
    checkRetirement(DirectWebSocketGateway.Stage.BEFORE_DELIVERY,true);
  }

  private void checkRetirement(DirectWebSocketGateway.Stage stage) throws Exception {
    checkRetirement(stage,false);
  }

  private void checkRetirement(DirectWebSocketGateway.Stage stage,boolean leave) throws Exception {
    Actor a = actor(), b = actor(); UUID group = group(a, b);
    UUID period = period(group, b);
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, group).getStatusCode().value());
      var gate = barrier.arm(stage, group, b.id());
      try {
        left.send(group, UUID.randomUUID(), "Must remain concealed after retirement");
        left.next("group.message.ack"); assertTrue(gate.reached().await(8, TimeUnit.SECONDS));
        if (leave) {
          assertEquals(204,lifecycle(HttpMethod.POST,group,"/membership-periods/"+period+"/leave",b,null));
          assertEquals("LEFT",jdbc.queryForObject(
              "select end_reason from group_candidate_membership_periods where id=?",String.class,period));
        } else {
          assertEquals(204, lifecycle(HttpMethod.DELETE, group, "/members/" + b.id() + "/periods/" + period,
              a, null));
          assertEquals("REMOVED", jdbc.queryForObject(
              "select end_reason from group_candidate_membership_periods where id=?", String.class, period));
        }
        gate.release().countDown();
        assertTrue(gate.finished().await(8, TimeUnit.SECONDS)); assertNoFrame(right);
        assertEquals(404, subscribe(b, right.generation, group).getStatusCode().value());
        assertEquals(1, count(group));
      } finally { gate.release().countDown(); }
    }
  }

  @Test
  void groupPeopleDirectoryConcealsIneligibleBlockedAndRevokedResults() {
    Actor owner = actor(), candidate = actor();
    String phone = jdbc.queryForObject("select phone_e164 from nexa_auth_candidate.accounts where user_id=?",
        String.class, candidate.id());
    String search = "/api/v1/groups/people/search", friends = "/api/v1/groups/people/friends";
    var query = Map.of("phoneE164", phone);
    var absent = request(HttpMethod.POST, search, owner, Map.of("phoneE164", "+12025550699"));
    assertEquals(404, absent.getStatusCode().value());
    jdbc.update("insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable) values (?,true)",
        candidate.id());
    assertEquals(404, request(HttpMethod.POST, search, owner, query).getStatusCode().value());
    UUID operation = UUID.randomUUID();
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests", owner,
        Map.of("recipientId", candidate.id(), "operationId", operation)).getStatusCode().value());
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests/" + operation + "/accept",
        candidate, null).getStatusCode().value());
    var admitted = request(HttpMethod.POST, search, owner, query);
    assertEquals(200, admitted.getStatusCode().value());
    assertEquals(candidate.id().toString(), admitted.getBody().at("/items/0/id").asText());
    assertFalse(admitted.getBody().toString().contains(phone));
    assertEquals(candidate.id().toString(), request(HttpMethod.GET, friends, owner, null).getBody().at("/items/0/id").asText());
    var pair = DirectMessagingService.AccountPair.of(owner.id(), candidate.id());
    for (UUID blocker : List.of(owner.id(), candidate.id())) {
      relationships.block(pair, blocker);
      var denied = request(HttpMethod.POST, search, owner, query);
      assertEquals(404, denied.getStatusCode().value());
      assertEquals(absent.getBody().required("code"), denied.getBody().required("code"));
      assertEquals("no-store", denied.getHeaders().getCacheControl());
      assertTrue(request(HttpMethod.GET, friends, owner, null).getBody().required("items").isEmpty());
      relationships.unblock(pair, blocker);
    }
    assertEquals(204, http.postForEntity("/api/v1/auth/logout", Map.of("refreshToken", owner.refresh()),
        Void.class).getStatusCode().value());
    assertEquals(401, request(HttpMethod.POST, search, owner, query).getStatusCode().value());
  }

  @Test
  void idleSweepReleasesRetiredGroupSubscriptionWithoutClosingSocket() throws Exception {
    Actor owner = actor(), member = actor();
    UUID retired = group(owner, member), unaffected = group(owner, member), replacement = group(owner, member);
    try (var recipient = new Peer(member); var sender = new Peer(owner)) {
      assertEquals(201, subscribe(member, recipient.generation, retired).getStatusCode().value());
      assertEquals(201, subscribe(member, recipient.generation, unaffected).getStatusCode().value());
      assertEquals(503, subscribe(member, recipient.generation, replacement).getStatusCode().value());
      assertEquals(204, lifecycle(HttpMethod.DELETE, retired,
          "/members/" + member.id() + "/periods/" + period(retired, member), owner, null));
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
      int status;
      do {
        status = subscribe(member, recipient.generation, replacement).getStatusCode().value();
        if (status == 503) java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
      } while (status == 503 && System.nanoTime() < deadline);
      assertEquals(201, status);
      assertEquals(404, subscribe(member, recipient.generation, retired).getStatusCode().value());
      sender.send(unaffected, UUID.randomUUID(), "Unrelated subscription survived");
      sender.next("group.message.ack");
      assertEquals(unaffected.toString(), recipient.next("group.message.live").required("conversationId").asText());
    }
  }

  @Test
  void restSendRequiresCurrentPeriodAndPublishesLiveOnlyForCreatedOperation() throws Exception {
    Actor owner = actor(), member = actor(), outsider = actor();
    UUID group = group(owner, member), ownerPeriod = period(group, owner), key = UUID.randomUUID();
    String messages = "/api/v1/groups/" + group + "/messages";
    var payload = Map.of("membershipPeriodId", ownerPeriod, "clientMessageId", key,
        "messageType", "TEXT", "body", "Committed over HTTP");
    try (var recipient = new Peer(member)) {
      assertEquals(201, subscribe(member, recipient.generation, group).getStatusCode().value());
      assertEquals(404, request(HttpMethod.POST, messages, outsider, payload).getStatusCode().value());
      var unsupported = new java.util.HashMap<String, Object>(payload);
      unsupported.put("attachmentIds", List.of(UUID.randomUUID()));
      var rejected = request(HttpMethod.POST, messages, owner, unsupported);
      assertEquals(400, rejected.getStatusCode().value());
      assertEquals("INVALID_REQUEST", rejected.getBody().required("code").asText());
      assertEquals("no-store", rejected.getHeaders().getCacheControl());
      var jsonHeaders = new HttpHeaders();
      jsonHeaders.setBearerAuth(owner.bearer());
      jsonHeaders.setContentType(MediaType.APPLICATION_JSON);
      String valid = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(payload);
      for (String ambiguous : List.of(
          "{\"messageType\":\"IMAGE\"," + valid.substring(1), valid + " {}")) {
        var invalid = http.exchange(messages, HttpMethod.POST,
            new HttpEntity<>(ambiguous, jsonHeaders), JsonNode.class);
        assertEquals(400, invalid.getStatusCode().value());
        assertEquals("INVALID_REQUEST", invalid.getBody().required("code").asText());
        assertEquals("no-store", invalid.getHeaders().getCacheControl());
      }
      assertEquals(0, count(group));
      var created = request(HttpMethod.POST, messages, owner, payload);
      assertEquals(201, created.getStatusCode().value());
      assertEquals("no-store", created.getHeaders().getCacheControl());
      assertTrue(created.getBody().required("persisted").asBoolean());
      assertEquals(created.getBody().required("messageId"),
          recipient.next("group.message.live").at("/payload/messageId"));
      var replay = request(HttpMethod.POST, messages, owner, payload);
      assertEquals(200, replay.getStatusCode().value());
      assertEquals(created.getBody(), replay.getBody());
      assertNoFrame(recipient);
      assertEquals(409, request(HttpMethod.POST, messages, owner,
          Map.of("membershipPeriodId", ownerPeriod, "clientMessageId", key,
              "messageType", "TEXT", "body", "Changed")).getStatusCode().value());
      assertEquals(404, request(HttpMethod.POST, messages, owner,
          Map.of("membershipPeriodId", UUID.randomUUID(), "clientMessageId", UUID.randomUUID(),
              "messageType", "TEXT", "body", "Stale operation")).getStatusCode().value());
      assertEquals(1, count(group));
      assertEquals(created.getBody().required("messageId"),
          request(HttpMethod.GET, messages, member, null).getBody().at("/items/0/messageId"));
    }
  }

  @Test
  void removedMemberCannotReuseQueuedLiveOrHistoryCursorAfterHttpRejoin() throws Exception {
    Actor owner = actor(), member = actor();
    jdbc.update("""
        insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
        values (?,true),(?,true)
        """, owner.id(), member.id());
    UUID friendship = UUID.randomUUID();
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests", owner,
        Map.of("recipientId", member.id(), "operationId", friendship)).getStatusCode().value());
    assertEquals(200, request(HttpMethod.POST, "/api/v1/contacts/friend-requests/" + friendship + "/accept",
        member, null).getStatusCode().value());
    UUID group = group(owner, member), old = period(group, member);
    String history = "/api/v1/groups/" + group + "/messages";
    String authority = "/api/v1/groups/" + group + "/membership-authority";
    var before = request(HttpMethod.GET, authority, member, null);
    assertEquals(200, before.getStatusCode().value());
    assertEquals("no-store", before.getHeaders().getCacheControl());
    assertEquals(member.id().toString(), before.getBody().required("accountId").asText());
    assertEquals(group.toString(), before.getBody().required("conversationId").asText());
    assertEquals(old.toString(), before.getBody().required("membershipPeriodId").asText());
    assertEquals(old.toString(), before.getBody().required("membershipGeneration").asText());
    assertEquals(member.caller().sessionId().toString(), before.getBody().required("sessionId").asText());
    assertEquals("MEMBER",before.getBody().required("role").asText());
    assertEquals("ACTIVE",before.getBody().required("status").asText());
    assertTrue(before.getBody().required("historyAvailable").asBoolean());
    assertEquals(404, request(HttpMethod.GET, authority, actor(), null).getStatusCode().value());
    try (var sender = new Peer(owner); var recipient = new Peer(member)) {
      var originalBinding = subscribe(member, recipient.generation, group);
      assertEquals(201, originalBinding.getStatusCode().value());
      String oldSubscription = originalBinding.getBody().required("subscriptionId").asText();
      for (String body : List.of("First old-period message", "Second old-period message")) {
        sender.send(group, UUID.randomUUID(), body);
        sender.next("group.message.ack");
        recipient.next("group.message.live");
      }
      var firstPage = request(HttpMethod.GET, history + "?limit=1", member, null);
      assertEquals(200, firstPage.getStatusCode().value());
      String oldCursor = firstPage.getBody().required("nextCursor").asText();
      assertFalse(oldCursor.isBlank());
      var gate = barrier.arm(DirectWebSocketGateway.Stage.BEFORE_DELIVERY, group, member.id());
      try {
        sender.send(group, UUID.randomUUID(), "Queued in retired period");
        sender.next("group.message.ack");
        assertTrue(gate.reached().await(8, TimeUnit.SECONDS));
        assertEquals(204, lifecycle(HttpMethod.DELETE, group,
            "/members/" + member.id() + "/periods/" + old, owner, null));
        var retired = request(HttpMethod.GET, authority, member, null);
        assertEquals(404, retired.getStatusCode().value());
        assertEquals("NOT_FOUND", retired.getBody().required("code").asText());
        assertEquals("no-store", retired.getHeaders().getCacheControl());
        var revoked = subscribe(member, recipient.generation, group);
        assertEquals(404, revoked.getStatusCode().value());
        assertEquals("NOT_FOUND", revoked.getBody().required("code").asText());
        assertEquals("no-store", revoked.getHeaders().getCacheControl());
        var invited = request(HttpMethod.POST, "/api/v1/groups/" + group + "/invitations",
            owner, Map.of("inviteeUserIds", List.of(member.id())));
        assertEquals(200, invited.getStatusCode().value());
        String accept = "/api/v1/group-invitations/" + invited.getBody().get(0).required("id").asText() + "/accept";
        assertEquals(200, request(HttpMethod.POST, accept, member, null).getStatusCode().value());
        assertNotEquals(old, period(group, member));
        var freshAuthority = request(HttpMethod.GET, authority, member, null);
        assertEquals(200, freshAuthority.getStatusCode().value());
        assertEquals(period(group, member).toString(),
            freshAuthority.getBody().required("membershipPeriodId").asText());
        assertEquals("4", freshAuthority.getBody().required("firstVisibleSequence").asText());
        assertEquals("REMOVED", jdbc.queryForObject(
            "select end_reason from group_candidate_membership_periods where id=?", String.class, old));
        var stale = request(HttpMethod.GET, history + "?limit=1&cursor=" + oldCursor, member, null);
        assertEquals(400, stale.getStatusCode().value());
        assertEquals("INVALID_CURSOR", stale.getBody().required("code").asText());
      } finally {
        gate.release().countDown();
      }
      assertTrue(gate.finished().await(8, TimeUnit.SECONDS));
      assertNoFrame(recipient);
      var queuedSend = request(HttpMethod.POST, history, member,
          Map.of("membershipPeriodId", old, "clientMessageId", UUID.randomUUID(),
              "messageType", "TEXT", "body", "Unpersisted operation from the retired period"));
      assertEquals(404, queuedSend.getStatusCode().value());
      assertEquals("NOT_FOUND", queuedSend.getBody().required("code").asText());
      assertEquals(3, count(group));
      try (var reconnected = new Peer(member)) {
        assertNotEquals(recipient.generation, reconnected.generation);
        assertEquals(404, subscribe(member, recipient.generation, group).getStatusCode().value());
        var freshBinding = subscribe(member, reconnected.generation, group);
        assertEquals(201, freshBinding.getStatusCode().value());
        String freshSubscription = freshBinding.getBody().required("subscriptionId").asText();
        sender.send(group, UUID.randomUUID(), "Current period message");
        var ack = sender.next("group.message.ack");
        assertEquals(ack.at("/payload/messageId"), reconnected.next("group.message.live").at("/payload/messageId"));
        var historyAfterRejoin = request(HttpMethod.GET, history, member, null);
        assertEquals(200, historyAfterRejoin.getStatusCode().value());
        var items = historyAfterRejoin.getBody().required("items");
        assertEquals(1, items.size());
        assertEquals(ack.at("/payload/messageId"), items.get(0).required("messageId"));
        assertEquals(4, count(group));
        UUID currentPeriod = period(group, member), key = UUID.randomUUID();
        reconnected.sendBound(group, oldSubscription, currentPeriod, key);
        assertEquals("NOT_FOUND", reconnected.next("sync.error").at("/payload/code").asText());
        reconnected.sendBound(group, freshSubscription, old, key);
        assertEquals("NOT_FOUND", reconnected.next("sync.error").at("/payload/code").asText());
        assertEquals(4, count(group));
        reconnected.sendBound(group, freshSubscription, currentPeriod, key);
        var freshAck = reconnected.next("group.message.ack").required("payload");
        assertEquals("5", freshAck.required("serverSequence").asText());
        reconnected.sendBound(group, freshSubscription, currentPeriod, key);
        assertEquals(freshAck, reconnected.next("group.message.ack").required("payload"));
        assertEquals(5, count(group));
      }
    }
  }

  @Test
  void senderLogoutAfterCommitSuppressesAckAndStillDeliversToAuthorizedRecipient() throws Exception {
    Actor a = actor(), b = actor(); UUID group = group(a, b);
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, group).getStatusCode().value());
      var gate = barrier.arm(DirectWebSocketGateway.Stage.COMMITTED, group, a.id());
      try {
        left.send(group, UUID.randomUUID(), "Committed independent recipient delivery");
        assertTrue(gate.reached().await(8, TimeUnit.SECONDS)); assertEquals(1, count(group));
        assertEquals(204, http.postForEntity("/api/v1/auth/logout", Map.of("refreshToken", a.refresh()), Void.class)
            .getStatusCode().value());
        gate.release().countDown();
        assertEquals("Committed independent recipient delivery", right.next("group.message.live").at("/payload/body").asText());
        assertEquals(1008, left.closed.get(8, TimeUnit.SECONDS)); assertTrue(left.frames.isEmpty());
      } finally { gate.release().countDown(); }
    }
  }

  @Test
  void boundedQueueOverflowClosesSlowRecipientAndPreservesCommittedHistory() throws Exception {
    Actor a = actor(), b = actor(); UUID group = group(a, b);
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, group).getStatusCode().value());
      var gate = barrier.arm(DirectWebSocketGateway.Stage.BEFORE_DELIVERY, group, b.id());
      try {
        left.send(group, UUID.randomUUID(), "Held recipient"); left.next("group.message.ack");
        assertTrue(gate.reached().await(8, TimeUnit.SECONDS));
        for (int i = 0; i < 3; i++) {
          left.send(group, UUID.randomUUID(), "Queue capacity " + i); left.next("group.message.ack");
        }
        assertEquals(1013, right.closed.get(8, TimeUnit.SECONDS)); assertTrue(right.frames.isEmpty());
        assertEquals(4, count(group)); assertEquals(4, operations.history(b.caller(), group, 100, null).items().size());
      } finally { gate.release().countDown(); }
    }
  }

  @Test
  void subscriptionAdmissionAndBindingFinishBeforeConcurrentSendCanFanout() throws Exception {
    Actor a = actor(), b = actor(); UUID group = group(a, b);
    try (var left = new Peer(a); var right = new Peer(b);
         var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var gate = subscriptionBarrier.arm(group, b.id());
      var subscribe = workers.submit(() -> subscribe(b, right.generation, group));
      assertTrue(gate.reached().await(8, TimeUnit.SECONDS));
      left.send(group, UUID.randomUUID(), "No activation-window LIVE loss");
      assertTrue(awaitLockWaiter(gate.backendPid()), "Concurrent sender must wait on admission lock");
      assertNull(left.frames.poll(200, TimeUnit.MILLISECONDS));
      gate.release().countDown();
      assertEquals(201, subscribe.get(8, TimeUnit.SECONDS).getStatusCode().value());
      left.next("group.message.ack");
      assertEquals("No activation-window LIVE loss", right.next("group.message.live").at("/payload/body").asText());
      assertEquals(1, count(group));
    } finally { subscriptionBarrier.releaseAll(); }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Hooks { @Bean GroupBarrier groupBarrier() { return new GroupBarrier(); } }
  @TestConfiguration(proxyBeanMethods = false)
  static class SubscriptionHooks {
    @Bean SubscriptionBarrier subscriptionBarrier(JdbcTemplate jdbc) { return new SubscriptionBarrier(jdbc); }
  }
  static final class GroupBarrier implements DirectWebSocketGateway.GroupTestBarrier {
    record Key(DirectWebSocketGateway.Stage stage, UUID conversation, UUID actor) {}
    record Gate(CountDownLatch reached, CountDownLatch release, CountDownLatch finished) {}
    private final java.util.concurrent.ConcurrentMap<Key, Gate> pending = new java.util.concurrent.ConcurrentHashMap<>();
    Gate arm(DirectWebSocketGateway.Stage stage, UUID conversation, UUID actor) {
      var gate = new Gate(new CountDownLatch(1), new CountDownLatch(1), new CountDownLatch(1));
      assertNull(pending.putIfAbsent(new Key(stage, conversation, actor), gate)); return gate;
    }
    @Override public void reached(DirectWebSocketGateway.Stage stage, GroupCandidateOperations.Message message, UUID actor) {
      var key = new Key(stage, message.conversationId(), actor); var gate = pending.remove(key);
      if (gate == null) return;
      assertFalse(TransactionSynchronizationManager.isActualTransactionActive()); gate.reached().countDown();
      try { assertTrue(gate.release().await(10, TimeUnit.SECONDS), "GROUP WSS barrier expired"); }
      catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
      finally { gate.finished().countDown(); }
    }
  }

  @Autowired SubscriptionBarrier subscriptionBarrier;
  static final class SubscriptionBarrier implements DirectWebSocketGateway.GroupSubscriptionTestBarrier {
    record Key(UUID conversation, UUID actor) {}
    static final class Gate {
      final CountDownLatch reached = new CountDownLatch(1);
      final CountDownLatch release = new CountDownLatch(1);
      volatile int backendPid = -1;
      CountDownLatch reached() { return reached; }
      CountDownLatch release() { return release; }
      int backendPid() { return backendPid; }
    }
    private final JdbcTemplate jdbc;
    private final java.util.concurrent.ConcurrentMap<Key, Gate> pending = new java.util.concurrent.ConcurrentHashMap<>();
    SubscriptionBarrier(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    Gate arm(UUID conversation, UUID actor) {
      var gate = new Gate();
      assertNull(pending.putIfAbsent(new Key(conversation, actor), gate)); return gate;
    }
    @Override public void reserved(UUID conversation, UUID actor) {
      var key = new Key(conversation, actor); var gate = pending.get(key);
      if (gate == null) return;
      gate.backendPid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
      gate.reached().countDown();
      try { assertTrue(gate.release().await(10, TimeUnit.SECONDS), "GROUP subscription barrier expired"); }
      catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
      finally { pending.remove(key, gate); }
    }
    void releaseAll() { pending.values().forEach(gate -> gate.release().countDown()); }
  }

  @Test void retirementObserverGetsOnlyTheRetiredGeneration() throws Exception {
    Actor owner = actor(), member = actor();
    UUID group = group(owner,member), period = period(group,member);
    try (var peer = new Peer(member)) {
      var headers = new HttpHeaders();
      headers.setBearerAuth(member.bearer());
      headers.set("X-Realtime-Connection",peer.generation);
      headers.set("X-Nexa-Retirement","1");
      var sub = http.exchange("/realtime/subscriptions",HttpMethod.POST,
          new HttpEntity<>(Map.of("conversationId",group),headers),JsonNode.class);
      assertEquals(201,sub.getStatusCode().value());
      assertEquals(204,lifecycle(HttpMethod.DELETE,group,
          "/members/"+member.id()+"/periods/"+period,owner,null));
      var event = peer.next("subscription.retired");
      assertEquals(sub.getBody().required("subscriptionId"),event.required("subscriptionId"));
      assertEquals(peer.generation,event.required("connectionGeneration").asText());
      assertEquals(period.toString(),event.required("membershipPeriodId").asText());
      assertEquals("NOT_FOUND",event.required("code").asText());
      assertEquals(404,subscribe(member,peer.generation,group).getStatusCode().value());
    }
  }

  @Test void remoteIdleRetirementAndDisconnectedRecovery() throws Exception {
    Actor owner=actor(), member=actor();
    UUID group=group(owner,member), old=period(group,member);
    String path="/api/v1/groups/"+group;
    CombinedPersistentBackendPostgresTest.withRemoteNode(true,(base,child)->{
      // One current connection per session. Interrupt the old generation first.
      String stale;
      try(var interrupted=new Peer(member)) {
        stale=interrupted.generation;
        assertEquals(201,subscribe(member,stale,group).getStatusCode().value());
      }
      try(var observer=new Peer(member)) {
        var headers=new HttpHeaders();
        headers.setBearerAuth(member.bearer());
        headers.set("X-Realtime-Connection",observer.generation);
        headers.set("X-Nexa-Retirement","1");
        var sub=http.exchange("/realtime/subscriptions",HttpMethod.POST,
            new HttpEntity<>(Map.of("conversationId",group),headers),JsonNode.class);
        assertEquals(201,sub.getStatusCode().value());
        assertNotEquals(stale,observer.generation);
        var admin=new HttpHeaders();
        admin.setBearerAuth(owner.bearer());
        String deletion=base+path+"/members/"+member.id()+"/periods/"+old;
        long start=System.nanoTime();
        assertEquals(204,http.exchange(deletion,HttpMethod.DELETE,new HttpEntity<>(admin),Void.class)
            .getStatusCode().value());
        long acknowledged=System.nanoTime();
        var retired=observer.next("subscription.retired");
        long observed=System.nanoTime();
        assertEquals(sub.getBody().required("subscriptionId"),retired.required("subscriptionId"));
        assertEquals(observer.generation,retired.required("connectionGeneration").asText());
        assertEquals(old.toString(),retired.required("membershipPeriodId").asText());
        assertEquals("NOT_FOUND",retired.required("code").asText());
        assertTrue(observed-start < TimeUnit.SECONDS.toNanos(8),"H06 disposable observation budget");
        System.out.printf("H06 GROUP writer=%d observer=%d interval-ms=2000 request-to-observation-ms=%d after-204-ms=%d%n",
            child.pid(),ProcessHandle.current().pid(),TimeUnit.NANOSECONDS.toMillis(observed-start),
            TimeUnit.NANOSECONDS.toMillis(observed-acknowledged));
        assertEquals(204,http.exchange(deletion,HttpMethod.DELETE,new HttpEntity<>(admin),Void.class)
            .getStatusCode().value());
        var refresh=request(HttpMethod.GET,path+"/membership-authority",member,null);
        assertEquals(404,refresh.getStatusCode().value());
        assertEquals("NOT_FOUND",refresh.getBody().required("code").asText());
        try(var reconnect=new Peer(member)) {
          assertNotEquals(stale,reconnect.generation);
          assertEquals(404,subscribe(member,stale,group).getStatusCode().value());
          assertEquals(404,subscribe(member,reconnect.generation,group).getStatusCode().value());
        }
        assertNoFrame(observer);
      }
    });
  }

  private ResponseEntity<JsonNode> subscribe(Actor actor, String generation, UUID group) {
    var headers = new HttpHeaders(); headers.setBearerAuth(actor.bearer()); headers.set("X-Realtime-Connection", generation);
    return http.exchange("/realtime/subscriptions", HttpMethod.POST,
        new HttpEntity<>(Map.of("conversationId", group), headers), JsonNode.class);
  }
  @Test void managedDevices() {
    var a = actor();
    String phone = jdbc.queryForObject("select phone_e164 from nexa_auth_candidate.accounts where user_id=?",String.class,a.id);
    String password = UUID.randomUUID().toString();
    jdbc.update("update nexa_auth_candidate.accounts set password_hash=? where user_id=?",
        PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password),a.id);
    var b = loginExisting(a.id,phone,password);
    String path = "/api/v1/users/me/sessions";
    assertEquals(2,request(HttpMethod.GET,path,a,null).getBody().required("items").size());
    String device = path+"/"+b.caller.sessionId();
    assertEquals(404,request(HttpMethod.DELETE,device,actor(),null).getStatusCode().value());
    for (int i=0;i<2;i++) assertEquals(204,request(HttpMethod.DELETE,device,a,null).getStatusCode().value());
    assertEquals(401,request(HttpMethod.GET,path,b,null).getStatusCode().value());
    assertEquals(1,request(HttpMethod.GET,path,a,null).getBody().required("items").size());
    assertEquals(401,http.postForEntity("/api/v1/auth/refresh",Map.of("refreshToken",b.refresh),JsonNode.class)
        .getStatusCode().value());
  }

  private Actor actor() {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into users(id) values (?)", id);
    return loginActor(id);
  }
  private Actor loginActor(UUID id) {
    String phone = "+1202555" + phones.incrementAndGet(), password = UUID.randomUUID().toString();
    jdbc.update("insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled) values (?,?,?,true)",
        id, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password));
    assertTrue(relationships.registerAccountEligibility(id, true));
    return loginExisting(id, phone, password);
  }

  private Actor loginExisting(UUID id, String phone, String password) {
    var result = http.postForEntity("/api/v1/auth/login", Map.of("phoneE164", phone, "password", password), JsonNode.class);
    assertEquals(200, result.getStatusCode().value()); var auth = result.getBody(); assertNotNull(auth);
    String bearer = auth.required("accessToken").asText();
    var caller = VerifiedCaller.fromAuthentication(new JwtAuthenticationToken(decoder.decode(bearer), List.of()));
    assertNotNull(caller); return new Actor(id, bearer, auth.required("refreshToken").asText(), caller);
  }
  private UUID group(Actor owner, Actor member) {
    UUID group = membership.create(owner.id(), owner.caller().sessionId(), UUID.randomUUID().toString(),
        new GroupContracts.Create("GROUP shared WSS candidate", List.of())).group().conversation().id;
    addMember(group, member, "MEMBER");
    return group;
  }
  private void addMember(UUID group, Actor actor, String role) {
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
      jdbc.update("insert into conversation_members(id,conversation_id,user_id,role,status,joined_at) values (?,?,?,?,'ACTIVE',clock_timestamp())",
          UUID.randomUUID(), group, actor.id(), role);
    });
  }
  private int count(UUID group) { return jdbc.queryForObject("select count(*) from group_candidate_text_messages where conversation_id=?", Integer.class, group); }
  private boolean awaitLockWaiter(int holder) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      boolean waiting = jdbc.queryForObject("""
          select exists(select 1 from pg_stat_activity where ?=any(pg_blocking_pids(pid))
            and state='active')
          """, Boolean.class, holder);
      if (waiting) return true;
      Thread.sleep(20);
    }
    return false;
  }
  private static void assertNoFrame(Peer peer) throws InterruptedException { assertNull(peer.frames.poll(300, TimeUnit.MILLISECONDS)); }
  private record Actor(UUID id, String bearer, String refresh, VerifiedCaller caller) {}
  private final class Peer implements java.net.http.WebSocket.Listener, AutoCloseable {
    final com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
    final java.util.concurrent.BlockingQueue<JsonNode> frames = new java.util.concurrent.LinkedBlockingQueue<>();
    final java.util.concurrent.CompletableFuture<Integer> closed = new java.util.concurrent.CompletableFuture<>();
    final StringBuilder frame = new StringBuilder(); final java.net.http.WebSocket socket; final String generation;
    Peer(Actor actor) throws Exception {
      socket = java.net.http.HttpClient.newHttpClient().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(8))
          .header("Authorization", "Bearer " + actor.bearer())
          .buildAsync(java.net.URI.create("wss://127.0.0.1:" + wssConnector.getLocalPort() + "/realtime"), this)
          .get(8, TimeUnit.SECONDS);
      var ready = next("connection.ready"); assertEquals(actor.id().toString(), ready.required("authenticatedUserId").asText());
      generation = ready.required("connectionGeneration").asText();
    }
    @Override public java.util.concurrent.CompletionStage<?> onText(java.net.http.WebSocket socket, CharSequence data, boolean last) {
      frame.append(data);
      if (last) try { frames.add(json.readTree(frame.toString())); frame.setLength(0); }
      catch (java.io.IOException malformed) { closed.completeExceptionally(malformed); }
      socket.request(1); return null;
    }
    @Override public java.util.concurrent.CompletionStage<?> onClose(java.net.http.WebSocket socket, int status, String reason) {
      closed.complete(status); return null;
    }
    @Override public void onError(java.net.http.WebSocket socket, Throwable error) { closed.completeExceptionally(error); }
    JsonNode next(String type) throws InterruptedException {
      var value = frames.poll(8, TimeUnit.SECONDS); assertNotNull(value, "Missing " + type);
      assertEquals(type, value.required("type").asText()); return value;
    }
    void send(UUID group, UUID key, String body) throws Exception {
      socket.sendText(json.writeValueAsString(Map.of("type", "group.message.send", "schemaVersion", 1,
          "conversationId", group, "payload", Map.of("clientMessageId", key, "body", body))), true).get(8, TimeUnit.SECONDS);
    }
    void sendBound(UUID group, String subscription, UUID period, UUID key) throws Exception {
      socket.sendText(json.writeValueAsString(Map.of("type", "group.message.send", "schemaVersion", 2,
          "conversationId", group, "connectionGeneration", generation, "subscriptionId", subscription,
          "payload", Map.of("clientMessageId", key, "membershipPeriodId", period, "body", "Bound TEXT"))),
          true).get(8, TimeUnit.SECONDS);
    }
    @Override public void close() { socket.abort(); }
  }
  @Test
  void recipientProgressSurvivesFreshHostAndConcurrentSessionsWithoutDisclosure() throws Exception {
    Actor owner = actor(), outsider = actor();
    UUID id = UUID.randomUUID();
    String phone = "+1202555" + phones.incrementAndGet(), password = UUID.randomUUID().toString();
    jdbc.update("insert into users(id) values (?)", id);
    jdbc.update("insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled) values (?,?,?,true)",
        id, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password));
    assertTrue(relationships.registerAccountEligibility(id, true));
    Actor b = loginExisting(id,phone,password), second = loginExisting(id,phone,password);
    assertNotEquals(b.caller().sessionId(), second.caller().sessionId());
    var auth = new JwtAuthenticationToken(decoder.decode(b.bearer()), List.of());
    var another = new JwtAuthenticationToken(decoder.decode(second.bearer()), List.of());
    var denied = new JwtAuthenticationToken(decoder.decode(outsider.bearer()), List.of());
    UUID room = group(owner,b);
    var first = operations.send(owner.caller(),room,UUID.randomUUID(),"first").message().messageId();
    var own = operations.send(b.caller(),room,UUID.randomUUID(),"own").message().messageId();
    var last = operations.send(owner.caller(),room,UUID.randomUUID(),"last").message().messageId();
    var host = inbox();
    var row = host.page(auth,InboxPages.Filter.GROUP,1,null).items().getFirst();
    var target = new RecipientProgress.Target(room,row.lineage(),row.visibilityRevision());
    var progress = new RecipientProgress(host);
    assertNull(progress.current(auth,target));
    assertThrows(DirectRestErrors.Failure.class, () -> progress.current(denied,target));
    assertThrows(DirectRestErrors.Failure.class, () -> progress.advance(auth,target,last,List.of(last)));
    assertThrows(DirectRestErrors.Failure.class, () -> progress.advance(auth,target,UUID.randomUUID(),List.of()));
    assertThrows(DirectRestErrors.Failure.class, () -> progress.acknowledgeDelivery(auth,target,own));
    assertNull(progress.current(auth,target));
    String harness = "/__test/progress/"+room+"/"+row.lineage()+"/"+row.visibilityRevision();
    String readPath = "/api/v1/groups/"+room+"/read-cursor";
    String snapshot = "/api/v1/inbox?filter=";
    assertTrue(request(HttpMethod.GET,snapshot+"ALL",b,null).getBody().required("items")
        .required(0).required("unreadCount").isNull());
    assertEquals(204,request(HttpMethod.PUT,harness+"/delivery/"+first,b,null).getStatusCode().value());
    assertEquals(404,request(HttpMethod.PUT,harness+"/delivery/"+own,b,null).getStatusCode().value());
    assertEquals(404,request(HttpMethod.GET,harness+"/history/"+first,outsider,null).getStatusCode().value());
    var body = new java.util.HashMap<String,Object>();
    body.put("membershipPeriodId",row.lineage());
    body.put("visibilityRevision",Long.toString(row.visibilityRevision()));
    body.put("throughMessageId",first);
    assertEquals(400,request(HttpMethod.PUT,readPath,b,body).getStatusCode().value());
    for (var bad : List.of(List.of(first,first), List.of(last,first),List.of(own),List.of())) {
      body.put("observedMessageIds",bad);
      assertEquals(400,request(HttpMethod.PUT,readPath,b,body).getStatusCode().value());
    }
    assertTrue(progress.changes(auth,target,0).isEmpty());
    body.put("observedMessageIds",List.of(first));
    assertEquals(404,request(HttpMethod.PUT,readPath,outsider,body).getStatusCode().value());
    assertThrows(DirectRestErrors.Failure.class, () -> progress.acknowledgeDirectDelivery(auth,target,first));
    progress.acknowledgeDelivery(auth,target,first);
    progress.acknowledgeDelivery(another,target,first);
    assertEquals(1, jdbc.queryForObject("select count(*) from premium_recipient_receipt where actor_id=? and kind='DELIVERED'",
        Integer.class,id));
    assertNull(progress.current(auth,target));
    var committedRead = request(HttpMethod.PUT,readPath,b,body);
    assertEquals(200,committedRead.getStatusCode().value());
    assertEquals("1",committedRead.getBody().required("serverSequence").textValue());
    assertEquals(committedRead.getBody(),request(HttpMethod.PUT,readPath,second,body).getBody());
    var unread = request(HttpMethod.GET,snapshot+"UNREAD",second,null).getBody().required("items").required(0);
    assertEquals(1,unread.required("unreadCount").intValue());
    assertEquals("1",unread.required("readThrough").textValue());
    var receipts = request(HttpMethod.GET,harness+"/history/"+first,second,null).getBody();
    assertEquals(2,receipts.size());
    assertEquals("DELIVERED",receipts.required(0).required("kind").asText());
    assertEquals("READ",receipts.required(1).required("kind").asText());
    System.out.println("C1 GROUP accepted=200 replay=200 unknownToUnread=1 outsider=404 delivery=204 own=404");
    var initial = progress.advance(auth,target,first,List.of(first));
    assertEquals(1L,initial.unread());
    assertEquals(1L,initial.revision());
    var fresh = new RecipientProgress(inbox());
    assertEquals(initial,fresh.current(another,target));
    var changes = fresh.changes(another,target,0);
    assertEquals(2,changes.size());
    assertEquals(changes,progress.changes(auth,target,0));
    var dispatched = new java.util.ArrayList<RecipientProgress.Change>();
    assertTrue(fresh.dispatch(another,target,changes.getFirst(),dispatched::add));
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var x = workers.submit(() -> { start.await(); return fresh.advance(another,target,last,List.of(own,last)); });
      var y = workers.submit(() -> { start.await(); return progress.advance(auth,target,last,List.of(own,last)); });
      start.countDown();
      assertEquals(x.get(15,TimeUnit.SECONDS), y.get(15,TimeUnit.SECONDS));
    }
    var state = progress.advance(auth,target,first,List.of(first));
    assertEquals(3L,state.sequence());
    assertEquals(2L,state.revision());
    assertEquals(0L,state.unread());
    assertEquals(2, jdbc.queryForObject("select count(*) from premium_recipient_receipt where actor_id=? and kind='READ'",
        Integer.class,id));
    assertFalse(fresh.dispatch(another,target,changes.getFirst(),dispatched::add));
    assertEquals(0,request(HttpMethod.GET,snapshot+"ALL",b,null).getBody().required("items")
        .required(0).required("unreadCount").intValue());
    assertTrue(request(HttpMethod.GET,snapshot+"UNREAD",b,null).getBody().required("items").isEmpty());
    var queued = fresh.changes(another,target,1).getFirst();
    assertEquals(204,lifecycle(HttpMethod.DELETE,room,"/members/"+id+"/periods/"+row.lineage(),owner,null));
    assertThrows(DirectRestErrors.Failure.class, () -> fresh.dispatch(another,target,queued,dispatched::add));
    assertEquals(1,dispatched.size());
    assertEquals(404,request(HttpMethod.GET,harness+"/history/"+first,second,null).getStatusCode().value());
    assertThrows(DirectRestErrors.Failure.class, () -> fresh.current(another,target));
    var hidden = request(HttpMethod.GET,"/api/v1/inbox",b,null);
    assertTrue(hidden.getBody().required("items").isEmpty());
    assertFalse(hidden.getBody().toString().contains(row.title()));
  }

  @Test
  void inboxAndDiscoveryRejectExpiredDatabaseSessionBeforeJwtExpiry() {
    Actor expired = actor();
    assertEquals(1, jdbc.update("""
        update nexa_auth_candidate.sessions
        set created_at=now()-interval '1 day', absolute_expires_at=now()-interval '1 minute'
        where user_id=? and id=?
        """, expired.id(), expired.caller().sessionId()));
    for (String path : List.of("/api/v1/capabilities", "/api/v1/inbox")) {
      var result = request(HttpMethod.GET, path, expired, null);
      assertEquals(401, result.getStatusCode().value());
      assertEquals("UNAUTHENTICATED", result.getBody().required("code").asText());
      assertEquals("no-store", result.getHeaders().getCacheControl());
    }
  }

  @Test
  void inboxDiscoveryRequiresBothDisposableProfileAndExplicitFlag() {
    var context = new org.springframework.boot.test.context.runner.ApplicationContextRunner()
        .withUserConfiguration(InboxCandidateController.class);
    for (String option : List.of("spring.profiles.active=direct-disposable-test",
        "nexa.premium.discovery.enabled=true")) {
      context.withPropertyValues(option).run(app -> {
        assertNull(app.getStartupFailure());
        assertTrue(app.getBeansOfType(InboxCandidateController.class).isEmpty());
      });
    }
  }

  @Test
  void capabilitiesFailClosedAndVisibleProgressCannotSkipAnObservedGap() {
    var env = new org.springframework.mock.env.MockEnvironment();
    assertTrue(InboxCandidateController.capabilities(env).values().stream().noneMatch(Boolean::booleanValue));
    for (String key : List.of("inbox", "read-receipt", "read-cursor")) {
      var invalid = new org.springframework.mock.env.MockEnvironment()
          .withProperty("nexa.premium." + key + ".enabled", "true");
      assertThrows(IllegalStateException.class, () -> InboxCandidateController.capabilities(invalid));
    }
    var scope = new ObservedReadWindow.Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 17);
    var initial = new ObservedReadWindow.Progress(scope, 0);
    UUID first = new UUID(9, 1), last = new UUID(1, 1);
    var visible = List.of(new ObservedReadWindow.Persisted(first, 2), new ObservedReadWindow.Persisted(last, 9));
    assertThrows(DirectRestErrors.Failure.class, () ->
        ObservedReadWindow.resolve(initial, scope, visible, List.of(last), last));
    assertEquals(9L, ObservedReadWindow.resolve(initial, scope, visible, List.of(first, last), last));
    assertEquals(9L, ObservedReadWindow.resolve(new ObservedReadWindow.Progress(scope, 9),
        scope, visible, List.of(first), first));
    assertThrows(DirectRestErrors.Failure.class, () -> ObservedReadWindow.resolve(initial,
        new ObservedReadWindow.Scope(scope.actor(), scope.conversation(), UUID.randomUUID(), 17),
        visible, List.of(first), first));
  }

  @Test
  void directProfileRefreshHonorsCurrentDisclosure() {
    Actor a = actor(), b = actor(), outsider = actor();
    group(a, b);
    var pair = DirectMessagingService.AccountPair.of(a.id(), b.id());
    for (var actor : List.of(a, b)) {
      relationships.setDisclosure(pair, actor.id(), new PostgresRelationshipWriter.Disclosure(true,true,true,true));
      relationships.grantConsent(pair, actor.id());
      relationships.setFreshOriginalPermission(pair, actor.id(), true);
    }
    String base = "/api/v1/conversations";
    String inbox = "/api/v1/inbox";
    String update = "update nexa_auth_candidate.accounts set display_name=?,profile_version=profile_version+1 where user_id=?";
    assertEquals(1, jdbc.update(update, "  First Name  ", b.id()));
    var opened = request(HttpMethod.POST, base + "/direct", a, Map.of("peerUserId", b.id()));
    assertEquals(201, opened.getStatusCode().value());
    assertEquals("First Name", opened.getBody().required("title").asText());
    String id = opened.getBody().required("id").asText();
    var before = request(HttpMethod.GET, inbox + "?limit=1", a, null).getBody();
    assertTrue(before.required("nextCursor").isTextual());
    assertEquals(1, jdbc.update(update, "Updated Name", b.id()));
    var after = request(HttpMethod.GET, inbox, a, null).getBody();
    assertNotEquals(before.required("snapshotRevision"), after.required("snapshotRevision"));
    assertEquals(409, request(HttpMethod.GET, inbox + "?limit=1&cursor=" + before.get("nextCursor").asText(), a, null).getStatusCode().value());
    assertEquals("Updated Name", request(HttpMethod.GET, base + "/" + id, a, null).getBody().required("title").asText());
    assertEquals("Updated Name", request(HttpMethod.GET, base + "?type=DIRECT", a, null).getBody().required("items").get(0).required("title").asText());
    assertTrue(after.toString().contains("Updated Name"));
    assertFalse(after.toString().contains("First Name"));
    assertEquals(404, request(HttpMethod.GET, base + "/" + id, outsider, null).getStatusCode().value());
    relationships.block(pair, b.id());
    assertEquals(404, request(HttpMethod.GET, base + "/" + id, a, null).getStatusCode().value());
    assertFalse(request(HttpMethod.GET, inbox, a, null).getBody().toString().contains(id));
    assertTrue(request(HttpMethod.GET, base + "?type=DIRECT", a, null).getBody().required("items").isEmpty());
  }

  @Test
  void inboxProjectionFiltersBeforeChoosingLatestAndRequiresCurrentLineage(
      @Autowired com.nexa.chat.backend.privacy.PostgresHistoryVisibility visibility,
      @Autowired com.nexa.chat.backend.security.TransactionSessionFence sessions,
      @Autowired com.nexa.chat.backend.groups.GroupMessageMembershipFence fence) throws Exception {
    Actor a = actor(), b = actor(), outsider = actor();
    UUID group = group(a, b);
    var tx = new TransactionTemplate(manager);
    var projection = new InboxProjection(jdbc);
    var signer = javax.crypto.KeyGenerator.getInstance("HmacSHA256").generateKey();
    var host = new InboxHost(jdbc, manager, sessions, fence, java.time.Clock.systemUTC(),
        signer, java.time.Duration.ofMinutes(1));
    var auth = new JwtAuthenticationToken(decoder.decode(a.bearer()), List.of());
    var other = new JwtAuthenticationToken(decoder.decode(outsider.bearer()), List.of());
    var empty = host.page(auth, InboxPages.Filter.GROUP, 10, null).items().getFirst();
    assertEquals("GROUP shared WSS candidate", empty.title());
    assertNull(empty.preview());
    assertNull(empty.avatarRef());
    assertNull(empty.unreadCount());
    assertNull(empty.readThrough());
    assertTrue(host.page(other, InboxPages.Filter.ALL, 10, null).items().isEmpty());
    var member = new InboxProjection.Scope(group, period(group, a), 1);
    assertThrows(IllegalStateException.class, () -> projection.load(a.caller(), List.of(member)));
    assertNull(tx.execute(s -> projection.load(a.caller(), List.of(member))).getFirst().last());
    operations.send(b.caller(), group, period(group, b), UUID.randomUUID(), "Group message");
    var pair = DirectMessagingService.AccountPair.of(a.id(), b.id());
    for (var actor : List.of(a, b)) {
      relationships.setDisclosure(pair, actor.id(), new PostgresRelationshipWriter.Disclosure(true,true,true,true));
      relationships.grantConsent(pair, actor.id());
      relationships.setFreshOriginalPermission(pair, actor.id(), true);
    }
    var headers = new HttpHeaders();
    headers.setBearerAuth(a.bearer());
    String base = "/api/v1/conversations";
    var opened = http.postForEntity(base + "/direct",
        new HttpEntity<>(Map.of("peerUserId", b.id()), headers), JsonNode.class);
    assertEquals(201, opened.getStatusCode().value());
    UUID conversation = UUID.fromString(opened.getBody().required("id").asText());
    UUID grant = UUID.fromString(opened.getBody().required("directAuthorityId").asText());
    headers.set("X-Direct-Authority", grant.toString());
    for (String body : List.of("Visible", "Hidden")) {
      var request = new java.util.HashMap<String,Object>();
      request.put("clientMessageId", UUID.randomUUID());
      request.put("body", body);
      request.put("type", "TEXT");
      request.put("attachmentIds", List.of());
      request.put("replyToMessageId", null);
      assertEquals(201, http.postForEntity(base + "/" + conversation + "/messages",
          new HttpEntity<>(request, headers), JsonNode.class).getStatusCode().value());
    }
    visibility.replace(pair, a.id(), conversation,
        List.of(new com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval(1, 1)));
    var direct = new InboxProjection.Scope(conversation, grant, 2);
    var scopes = List.of(member, direct);
    var rows = tx.execute(s -> projection.load(a.caller(), scopes));
    assertEquals(2, rows.size());
    var dm = rows.stream().filter(row -> row.conversation().equals(conversation)).findFirst().orElseThrow();
    var room = rows.stream().filter(row -> row.conversation().equals(group)).findFirst().orElseThrow();
    assertEquals("Visible", dm.last().excerpt());
    assertEquals(1L, dm.last().sequence());
    assertTrue(dm.last().own());
    assertEquals("Group message", room.last().excerpt());
    assertFalse(room.last().own());
    // Group creation uses JVM time and DIRECT uses database time. Neither clock orders the other.
    assertEquals(jdbc.queryForObject("""
        select greatest(c.created_at,m.created_at) from conversations c join direct_text_messages m
        on m.conversation_id=c.id where c.id=? and m.server_sequence=1
        """, java.time.OffsetDateTime.class, conversation).toInstant(), dm.visibleUpdatedAt());
    assertEquals(rows.stream().sorted(java.util.Comparator.comparing(InboxProjection.Row::visibleUpdatedAt)
        .reversed().thenComparing(row -> row.conversation().toString())).toList(), rows);
    var key = new byte[32];
    new java.security.SecureRandom().nextBytes(key);
    var pages = new InboxPages(projection, java.time.Clock.systemUTC(),
        new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"), java.time.Duration.ofMinutes(1));
    var all = InboxPages.Filter.ALL;
    var caps = request(HttpMethod.GET, "/api/v1/capabilities", a, null);
    assertEquals(200, caps.getStatusCode().value());
    assertEquals("no-store", caps.getHeaders().getCacheControl());
    var features = caps.getBody().required("capabilities");
    assertTrue(features.required("inbox.v1").booleanValue());
    for (String kind : List.of("work","archived")) {
      String prefBase = "/api/v1/users/me/"+(kind.equals("work")?"work-classification":"archive");
      String url = prefBase+"/"+dm.conversation();
      var payload = new java.util.HashMap<String,Object>(Map.of("operationId",UUID.randomUUID(),
          "authorityId",dm.lineage(),kind,true,"expectedRevision",0));
      for (int i=0;i<2;i++) assertEquals(1,request(HttpMethod.PUT,url,a,payload).getBody().required("revision").asLong());
      assertEquals(dm.conversation().toString(),request(HttpMethod.GET,prefBase,a,null).getBody()
          .required("conversations").get(0).asText());
      payload.put(kind,false);
      assertEquals(409,request(HttpMethod.PUT,url,a,payload).getStatusCode().value());
      payload.put("operationId",UUID.randomUUID());
      assertEquals(409,request(HttpMethod.PUT,url,a,payload).getStatusCode().value());
      payload.put("expectedRevision",1);
      assertEquals(2,request(HttpMethod.PUT,url,a,payload).getBody().required("revision").asLong());
    }
    assertTrue(features.required("read-cursor.v1").booleanValue());
    assertFalse(features.required("read-receipt.v1").booleanValue());
    String path = "/api/v1/inbox";
    assertEquals(401, http.getForEntity(path, JsonNode.class).getStatusCode().value());
    for (String bad : List.of("?limit=0", "?limit=101", "?filter=UNKNOWN", "?actor=a", "?limit=1&limit=2")) {
      var invalid = request(HttpMethod.GET, path + bad, a, null);
      assertEquals(400, invalid.getStatusCode().value());
      assertEquals("INVALID_REQUEST", invalid.getBody().required("code").asText());
    }
    var mixed = request(HttpMethod.GET, path + "?limit=1", a, null);
    assertEquals(200, mixed.getStatusCode().value());
    assertEquals("no-store", mixed.getHeaders().getCacheControl());
    String continuation = path + "?limit=1&cursor=" + mixed.getBody().required("nextCursor").asText();
    var more = request(HttpMethod.GET, continuation, a, null).getBody();
    assertEquals(mixed.getBody().required("snapshotRevision"), more.required("snapshotRevision"));
    assertTrue(more.required("nextCursor").isNull());
    for (var payload : List.of(mixed.getBody(), more)) {
      var entry = payload.required("items").required(0);
      assertTrue(entry.required("unreadCount").isNull());
      assertTrue(entry.required("readThrough").isNull());
      assertTrue(entry.required("avatarRef").isNull());
      assertTrue(entry.required("lastVisibleMessage").required("senderDisplayName").isNull());
      boolean isDirect = entry.required("type").asText().equals("DIRECT");
      assertEquals(isDirect, entry.required("title").isNull());
      if (!isDirect) assertEquals("GROUP shared WSS candidate",entry.required("title").asText());
      assertEquals(isDirect, entry.required("membershipPeriod").isNull());
      assertEquals(!isDirect, entry.required("directAuthorityId").isNull());
      assertEquals(isDirect ? "Visible" : "Group message",
          entry.required("lastVisibleMessage").required("excerpt").asText());
    }
    assertEquals("GROUP", request(HttpMethod.GET, path + "?filter=GROUP", a, null)
        .getBody().required("items").required(0).required("type").asText());
    assertTrue(request(HttpMethod.GET, path, outsider, null).getBody().required("items").isEmpty());
    for (var bad : List.of(request(HttpMethod.GET, continuation, outsider, null),
        request(HttpMethod.GET, continuation + "x", a, null))) {
      assertEquals(400, bad.getStatusCode().value());
      assertEquals("INVALID_CURSOR", bad.getBody().required("code").asText());
    }

    var origin = java.time.Instant.parse("2026-01-01T00:00:00Z");
    java.util.function.IntFunction<InboxHost> at = seconds -> new InboxHost(jdbc, manager, sessions, fence,
        java.time.Clock.fixed(origin.plusSeconds(seconds), java.time.ZoneOffset.UTC), signer,
        java.time.Duration.ofSeconds(300));
    String timed = at.apply(0).page(auth, all, 1, null).next();
    assertNull(at.apply(299).page(auth, all, 1, timed).next());
    assertEquals(DirectRestErrors.CURSOR_EXPIRED, assertThrows(InboxPages.CursorFailure.class,
        () -> at.apply(300).page(auth, all, 1, timed)).error);
    var current = new ObservedReadWindow.Scope(a.id(), conversation, grant, dm.visibilityRevision());
    var persisted = new RecipientProgress(host);
    var directTarget = new RecipientProgress.Target(conversation,grant,dm.visibilityRevision());
    var inboundHeaders = new HttpHeaders();
    inboundHeaders.setBearerAuth(b.bearer());
    assertEquals(200,http.postForEntity(base+"/direct",new HttpEntity<>(Map.of("peerUserId",a.id()),
        inboundHeaders),JsonNode.class).getStatusCode().value());
    visibility.replace(pair,b.id(),conversation,
        List.of(new com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval(1,2)));
    var inbound = new JwtAuthenticationToken(decoder.decode(b.bearer()),List.of());
    var incoming = host.page(inbound,all,10,null).items().stream()
        .filter(item -> item.conversation().equals(conversation)).findFirst().orElseThrow();
    var peerTarget = new RecipientProgress.Target(conversation,incoming.lineage(),incoming.visibilityRevision());
    var events = new PremiumEvents(host);
    UUID firstId = dm.last().id();
    assertTrue(events.states(auth,directTarget,firstId).isEmpty());
    assertEquals(PremiumEvents.Status.UNKNOWN,events.evidence(auth,directTarget,firstId).status());
    assertThrows(DirectRestErrors.Failure.class, () -> events.evidence(inbound,peerTarget,firstId));
    assertThrows(DirectRestErrors.Failure.class, () -> events.evidence(auth,directTarget,UUID.randomUUID()));
    assertFalse(PremiumEvents.negotiated(List.of("legacy","nexa.premium.v1"),"nexa.premium.v1"));
    assertFalse(PremiumEvents.negotiated(List.of(),"nexa.premium.v1"));
    assertFalse(PremiumEvents.negotiated(List.of("nexa.premium.v1"),null));
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var f = pool.submit(() -> persisted.acknowledgeDelivery(inbound,peerTarget,firstId));
      persisted.acknowledgeDelivery(inbound,peerTarget,firstId);
      f.get(10,TimeUnit.SECONDS);
    }
    assertEquals(List.of("DELIVERED"),events.states(auth,directTarget,firstId));
    assertEquals(PremiumEvents.Status.DELIVERED,events.evidence(auth,directTarget,firstId).status());
    assertNull(persisted.current(inbound,peerTarget));
    var queue = new PremiumEvents(inbox()).pending(inbound,peerTarget,0);
    assertEquals(1,queue.size());
    var sub = events.new Subscription(inbound,peerTarget,List.of("nexa.premium.v1"),"nexa.premium.v1");
    assertTrue(sub.emit(queue.getFirst(),e -> assertEquals(firstId,e.message())));
    assertFalse(sub.emit(queue.getFirst(),e -> fail()));
    persisted.advance(inbound,peerTarget,firstId,List.of(firstId));
    assertEquals(List.of("DELIVERED","READ"),events.states(auth,directTarget,firstId));
    assertEquals(PremiumEvents.Status.SEEN,events.evidence(auth,directTarget,firstId).status());
    for (var change:persisted.changes(inbound,peerTarget,0)) {
      assertTrue(sub.emit(change,e -> assertEquals(change,e)));
      assertFalse(sub.emit(change,e -> fail()));
    }
    var react=new Reactions(host);
    var directEvent=react.change(inbound,peerTarget,firstId,UUID.randomUUID(),0,"\ud83d\udc4d");
    for (int boot=0;boot<2;boot++) {
      CombinedPersistentBackendPostgresTest.withRemoteNode(true,(remoteOrigin,process)->{
        var witness=remoteOrigin+"/__test/acceleration/"+conversation+"/"+peerTarget.lineage()+"/"+peerTarget.visibility()+"/"+firstId;
        var token=new HttpHeaders();
        token.setBearerAuth(b.bearer());
        var observed=http.exchange(witness,HttpMethod.GET,new HttpEntity<>(token),JsonNode.class);
        assertEquals(200,observed.getStatusCode().value());
        var payload=observed.getBody();
        assertEquals(1L,payload.required("reaction").asLong());
        assertEquals(queue.getFirst().eventId().toString(),payload.required("events").required(0).asText());
        assertEquals("DELIVERED",payload.required("receipts").required(0).asText());
        assertEquals("READ",payload.required("receipts").required(1).asText());
        System.out.println("Premium authenticated cold reader PID="+process.pid()+" delivery+read+reaction");
      });
    }
    visibility.replace(pair,b.id(),conversation,
        List.of(new com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval(2,2)));
    assertTrue(events.states(auth,directTarget,firstId).isEmpty());
    assertThrows(DirectRestErrors.Failure.class,()->react.dispatch(inbound,peerTarget,firstId,directEvent,e->fail()));
    var retiredSubscription = events.new Subscription(inbound,peerTarget,List.of("nexa.premium.v1"),"nexa.premium.v1");
    assertThrows(DirectRestErrors.Failure.class,()->retiredSubscription.emit(queue.getFirst(),e -> fail()));
    UUID hiddenMessage = jdbc.queryForObject("select id from direct_text_messages where conversation_id=? and server_sequence=2",
        UUID.class,conversation);
    assertThrows(DirectRestErrors.Failure.class, () ->
        persisted.advance(auth,directTarget,hiddenMessage,List.of(dm.last().id(),hiddenMessage)));
    assertNull(persisted.current(auth,directTarget));
    String directRead = base+"/"+conversation+"/read-cursor";
    var evidence = Map.of("throughMessageId",dm.last().id(),"visibilityRevision",Long.toString(dm.visibilityRevision()),
        "observedMessageIds",List.of(dm.last().id()));
    assertEquals(400,request(HttpMethod.PUT,directRead,a,evidence).getStatusCode().value());
    var response = http.exchange(directRead,HttpMethod.PUT,new HttpEntity<>(evidence,headers),JsonNode.class);
    assertEquals(200,response.getStatusCode().value());
    assertEquals("1",response.getBody().required("serverSequence").textValue());
    assertEquals("no-store",response.getHeaders().getCacheControl());
    var rotated = inbox();
    assertEquals(DirectRestErrors.INVALID_CURSOR, assertThrows(InboxPages.CursorFailure.class,
        () -> rotated.page(auth,all,1,timed)).error);
    System.out.println("C1 DIRECT accepted=200 missingAuthority=400 rotated=INVALID_CURSOR");
    assertEquals(0L,persisted.advance(auth,directTarget,dm.last().id(),List.of(dm.last().id())).unread());
    var initial = new ObservedReadWindow.Progress(current, 0);
    var messages = List.of(new ObservedReadWindow.Persisted(dm.last().id(), dm.last().sequence()));
    assertEquals(1L, ObservedReadWindow.resolve(initial, current, messages, List.of(dm.last().id()), dm.last().id()));
    assertEquals(DirectRestErrors.NOT_FOUND, assertThrows(DirectRestErrors.Failure.class, () ->
        ObservedReadWindow.resolve(initial, current, messages, List.of(room.last().id()), room.last().id())).error());
    var start = host.page(auth, all, 1, null);
    var later = new InboxHost(jdbc, manager, sessions, fence,
        java.time.Clock.offset(java.time.Clock.systemUTC(), java.time.Duration.ofMinutes(2)),
        signer, java.time.Duration.ofMinutes(1));
    assertThrows(IllegalArgumentException.class, () -> later.page(auth, all, 1, start.next()));
    assertThrows(IllegalArgumentException.class, () -> host.page(auth, all, 1, start.next() + "a"));
    assertNotNull(start.next());
    var end = host.page(auth, all, 1, start.next());
    assertNull(end.next());
    assertEquals(rows.stream().map(InboxProjection.Row::conversation).toList(),
        List.of(start.items().getFirst().conversation(), end.items().getFirst().conversation()));
    assertEquals("Visible", host.page(auth, all, 10, null).items().stream()
        .filter(i -> i.type().equals("DIRECT")).findFirst().orElseThrow().preview().excerpt());
    assertThrows(IllegalArgumentException.class, () -> host.page(other, all, 1, start.next()));
    var first = tx.execute(s -> pages.page(a.caller(), scopes, all, 1, null));
    assertEquals(List.of(rows.getFirst()), first.items());
    assertNotNull(first.next());
    var next = tx.execute(s -> pages.page(a.caller(), scopes, all, 1, first.next()));
    assertEquals(List.of(rows.getLast()), next.items());
    assertNull(next.next());
    assertEquals(List.of(room), tx.execute(s ->
        pages.page(a.caller(), scopes, InboxPages.Filter.GROUP, 1, null)).items());
    assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
        pages.page(a.caller(), scopes, InboxPages.Filter.GROUP, 1, first.next())));
    assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
        pages.page(a.caller(), scopes, all, 1, first.next().substring(0, 20) +
            (first.next().charAt(20) == 'A' ? "B" : "A") + first.next().substring(21))));
    assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
        pages.page(a.caller(), List.of(member, new InboxProjection.Scope(conversation, grant, 1)),
            all, 1, first.next())));
    assertTrue(tx.execute(s -> projection.load(outsider.caller(), scopes)).isEmpty());
    assertTrue(tx.execute(s -> projection.load(a.caller(), List.of(
        new InboxProjection.Scope(group, UUID.randomUUID(), 1)))).isEmpty());
    var replies = new ReplyCandidate(host,operations,manager,sessions);
    var replyKey=UUID.randomUUID();
    assertThrows(DirectRestErrors.Failure.class,()->replies.direct(auth,directTarget,replyKey,"reply",hiddenMessage));
    assertEquals(2L,jdbc.queryForObject("select last_sequence from direct_pairs where conversation_id=?",Long.class,conversation));
    var expired = new InboxPages(projection,
        java.time.Clock.offset(java.time.Clock.systemUTC(), java.time.Duration.ofHours(1)),
        new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"), java.time.Duration.ofMinutes(1));
    assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
        expired.page(a.caller(), scopes, all, 1, first.next())));
    visibility.replace(pair, a.id(), conversation,
        List.of(new com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval(1, 2)));
    assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
        pages.page(a.caller(), scopes, all, 1, first.next())));
    var stale = request(HttpMethod.GET, continuation, a, null);
    assertEquals(409, stale.getStatusCode().value());
    assertEquals("MEMBERSHIP_CHANGED", stale.getBody().required("code").asText());
    assertThrows(IllegalArgumentException.class, () -> host.page(auth, all, 1, start.next()));
    assertEquals("Hidden", tx.execute(s -> projection.load(a.caller(), List.of(direct))).getFirst().last().excerpt());
    byte[] pdf = ("%PDF-1.7\n" + "sample".repeat(50) + "\n%%EOF\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    var upload = new HttpHeaders();
    upload.setBearerAuth(a.bearer());
    upload.setContentType(MediaType.APPLICATION_PDF);
    upload.set("Idempotency-Key", UUID.randomUUID().toString());
    upload.set("X-Direct-Authority-Id", grant.toString());
    upload.set("X-File-Name", "sample.pdf");
    upload.set("X-Content-SHA256", java.util.HexFormat.of().formatHex(
        java.security.MessageDigest.getInstance("SHA-256").digest(pdf)));
    var file = http.postForEntity(base + "/" + conversation + "/attachments",
        new HttpEntity<>(pdf, upload), JsonNode.class);
    assertEquals(201, file.getStatusCode().value());
    var media = new java.util.HashMap<String,Object>();
    media.put("clientMessageId", UUID.randomUUID());
    media.put("body", "");
    media.put("type", "MEDIA");
    media.put("attachmentIds", List.of(file.getBody().required("attachmentId").asText()));
    media.put("replyToMessageId", null);
    assertEquals(201, http.postForEntity(base + "/" + conversation + "/messages",
        new HttpEntity<>(media, headers), JsonNode.class).getStatusCode().value());
    visibility.replace(pair, a.id(), conversation,
        List.of(new com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval(1, 3)));
    var preview = host.page(auth, all, 10, null).items().stream()
        .filter(i -> i.type().equals("DIRECT")).findFirst().orElseThrow().preview();
    assertEquals("FILE", preview.kind());
    assertNull(preview.excerpt());
    assertEquals(3, preview.sequence());
    var refreshed = request(HttpMethod.GET,path,a,null).getBody().required("items");
    assertEquals(2, refreshed.size());
    for (var item : refreshed) {
      if (item.required("type").asText().equals("DIRECT")) assertTrue(item.required("title").isNull());
    }
    visibility.replace(pair,a.id(),conversation,
        List.of(new com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval(1, 4)));
    var freshDirect = host.page(auth,all,10,null).items().stream()
        .filter(item -> item.conversation().equals(conversation)).findFirst().orElseThrow();
    var replyScope = new RecipientProgress.Target(conversation,grant,freshDirect.visibilityRevision());
    replies.direct(auth,replyScope,replyKey,"reply",firstId);
    replies.direct(auth,replyScope,replyKey,"reply",firstId);
    assertEquals(4L,jdbc.queryForObject("select last_sequence from direct_pairs where conversation_id=?",Long.class,conversation));
    assertThrows(ReplyCandidate.Changed.class,()->replies.direct(auth,replyScope,replyKey,"reply",hiddenMessage));
    UUID directChild=jdbc.queryForObject("select child from candidate_direct_reply where conversation_id=?",UUID.class,conversation);
    assertEquals(firstId,replies.project(auth,replyScope,directChild).orElseThrow().replyToMessageId());
    visibility.replace(pair,a.id(),conversation,
        List.of(new com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval(2, 4)));
    var restricted = host.page(auth,all,10,null).items().stream()
        .filter(item -> item.conversation().equals(conversation)).findFirst().orElseThrow();
    assertTrue(replies.project(auth,new RecipientProgress.Target(conversation,grant,restricted.visibilityRevision()),directChild).isEmpty());
    relationships.block(pair, b.id());
    assertEquals(404,http.exchange(directRead,HttpMethod.PUT,new HttpEntity<>(evidence,headers),
        JsonNode.class).getStatusCode().value());
    var concealed = request(HttpMethod.GET,path,a,null).getBody().required("items");
    assertEquals(1,concealed.size());
    assertEquals(group.toString(),concealed.required(0).required("conversationId").asText());
    assertFalse(concealed.toString().contains(conversation.toString()));
    assertThrows(DirectRestErrors.Failure.class, () -> persisted.current(auth,directTarget));
    assertEquals(List.of(group), host.page(auth, all, 10, null).items().stream()
        .map(InboxHost.Item::conversation).toList());
    assertEquals(List.of(room), tx.execute(s -> projection.load(a.caller(), scopes)));
    assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
        pages.page(a.caller(), scopes, all, 1, first.next())));
    relationships.unblock(pair, b.id());
    assertEquals(0, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.user_blocks b
        join nexa_relationship_candidate.relationship_pairs p on p.id=b.pair_id
        where p.account_low in (?,?) and p.account_high in (?,?)
        """, Integer.class, a.id(), b.id(), a.id(), b.id()));
    assertEquals(tx.execute(s -> projection.load(a.caller(), scopes)).stream()
        .map(InboxProjection.Row::conversation).collect(java.util.stream.Collectors.toSet()),
        host.page(auth, all, 10, null).items().stream().map(InboxHost.Item::conversation)
            .collect(java.util.stream.Collectors.toSet()));
    var groupTarget = new RecipientProgress.Target(group,room.lineage(),room.visibilityRevision());
    assertThrows(DirectRestErrors.Failure.class,()->replies.group(auth,groupTarget,replyKey,"reply",firstId));
    replies.group(auth,groupTarget,replyKey,"reply",room.last().id());
    replies.group(auth,groupTarget,replyKey,"reply",room.last().id());
    UUID child=jdbc.queryForObject("select child from candidate_group_reply where conversation_id=?",UUID.class,group);
    assertEquals(room.last().id(),replies.project(auth,groupTarget,child).orElseThrow().replyToMessageId());
    assertThrows(DirectRestErrors.Failure.class,()->replies.project(other,groupTarget,child));
    assertEquals(204, http.postForEntity("/api/v1/auth/logout", Map.of("refreshToken", a.refresh()),
        Void.class).getStatusCode().value());
    assertEquals(401, request(HttpMethod.GET, path, a, null).getStatusCode().value());
    assertEquals(401, request(HttpMethod.GET, "/api/v1/capabilities", a, null).getStatusCode().value());
    assertThrows(DirectMessagingService.Rejected.class, () -> host.page(auth, all, 10, null));
    assertTrue(tx.execute(s -> projection.load(a.caller(), scopes)).isEmpty());
  }
  @Test
  void scopedReactionLedgerRetiresWithPeriod() throws Exception {
    Actor owner=actor(), member=actor(), stranger=actor();
    var room=group(owner,member);
    var message=operations.send(owner.caller(),room,UUID.randomUUID(),"react").message().messageId();
    var auth=new JwtAuthenticationToken(decoder.decode(member.bearer()),List.of());
    var other=new JwtAuthenticationToken(decoder.decode(stranger.bearer()),List.of());
    var host=inbox();
    var row=host.page(auth,InboxPages.Filter.GROUP,10,null).items().getFirst();
    var target=new RecipientProgress.Target(room,row.lineage(),row.visibilityRevision());
    var service=new Reactions(host);
    var peer=new Reactions(inbox());
    UUID operation=UUID.randomUUID();
    String heart="\u2764\ufe0f",like="\ud83d\udc4d";
    assertThrows(DirectRestErrors.Failure.class,()->service.change(other,target,message,operation,0,heart));
    assertThrows(DirectRestErrors.Failure.class,()->service.change(auth,target,message,operation,0,"invalid"));
    var add=service.change(auth,target,message,operation,0,heart);
    assertEquals(java.util.Map.of(heart,1),peer.history(auth,target,message).visibleCounts());
    assertThrows(Reactions.Conflict.class,()->peer.change(auth,target,message,operation,0,like));
    var replaceKey=UUID.randomUUID();
    try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
      var concurrent=pool.submit(()->peer.change(auth,target,message,replaceKey,1,like));
      assertEquals(service.change(auth,target,message,replaceKey,1,like),concurrent.get(15,TimeUnit.SECONDS));
    }
    assertEquals(add,service.change(auth,target,message,operation,0,heart));
    assertEquals(like,peer.history(auth,target,message).mine());
    assertFalse(service.dispatch(auth,target,message,add,e->fail()));
    assertThrows(Reactions.Conflict.class,()->peer.change(auth,target,message,UUID.randomUUID(),1,null));
    var removed=peer.change(auth,target,message,UUID.randomUUID(),2,null);
    assertTrue(service.history(auth,target,message).visibleCounts().isEmpty());
    assertTrue(service.dispatch(auth,target,message,removed,e->assertEquals(3L,e.revision())));
    assertEquals(204,lifecycle(HttpMethod.DELETE,room,"/members/"+member.id()+"/periods/"+row.lineage(),owner,null));
    assertThrows(DirectRestErrors.Failure.class,()->service.dispatch(auth,target,message,removed,e->fail()));
  }
  @Test
  void atomicGroupUploads(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
    Actor a=actor(), b=actor();
    jdbc.update("insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable) values (?,true),(?,true)",a.id(),b.id());
    UUID friendship=UUID.randomUUID();
    assertEquals(200,request(HttpMethod.POST,"/api/v1/contacts/friend-requests",a,
        Map.of("recipientId",b.id(),"operationId",friendship)).getStatusCode().value());
    assertEquals(200,request(HttpMethod.POST,"/api/v1/contacts/friend-requests/"+friendship+"/accept",b,null).getStatusCode().value());
    var room=group(a,b);
    operations.send(a.caller(),room,UUID.randomUUID(),"establish");
    var host=inbox();
    var one=new JwtAuthenticationToken(decoder.decode(a.bearer()),List.of());
    var two=new JwtAuthenticationToken(decoder.decode(b.bearer()),List.of());
    var filter=InboxPages.Filter.GROUP;
    var ma=host.page(one,filter,10,null).items().getFirst();
    var mb=host.page(two,filter,10,null).items().getFirst();
    var ta=new RecipientProgress.Target(room,ma.lineage(),ma.visibilityRevision());
    var tb=new RecipientProgress.Target(room,mb.lineage(),mb.visibilityRevision());
    var staging=new com.nexa.chat.backend.media.LocalMediaStaging(directory,
        com.nexa.chat.backend.media.LocalMediaStaging.Limits.defaults());
    var media=new GroupMediaCandidate(host,staging,operations);
    var replica=new GroupMediaCandidate(inbox(),staging,operations);
    var pdf=("%PDF-1.7\n"+"sample".repeat(50)+"\n%%EOF\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    var digest=java.security.MessageDigest.getInstance("SHA-256");
    var sha=java.util.HexFormat.of().formatHex(digest.digest(pdf));
    var ttl=java.time.Duration.ofMinutes(2);
    assertThrows(java.io.IOException.class,()->media.upload(one,ta,"image/png",sha,new java.io.ByteArrayInputStream(pdf),ttl));
    assertThrows(java.io.IOException.class,()->media.upload(one,ta,"application/pdf","0".repeat(64),new java.io.ByteArrayInputStream(pdf),ttl));
    var p=media.upload(one,ta,"application/pdf",sha,new java.io.ByteArrayInputStream(pdf),ttl);
    var foreign=media.upload(two,tb,"application/pdf",sha,new java.io.ByteArrayInputStream(pdf),ttl);
    UUID key=UUID.randomUUID();
    assertThrows(DirectRestErrors.Failure.class,()->media.settle(one,ta,key,"attachments",List.of(p,foreign)));
    assertEquals(1L,jdbc.queryForObject("select last_sequence from group_candidate_streams where conversation_id=?",Long.class,room));
    jdbc.update("update candidate_group_upload set expires_at=now() where id=?",foreign);
    assertThrows(DirectRestErrors.Failure.class,()->media.settle(two,tb,key,"attachments",List.of(foreign)));
    assertEquals(1,media.cleanup());
    var png=new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(4,4,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",png);
    var image=media.upload(one,ta,"image/png",java.util.HexFormat.of().formatHex(digest.digest(png.toByteArray())),
        new java.io.ByteArrayInputStream(png.toByteArray()),ttl);
    byte[] video=java.util.HexFormat.of().parseHex("000000146674797069736f6d000000006d703432000000096d6f6f7600000000096d64617400");
    var movie=media.upload(one,ta,"video/mp4",java.util.HexFormat.of().formatHex(digest.digest(video)),
        new java.io.ByteArrayInputStream(video),ttl);
    var ids=List.of(p,image,movie);
    var message=media.settle(one,ta,key,"attachments",ids);
    assertEquals(message,replica.settle(one,ta,key,"attachments",ids));
    assertThrows(ReplyCandidate.Changed.class,()->media.settle(one,ta,key,"attachments",ids.reversed()));
    assertThrows(DirectRestErrors.Failure.class,()->media.settle(one,ta,UUID.randomUUID(),"again",ids));
    assertEquals(ids,replica.projection(two,tb,message).stream().map(GroupMediaCandidate.FileInfo::id).toList());
    assertArrayEquals(pdf,media.chunk(two,tb,message,p,0));
    var before=jdbc.queryForObject("select count(*) from candidate_group_upload",Integer.class);
    var racing=new java.io.ByteArrayInputStream(pdf) {
      boolean removed;
      private void retire() {
        if (!removed) {
          removed=true;
          assertEquals(204,lifecycle(HttpMethod.DELETE,room,"/members/"+b.id()+"/periods/"+tb.lineage(),a,null));
        }
      }
      @Override public int read(byte[] buffer,int off,int len) { retire();return super.read(buffer,off,len); }
      @Override public int read() { retire();return super.read(); }
    };
    assertThrows(DirectRestErrors.Failure.class,()->media.upload(two,tb,"application/pdf",sha,racing,ttl));
    assertEquals(before,jdbc.queryForObject("select count(*) from candidate_group_upload",Integer.class));
    assertThrows(DirectRestErrors.Failure.class,()->replica.chunk(two,tb,message,p,1));
    var invited=request(HttpMethod.POST,"/api/v1/groups/"+room+"/invitations",a,Map.of("inviteeUserIds",List.of(b.id())));
    assertEquals(200,invited.getStatusCode().value());
    var accept="/api/v1/group-invitations/"+invited.getBody().get(0).required("id").asText()+"/accept";
    assertEquals(200,request(HttpMethod.POST,accept,b,null).getStatusCode().value());
    var now=host.page(two,filter,10,null).items().getFirst();
    assertNotEquals(tb.lineage(),now.lineage());
    var next=new RecipientProgress.Target(room,now.lineage(),now.visibilityRevision());
    assertTrue(media.projection(two,next,message).isEmpty());
    assertThrows(DirectRestErrors.Failure.class,()->media.chunk(two,next,message,p,0));
  }
  @Test
  void typedDraftsAndDisabledTranslation() throws Exception {
    var a=actor();
    var b=actor();
    var room=group(a,b);
    UUID mid=operations.send(a.caller(),room,UUID.randomUUID(),"private source").message().messageId();
    var auth=new JwtAuthenticationToken(decoder.decode(b.bearer()),List.of());
    var other=new JwtAuthenticationToken(decoder.decode(a.bearer()),List.of());
    var host=inbox();
    var row=host.page(auth,InboxPages.Filter.GROUP,10,null).items().getFirst();
    var scope=new RecipientProgress.Target(room,row.lineage(),row.visibilityRevision());
    var drafts=new TypedDrafts(host);
    UUID op=UUID.randomUUID();
    String sample="{\"latitude\":90,\"longitude\":-180}";
    drafts.location(auth,scope,op,sample);
    drafts.location(auth,scope,op,sample.replace("90","90.0"));
    assertThrows(ReplyCandidate.Changed.class,()->drafts.location(auth,scope,op,sample.replace("90","80")));
    for(String bad:List.of("91","-91","1e900","NaN","\"1\"","null","1,\"latitude\":1"))
      assertThrows(IllegalArgumentException.class,()->LocationCandidate.parse(sample.replace("90",bad)));
    assertThrows(IllegalArgumentException.class,()->LocationCandidate.parse(sample+"{}"));
    assertThrows(IllegalArgumentException.class,()->LocationCandidate.parse(sample.replace("}",",\"accuracyMeters\":-1}")));
    assertFalse(LocationCandidate.parse(sample).toString().contains("180"));
    assertTrue(drafts.cancel(auth,scope,op));
    var stream=new java.io.ByteArrayOutputStream();
    var fmt=new javax.sound.sampled.AudioFormat(8000,16,1,true,false);
    try(var input=new javax.sound.sampled.AudioInputStream(new java.io.ByteArrayInputStream(new byte[160]),fmt,80)) {
      javax.sound.sampled.AudioSystem.write(input,javax.sound.sampled.AudioFileFormat.Type.WAVE,stream);
    }
    byte[] bytes=stream.toByteArray();
    var hash=java.security.MessageDigest.getInstance("SHA-256");
    var sha=java.util.HexFormat.of().formatHex(hash.digest(bytes));
    var policy=new VoiceCandidate.Policy(256,10,java.util.Set.of(8000));
    assertThrows(IllegalArgumentException.class,()->VoiceCandidate.verify("audio/wav",bytes,sha,
        new VoiceCandidate.Policy(256,9,java.util.Set.of(8000))));
    var corrupt=bytes.clone();
    corrupt[20]=3;
    assertThrows(IllegalArgumentException.class,()->VoiceCandidate.verify("audio/wav",corrupt,
        java.util.HexFormat.of().formatHex(hash.digest(corrupt)),policy));
    UUID voice=UUID.randomUUID();
    assertEquals(10L,drafts.stage(auth,scope,voice,"audio/wav",bytes,sha,policy,java.time.Duration.ofMinutes(1)).millis());
    assertArrayEquals(bytes,drafts.playback(auth,scope,voice));
    assertThrows(DirectRestErrors.Failure.class,()->drafts.playback(other,scope,voice));
    assertTrue(drafts.cancel(auth,scope,voice));
    assertThrows(DirectRestErrors.Failure.class,()->drafts.playback(auth,scope,voice));
    try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
      var lang=java.util.Locale.ENGLISH;
      var disabled=new TranslationBoundary(host,TranslationProvider.disabled(),java.util.Set.of(lang),
          actor->true,executor,(actor,id)->fail(),java.time.Duration.ofSeconds(1));
      assertThrows(UnsupportedOperationException.class,()->disabled.translate(auth,scope,mid,lang,true));
      assertThrows(DirectRestErrors.Failure.class,()->disabled.translate(auth,scope,mid,lang,false));
      assertThrows(DirectRestErrors.Failure.class,()->disabled.translate(auth,scope,mid,java.util.Locale.JAPAN,true));
      var completed=new java.util.concurrent.atomic.AtomicInteger();
      var failing=new TranslationBoundary(host,new TranslationProvider(){
        public boolean available(){return true;}
        public String translate(String source,java.util.Locale target){throw new IllegalArgumentException(source);}
      },java.util.Set.of(lang),actor->true,executor,(actor,id)->completed.incrementAndGet(),java.time.Duration.ofSeconds(2));
      assertThrows(DirectRestErrors.Failure.class,()->failing.translate(other,scope,mid,lang,true));
      var error=assertThrows(IllegalStateException.class,()->failing.translate(auth,scope,mid,lang,true));
      assertNull(error.getCause());
      assertFalse(error.getMessage().contains("private source"));
      assertEquals(1,completed.get());
    }
  }
}
