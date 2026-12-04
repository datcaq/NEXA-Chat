package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRealtimeRecipientAdmission.Result.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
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
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "nexa.auth.postgres-candidate.enabled=true",
    "nexa.privacy.postgres-candidate.enabled=true",
    "nexa.contacts.candidate.enabled=true",
    "nexa.groups.postgres-directory-candidate.enabled=true",
    "nexa.groups.relationship-invitations-candidate.enabled=true",
    "nexa.messaging.direct-rest.enabled=true",
    "nexa.messaging.realtime.host-candidate-enabled=true",
    "nexa.messaging.direct-rest.cursor-key-id=37",
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate"
})
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
@ActiveProfiles("direct-disposable-test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Day7FullE2ePostgresTest {
  private static final String CONTACTS = "/api/v1/contacts";
  private static final String GROUPS = "/api/v1/groups";
  @Autowired TestRestTemplate http;
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager manager;
  @Autowired PostgresRelationshipWriter writer;
  @Autowired PostgresHistoryVisibility visibility;
  @Autowired DirectRealtimeRecipientAdmission recipientAdmission;
  @Autowired JwtDecoder decoder;

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry registry) throws Exception {
    CombinedPersistentBackendPostgresTest.configure(registry);
  }

  @BeforeAll
  static void schema(@Autowired JdbcTemplate jdbc, @Autowired PlatformTransactionManager manager)
      throws Exception {
    assertTrue(jdbc.queryForObject("show server_version", String.class).startsWith("16.16"));
    CombinedPersistentBackendPostgresTest.applyDisposableSchema(jdbc, manager);
  }

  @AfterAll
  static void stop() throws Exception {
    CombinedPersistentBackendPostgresTest.stopJwks();
  }

  @Test
  void friendsJoinGroupExchangeDirectRestAndKeepOutsiderIsolated() throws Exception {
    Actor a = account("+12025551011"), b = account("+12025551012"), c = account("+12025551013");
    assertEquals(404, search(a, b).getStatusCode().value());
    discoverable(b);
    assertEquals(404, search(c, a).getStatusCode().value());
    assertEquals(404, search(b, a).getStatusCode().value());
    friend(a, b, c);
    var pair = AccountPair.of(a.id(), b.id());

    UUID group = createGroup(a, "Combined Day 7");
    String path = GROUPS + "/" + group;
    assertEquals(404, get(path, b).getStatusCode().value());
    assertEquals(404, invite(group, c, b).getStatusCode().value());
    discoverable(c);
    assertEquals(200, search(a, c).getStatusCode().value());
    assertEquals(404, invite(group, a, c).getStatusCode().value());
    UUID invitation = invitationId(invite(group, a, b));
    assertEquals(409, invite(group, a, b).getStatusCode().value());
    assertEquals(invitation.toString(),
        body(200, get("/api/v1/group-invitations", b)).required("items").get(0).required("id").asText());
    assertTrue(body(200, get("/api/v1/group-invitations", c)).required("items").isEmpty());
    assertEquals(404, resolveGroup(invitation, "accept", c).getStatusCode().value());

    for (Actor blocker : List.of(a, b)) {
      writer.block(pair, blocker.id());
      assertEquals(404, resolveGroup(invitation, "accept", b).getStatusCode().value());
      assertPending(invitation, group);
      writer.unblock(pair, blocker.id());
    }
    writer.setAccountEligibility(Map.of(b.id(), false));
    assertEquals(404, resolveGroup(invitation, "accept", b).getStatusCode().value());
    assertPending(invitation, group);
    writer.setAccountEligibility(Map.of(b.id(), true));

    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = requests.submit(() -> resolveGroup(invitation, "accept", b).getStatusCode().value());
      var second = requests.submit(() -> resolveGroup(invitation, "accept", b).getStatusCode().value());
      assertEquals(List.of(200, 409), List.of(
          first.get(12, TimeUnit.SECONDS), second.get(12, TimeUnit.SECONDS)).stream().sorted().toList());
    }
    assertEquals("ACCEPTED", status(invitation));
    assertEquals(2, members(group));
    assertEquals("OWNER", body(200, get(path, a)).required("myRole").asText());
    assertEquals("MEMBER", body(200, get(path, b)).required("myRole").asText());
    assertEquals(2, body(200, get(path + "/members", b)).required("items").size());
    assertEquals(403, invite(group, b, c).getStatusCode().value());
    assertEquals("NOT_FOUND", body(404, get(path + "/members", c)).required("code").asText());

    var facts = new PostgresRelationshipWriter.Disclosure(true, true, true, true);
    for (Actor actor : List.of(a, b)) {
      writer.setDisclosure(pair, actor.id(), facts);
      writer.setFreshOriginalPermission(pair, actor.id(), true);
    }
    var openedA = body(201, post("/api/v1/conversations/direct", a, Map.of("peerUserId", b.id())));
    var openedB = body(200, post("/api/v1/conversations/direct", b, Map.of("peerUserId", a.id())));
    UUID conversation = uuid(openedA, "id");
    assertEquals(conversation, uuid(openedB, "id"));
    assertEquals(conversation, uuid(body(200, get("/api/v1/conversations/" + conversation, a)), "id"));
    assertFalse(body(200, get("/api/v1/conversations?type=DIRECT", a)).required("items").isEmpty());
    assertFalse(body(200, get("/api/v1/conversations?type=DIRECT", b)).required("items").isEmpty());
    for (Actor actor : List.of(a, b)) {
      visibility.replace(pair, actor.id(), conversation, List.of(new Interval(1, Long.MAX_VALUE)));
    }
    String history = "/api/v1/conversations/" + conversation + "/messages";
    UUID key = UUID.randomUUID();
    body(201, send(history, a, uuid(openedA, "directAuthorityId"), key, "Day 7 message"));
    body(200, send(history, a, uuid(openedA, "directAuthorityId"), key, "Day 7 message"));
    body(201, send(history, b, uuid(openedB, "directAuthorityId"), UUID.randomUUID(), "Day 7 reply"));
    assertEquals(2, body(200, get(history, a)).required("items").size());
    assertEquals(2, body(200, get(history, b)).required("items").size());
    assertFalse(body(404, get(history, c)).has("items"));
    assertEquals(2, jdbc.queryForObject(
        "select count(*) from direct_text_messages where conversation_id=?", Integer.class, conversation));
    assertEquals(204, http.postForEntity("/api/v1/auth/logout",
        Map.of("refreshToken", a.refresh()), Void.class).getStatusCode().value());
    body(401, get(CONTACTS + "/friends", a));
    body(401, get(history, a));
    body(200, get(history, b));
    System.out.println("Day 7 A/B/C: Contacts friendship, Groups invite/accept, DIRECT bidirectional REST, logout isolation");
  }

  @Test
  void blockWriterSerializesWithAcceptAndOutageRollsBack() throws Exception {
    Actor a = account("+12025551021"), b = account("+12025551022"), c = account("+12025551023");
    discoverable(b);
    friend(a, b, c);
    UUID group = createGroup(a, "Blocked invitation race");
    UUID invitation = invitationId(invite(group, a, b));
    var pair = AccountPair.of(a.id(), b.id());
    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.block(pair, a.id());
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var result = requests.submit(() -> resolveGroup(invitation, "accept", b));
        System.out.printf("Groups C5 block writer pid=%d accept waiter=%d%n", holder, awaitBlocker(holder));
        return result;
      });
      assertEquals(404, pending.get(10, TimeUnit.SECONDS).getStatusCode().value());
    }
    assertPending(invitation, group);
    writer.unblock(pair, a.id());
    jdbc.execute("alter table nexa_relationship_candidate.user_discovery_settings rename to day7_unavailable_discovery");
    try {
      var outage = body(503, resolveGroup(invitation, "accept", b));
      assertEquals("DIRECTORY_UNAVAILABLE", outage.required("code").asText());
      assertPending(invitation, group);
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.day7_unavailable_discovery rename to user_discovery_settings");
    }
    assertEquals("REJECTED", body(200, resolveGroup(invitation, "reject", b)).required("status").asText());
    assertEquals("REJECTED", status(invitation));
    assertEquals(1, members(group));
  }

  @Test
  void logoutBeforeInvitationAdmissionRejectsPreviouslyVerifiedBearer() throws Exception {
    Actor a = account("+12025551031"), b = account("+12025551032"), c = account("+12025551033");
    discoverable(b);
    friend(a, b, c);
    var groupRequest = headers(a);
    groupRequest.set("Idempotency-Key", UUID.randomUUID().toString());
    var draft = Map.of("name", "Revoked invitee race", "inviteeUserIds", List.of(b.id()));
    var created = body(201, http.postForEntity(GROUPS, new HttpEntity<>(draft, groupRequest), JsonNode.class));
    UUID group = uuid(created.required("group").required("conversation"), "id");
    UUID invitation = uuid(created.required("invitations").get(0), "id");
    var replay = body(201, http.postForEntity(GROUPS, new HttpEntity<>(draft, groupRequest), JsonNode.class));
    assertEquals(invitation, uuid(replay.required("invitations").get(0), "id"));

    var pair = AccountPair.of(a.id(), b.id());
    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.setDisclosure(pair, a.id(), new PostgresRelationshipWriter.Disclosure(true, true, true, true));
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var accepted = requests.submit(() -> resolveGroup(invitation, "accept", b));
        int waiter = awaitBlocker(holder);
        assertEquals(204, http.postForEntity("/api/v1/auth/logout",
            Map.of("refreshToken", b.refresh()), Void.class).getStatusCode().value());
        System.out.printf("Groups C5 logout before admission: holder=%d accept waiter=%d%n", holder, waiter);
        return accepted;
      });
      assertEquals(401, pending.get(10, TimeUnit.SECONDS).getStatusCode().value());
    }
    assertPending(invitation, group);
    assertEquals(401, get("/api/v1/users/me", b).getStatusCode().value());
    assertEquals(200, get(GROUPS + "/" + group, a).getStatusCode().value());
  }

  @Test
  void recipientAdmissionUsesCurrentVisibilityAndLeavesGenerationToTheQueue() {
    var f = recipientFixture("+12025551041", "+12025551042", "+12025551043");
    var event = new java.util.ArrayList<DirectRealtimeRecipientAdmission.Delivery>();
    DirectRealtimeRecipientAdmission.RecipientQueue currentQueue = (user, session, generation, delivery) -> {
      if (!user.equals(f.b().id()) || !session.equals(f.recipient().sessionId()) || generation != 2) return false;
      if (!event.isEmpty()) return false;
      event.add(delivery);
      return true;
    };
    assertEquals(DENIED, recipientAdmission.enqueue(caller(f.c()), 2, f.conversation(), f.message(), currentQueue));
    assertEquals(NOT_ENQUEUED, recipientAdmission.enqueue(f.recipient(), 1, f.conversation(), f.message(), currentQueue));
    assertTrue(event.isEmpty());
    assertEquals(ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertEquals(f.message(), event.getFirst().messageId());
    assertEquals(f.a().id(), event.getFirst().senderId());
    assertEquals("Day 7 recipient fixture", event.getFirst().body());
    assertEquals(1L, event.getFirst().sequence());
    assertEquals(NOT_ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertEquals(1, event.size());
    long admittedRevision = event.removeFirst().historyRevision();
    visibility.replace(f.pair(), f.b().id(), f.conversation(), List.of(new Interval(2, 2)));
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    visibility.replace(f.pair(), f.b().id(), f.conversation(), List.of(new Interval(1, 1)));
    assertEquals(ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertTrue(event.removeFirst().historyRevision() > admittedRevision);
    writer.unfriend(f.pair());
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertTrue(event.isEmpty());
  }

  @Test
  void recipientAdmissionSerializesWithLogoutAndDoesNotDependOnSenderSession() throws Exception {
    var f = recipientFixture("+12025551051", "+12025551052", "+12025551053");
    var offered = new java.util.concurrent.atomic.AtomicInteger();
    DirectRealtimeRecipientAdmission.RecipientQueue queue = (user, session, generation, delivery) -> {
      offered.incrementAndGet();
      return true;
    };
    assertEquals(204, logout(f.a()));
    assertEquals(ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), queue));

    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.setDisclosure(f.pair(), f.b().id(), new PostgresRelationshipWriter.Disclosure(true, true, true, true));
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var result = requests.submit(() -> recipientAdmission.enqueue(
            f.recipient(), 2, f.conversation(), f.message(), queue));
        int waiter = awaitBlocker(holder);
        assertEquals(204, logout(f.b()));
        System.out.printf("Recipient C5 logout before enqueue: holder=%d waiter=%d%n", holder, waiter);
        return result;
      });
      assertEquals(DENIED, pending.get(10, TimeUnit.SECONDS));
    }
    assertEquals(1, offered.get());
    assertEquals(1, jdbc.queryForObject("select count(*) from direct_text_messages where id=?",
        Integer.class, f.message()));
  }

  @Test
  void recipientAdmissionFailsClosedOnBlockEligibilityOrUnavailableAuthority() throws Exception {
    var f = recipientFixture("+12025551061", "+12025551062", "+12025551063");
    DirectRealtimeRecipientAdmission.RecipientQueue prohibited = (user, session, generation, delivery) ->
        fail("No protected delivery should enter the queue");
    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.block(f.pair(), f.a().id());
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var result = requests.submit(() -> recipientAdmission.enqueue(
            f.recipient(), 2, f.conversation(), f.message(), prohibited));
        System.out.printf("Recipient C5 block before enqueue: holder=%d waiter=%d%n", holder, awaitBlocker(holder));
        return result;
      });
      assertEquals(DENIED, pending.get(10, TimeUnit.SECONDS));
    }
    writer.unblock(f.pair(), f.a().id());
    for (Actor blocker : List.of(f.a(), f.b())) {
      writer.block(f.pair(), blocker.id());
      assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited));
      writer.unblock(f.pair(), blocker.id());
    }
    writer.setAccountEligibility(Map.of(f.b().id(), false));
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited));
    writer.setAccountEligibility(Map.of(f.b().id(), true));
    jdbc.execute("alter table nexa_relationship_candidate.direct_history_intervals rename to day7_history_unavailable");
    try {
      assertEquals(UNAVAILABLE,
          recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited));
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.day7_history_unavailable rename to direct_history_intervals");
    }
    assertEquals(DENIED, new TransactionTemplate(manager).execute(status ->
        recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited)));
  }

  private RecipientFixture recipientFixture(String phoneA, String phoneB, String phoneC) {
    Actor a = account(phoneA), b = account(phoneB), c = account(phoneC);
    discoverable(b);
    friend(a, b, c);
    var pair = AccountPair.of(a.id(), b.id());
    var facts = new PostgresRelationshipWriter.Disclosure(true, true, true, true);
    for (Actor actor : List.of(a, b)) {
      writer.setDisclosure(pair, actor.id(), facts);
      writer.setFreshOriginalPermission(pair, actor.id(), true);
    }
    var opened = body(201, post("/api/v1/conversations/direct", a, Map.of("peerUserId", b.id())));
    UUID conversation = uuid(opened, "id");
    visibility.replace(pair, b.id(), conversation, List.of(new Interval(1, Long.MAX_VALUE)));
    String history = "/api/v1/conversations/" + conversation + "/messages";
    var sent = body(201, send(history, a, uuid(opened, "directAuthorityId"), UUID.randomUUID(),
        "Day 7 recipient fixture"));
    return new RecipientFixture(a, b, c, caller(b), pair, conversation, uuid(sent.required("message"), "messageId"));
  }

  private VerifiedCaller caller(Actor actor) {
    var auth = new JwtAuthenticationToken(decoder.decode(actor.bearer()), List.of());
    return assertDoesNotThrow(() -> java.util.Objects.requireNonNull(VerifiedCaller.fromAuthentication(auth)));
  }

  private int logout(Actor actor) {
    return http.postForEntity("/api/v1/auth/logout", Map.of("refreshToken", actor.refresh()), Void.class)
        .getStatusCode().value();
  }

  private record RecipientFixture(Actor a, Actor b, Actor c, VerifiedCaller recipient,
                                  AccountPair pair, UUID conversation, UUID message) {}


  private int awaitBlocker(int holder) {
    long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
    do {
      jdbc.execute("select pg_stat_clear_snapshot()");
      var waiters = jdbc.queryForList("""
          select pid from pg_stat_activity where ?=any(pg_blocking_pids(pid))
          """, Integer.class, holder);
      if (!waiters.isEmpty()) return waiters.getFirst();
      LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
    } while (System.nanoTime() < deadline);
    return fail("Expected an HTTP backend waiting for the relationship lock");
  }


  private Actor account(String phone) {
    UUID user = UUID.randomUUID();
    String password = UUID.randomUUID().toString();
    jdbc.update("insert into users(id) values (?)", user);
    jdbc.update("""
        insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled)
        values (?,?,?,true)
        """, user, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password));
    assertTrue(writer.registerAccountEligibility(user, true));
    var auth = body(200, http.postForEntity("/api/v1/auth/login",
        Map.of("phoneE164", phone, "password", password), JsonNode.class));
    var actor = new Actor(user, phone, auth.required("accessToken").asText(), auth.required("refreshToken").asText());
    assertEquals(user, uuid(body(200, get("/api/v1/users/me", actor)), "id"));
    return actor;
  }

  private void discoverable(Actor actor) {
    jdbc.update("insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable) values (?,true)",
        actor.id());
  }

  private ResponseEntity<JsonNode> search(Actor actor, Actor target) {
    return post(CONTACTS + "/search", actor, Map.of("phoneE164", target.phone()));
  }

  private void friend(Actor a, Actor b, Actor outsider) {
    assertEquals(b.id(), uuid(body(200, search(a, b)).required("person"), "id"));
    UUID key = UUID.randomUUID();
    String requests = CONTACTS + "/friend-requests";
    var input = Map.of("recipientId", b.id(), "operationId", key);
    assertEquals(key, uuid(body(200, post(requests, a, input)), "id"));
    assertEquals(key, uuid(body(200, post(requests, a, input)), "id"));
    assertEquals(key, uuid(body(200, get(requests + "/incoming", b)).get(0), "id"));
    assertTrue(body(200, get(requests + "/incoming", outsider)).isEmpty());
    body(404, post(requests + "/" + key + "/accept", outsider, null));
    assertEquals("ACCEPTED", body(200, post(requests + "/" + key + "/accept", b, null))
        .required("status").asText());
    assertEquals(b.id(), uuid(body(200, get(CONTACTS + "/friends", a)).get(0), "id"));
    assertEquals(a.id(), uuid(body(200, get(CONTACTS + "/friends", b)).get(0), "id"));
    assertTrue(body(200, get(CONTACTS + "/friends", outsider)).isEmpty());
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.friend_requests where id=? and status='ACCEPTED'
        """, Integer.class, key));
  }

  private UUID createGroup(Actor actor, String name) {
    HttpHeaders headers = headers(actor);
    headers.set("Idempotency-Key", UUID.randomUUID().toString());
    var result = http.postForEntity(GROUPS,
        new HttpEntity<>(Map.of("name", name, "inviteeUserIds", List.of()), headers), JsonNode.class);
    return uuid(body(201, result).required("group").required("conversation"), "id");
  }

  private ResponseEntity<JsonNode> invite(UUID group, Actor actor, Actor target) {
    return post(GROUPS + "/" + group + "/invitations", actor, Map.of("inviteeUserIds", List.of(target.id())));
  }

  private ResponseEntity<JsonNode> resolveGroup(UUID id, String action, Actor actor) {
    return post("/api/v1/group-invitations/" + id + "/" + action, actor, null);
  }

  private static UUID invitationId(ResponseEntity<JsonNode> response) {
    return uuid(body(200, response).get(0), "id");
  }

  private void assertPending(UUID invitation, UUID group) {
    assertEquals("PENDING", status(invitation));
    assertEquals(1, members(group));
    assertEquals(0, jdbc.queryForObject(
        "select count(*) from group_invitations where id=? and responded_at is not null", Integer.class, invitation));
  }

  private String status(UUID invitation) {
    return jdbc.queryForObject("select status from group_invitations where id=?", String.class, invitation);
  }

  private int members(UUID group) {
    return jdbc.queryForObject("""
        select count(*) from conversation_members where conversation_id=? and status='ACTIVE'
        """, Integer.class, group);
  }

  private ResponseEntity<JsonNode> send(String path, Actor actor, UUID grant, UUID key, String message) {
    var headers = headers(actor);
    headers.set(DirectRestContracts.AUTHORITY_HEADER, grant.toString());
    var request = new java.util.LinkedHashMap<String, Object>();
    request.put("type", "TEXT");
    request.put("body", message);
    request.put("clientMessageId", key);
    request.put("attachmentIds", List.of());
    request.put("replyToMessageId", null);
    return http.postForEntity(path, new HttpEntity<>(request, headers), JsonNode.class);
  }

  private ResponseEntity<JsonNode> get(String path, Actor actor) {
    return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(actor)), JsonNode.class);
  }

  private ResponseEntity<JsonNode> post(String path, Actor actor, Object payload) {
    return http.postForEntity(path, new HttpEntity<>(payload, headers(actor)), JsonNode.class);
  }

  private static HttpHeaders headers(Actor actor) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(actor.bearer());
    return headers;
  }

  private static JsonNode body(int status, ResponseEntity<JsonNode> response) {
    assertEquals(status, response.getStatusCode().value());
    return assertNotNullBody(response.getBody());
  }

  private static JsonNode assertNotNullBody(JsonNode body) {
    assertNotNull(body);
    return body;
  }

  private static UUID uuid(JsonNode body, String field) {
    return UUID.fromString(body.required(field).asText());
  }

  private record Actor(UUID id, String phone, String bearer, String refresh) {}
}
