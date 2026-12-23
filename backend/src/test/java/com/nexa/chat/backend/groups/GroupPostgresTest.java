package com.nexa.chat.backend.groups;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.conversation.*;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class GroupPostgresTest {
  @Container static PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", db::getJdbcUrl);
    r.add("spring.datasource.username", db::getUsername);
    r.add("spring.datasource.password", db::getPassword);
  }

  @TestConfiguration
  static class Adapters {
    @Bean
    @Primary
    GroupDirectory directory(JdbcTemplate jdbc) {
      return new GroupDirectory() {
        public void requireExistingUser(UUID u) {
          if (jdbc.queryForObject("select count(*) from users where id=?", Integer.class, u) == 0)
            throw new GroupProblem(422, "INELIGIBLE", "Unknown user");
        }

        public void requireEligibleInvitation(UUID a, UUID b) {
          requireExistingUser(a);
          requireExistingUser(b);
        }
      };
    }

    @Bean(destroyMethod = "close")
    TestJwtIssuer testJwtIssuer() throws IOException {
      return new TestJwtIssuer(Clock.systemUTC());
    }

    @Bean
    @Primary
    JwtDecoder decoder(TestJwtIssuer issuer) {
      return issuer.verifier();
    }
  }

  @Autowired GroupService service;
  @Autowired JdbcTemplate jdbc;
  @Autowired TestRestTemplate http;
  @Autowired TestJwtIssuer jwtIssuer;
  @Autowired PlatformTransactionManager transactionManager;
  UUID owner, invitee;

  @BeforeEach
  void seed() {
    jdbc.execute("TRUNCATE conversations,users CASCADE");
    owner = UUID.randomUUID();
    invitee = UUID.randomUUID();
    jdbc.update("insert into users(id) values (?),(?)", owner, invitee);
  }

  GroupContracts.Created create() {
    return service.create(
        owner, "integration-key-001", new GroupContracts.Create("Study", List.of(invitee)));
  }

  @Test
  void persistsAndRetryIsIdempotent() {
    var first = create();
    var second = create();
    assertEquals(first.group().conversation().id, second.group().conversation().id);
    assertEquals(1, jdbc.queryForObject("select count(*) from conversations", Integer.class));
    assertEquals(
        1, jdbc.queryForObject("select count(*) from conversation_members", Integer.class));
    assertEquals(1, service.list(owner, 0, 1).items().size());
    assertTrue(service.list(invitee, 0, 1).items().isEmpty());
  }

  @Test
  void acceptAndRejectPersistAtomically() {
    var created = create();
    UUID id = created.invitations().getFirst().id;
    service.respond(invitee, id, true);
    assertEquals(2, service.detail(invitee, created.group().conversation().id).memberCount());
    assertThrows(GroupProblem.class, () -> service.respond(invitee, id, true));
  }

  @Test
  void invalidInviteeRollsBackKeyAndConversation() {
    assertThrows(
        GroupProblem.class,
        () ->
            service.create(
                owner,
                "rollback-test-key",
                new GroupContracts.Create("Study", List.of(UUID.randomUUID()))));
    assertEquals(0, jdbc.queryForObject("select count(*) from group_creation_keys", Integer.class));
    assertEquals(0, jdbc.queryForObject("select count(*) from conversations", Integer.class));
  }

  @Test
  void duplicatePendingConstraint() {
    var i = create().invitations().getFirst();
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () ->
            jdbc.update(
                "insert into"
                    + " group_invitations(id,conversation_id,inviter_user_id,invitee_user_id,status,created_at)"
                    + " values (?,?,?,?,'PENDING',now())",
                UUID.randomUUID(),
                i.conversationId,
                owner,
                invitee));
  }

  @Test
  void memberInsertFailureRollsBackAcceptance() {
    var i = create().invitations().getFirst();
    jdbc.execute(
        "CREATE FUNCTION fail_member() RETURNS trigger AS $$ BEGIN IF NEW.role='MEMBER' THEN RAISE"
            + " EXCEPTION 'test failure'; END IF; RETURN NEW; END; $$ LANGUAGE plpgsql");
    jdbc.execute(
        "CREATE TRIGGER test_fail BEFORE INSERT ON conversation_members FOR EACH ROW EXECUTE"
            + " FUNCTION fail_member()");
    try {
      assertThrows(RuntimeException.class, () -> service.respond(invitee, i.id, true));
      assertEquals(
          "PENDING",
          jdbc.queryForObject(
              "select status from group_invitations where id=?", String.class, i.id));
      assertEquals(
          1, jdbc.queryForObject("select count(*) from conversation_members", Integer.class));
    } finally {
      jdbc.execute("DROP TRIGGER test_fail ON conversation_members");
      jdbc.execute("DROP FUNCTION fail_member()");
    }
  }

  @Test
  void restAuthPaginationAndValidation() {
    assertEquals(401, http.getForEntity("/api/v1/groups", String.class).getStatusCode().value());
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(jwtIssuer.token(owner));
    headers.set("Idempotency-Key", "rest-create-key-001");
    var result =
        http.exchange(
            "/api/v1/groups",
            HttpMethod.POST,
            new HttpEntity<>(new GroupContracts.Create("REST", List.of(invitee)), headers),
            GroupContracts.Created.class);
    assertEquals(201, result.getStatusCode().value());
    assertEquals(
        200,
        http.exchange(
                "/api/v1/groups?size=1", HttpMethod.GET, new HttpEntity<>(headers), String.class)
            .getStatusCode()
            .value());
    headers.setBearerAuth(jwtIssuer.token(invitee));
    assertEquals(
        404,
        http.exchange(
                "/api/v1/groups/" + result.getBody().group().conversation().id,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class)
            .getStatusCode()
            .value());
  }

  @Test
  void concurrentCreationWithSameKeyCreatesOneGroup() throws Exception {
    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
      var gate = new java.util.concurrent.CountDownLatch(1);
      java.util.concurrent.Callable<UUID> task =
          () -> {
            gate.await();
            return create().group().conversation().id;
          };
      var a = pool.submit(task);
      var b = pool.submit(task);
      gate.countDown();
      assertEquals(
          a.get(15, java.util.concurrent.TimeUnit.SECONDS),
          b.get(15, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(1, jdbc.queryForObject("select count(*) from conversations", Integer.class));
    }
  }

  @Test
  void concurrentAcceptanceCreatesOneMembership() throws Exception {
    UUID id = create().invitations().getFirst().id;
    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
      var gate = new java.util.concurrent.CountDownLatch(1);
      java.util.concurrent.Callable<String> task =
          () -> {
            gate.await();
            try {
              return service.respond(invitee, id, true).status;
            } catch (GroupProblem e) {
              return e.code;
            }
          };
      var a = pool.submit(task);
      var b = pool.submit(task);
      gate.countDown();
      assertEquals(
          Set.of("ACCEPTED", "INVITATION_PROCESSED"),
          Set.of(
              a.get(15, java.util.concurrent.TimeUnit.SECONDS),
              b.get(15, java.util.concurrent.TimeUnit.SECONDS)));
      assertEquals(
          2, jdbc.queryForObject("select count(*) from conversation_members", Integer.class));
    }
  }

  @ParameterizedTest(name = "first response accepts: {0}")
  @ValueSource(booleans = {true, false})
  void concurrentAcceptAndReject(boolean firstAccepts) throws Exception {
    var invitation = create().invitations().getFirst();
    String expectedStatus = firstAccepts ? "ACCEPTED" : "REJECTED";
    var tx = new TransactionTemplate(transactionManager);
    var contenderPid = new CompletableFuture<Integer>();
    var worker = Executors.newSingleThreadExecutor();
    try {
      Future<?> contender = tx.execute(status -> {
        Integer winnerPid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
        assertEquals(expectedStatus, service.respond(invitee, invitation.id, firstAccepts).status);
        Future<?> response = worker.submit(() -> {
          GroupProblem conflict =
              assertThrows(GroupProblem.class, () -> tx.executeWithoutResult(loser -> {
                jdbc.execute("SET LOCAL lock_timeout = '10s'");
                contenderPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                service.respond(invitee, invitation.id, !firstAccepts);
              }));
          assertEquals(409, conflict.status);
          assertEquals("INVITATION_PROCESSED", conflict.code);
        });
        // The first response still holds the row lock. PostgreSQL confirms the other
        // connection is blocked before this transaction is allowed to commit.
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(6), () -> {
          int waitingPid = contenderPid.get(5, TimeUnit.SECONDS);
          assertNotEquals(winnerPid, waitingPid);
          while (!Boolean.TRUE.equals(jdbc.queryForObject(
              "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, winnerPid, waitingPid))) {
            Thread.sleep(20);
          }
        });
        return response;
      });
      assertNotNull(contender);
      contender.get(10, TimeUnit.SECONDS);
    } finally {
      worker.shutdownNow();
      assertTrue(worker.awaitTermination(12, TimeUnit.SECONDS), "response worker did not settle");
    }

    assertEquals(expectedStatus, jdbc.queryForObject(
        "SELECT status FROM group_invitations WHERE id = ?", String.class, invitation.id));
    assertEquals(1, jdbc.queryForObject(
        "SELECT count(*) FROM group_invitations WHERE id = ? AND responded_at IS NOT NULL",
        Integer.class, invitation.id));
    assertEquals(firstAccepts ? List.of("MEMBER:ACTIVE") : List.of(), jdbc.queryForList(
        "SELECT role || ':' || status FROM conversation_members WHERE conversation_id = ? AND user_id = ?",
        String.class, invitation.conversationId, invitee));
  }

  @Test
  void moreThanOneBatchWithoutGroupMemberCap() {
    var group = create().group().conversation().id;
    List<UUID> people = new ArrayList<>();
    for (int n = 0; n < 101; n++) {
      UUID id = UUID.randomUUID();
      jdbc.update("insert into users(id) values (?)", id);
      people.add(id);
    }
    service.invite(owner, group, new GroupContracts.Invite(people.subList(0, 100)));
    service.invite(owner, group, new GroupContracts.Invite(people.subList(100, 101)));
    assertEquals(102, jdbc.queryForObject("select count(*) from group_invitations", Integer.class));
    assertTrue(service.outgoing(owner, group, 0, 30).hasNext());
    assertEquals(12, service.outgoing(owner, group, 3, 30).items().size());
    assertThrows(
        GroupProblem.class,
        () -> service.invite(owner, group, new GroupContracts.Invite(List.of(invitee))));
  }

  @Test
  void rejectionPersistsWithoutMembership() {
    var i = create().invitations().getFirst();
    service.respond(invitee, i.id, false);
    assertEquals(
        "REJECTED",
        jdbc.queryForObject("select status from group_invitations where id=?", String.class, i.id));
    assertEquals(
        1, jdbc.queryForObject("select count(*) from conversation_members", Integer.class));
  }

  @Test
  void onlyOwnerCanInspectAndSendInvitations() {
    var created = create();
    var group = created.group().conversation().id;
    service.respond(invitee, created.invitations().getFirst().id, true);
    assertEquals(
        403,
        assertThrows(GroupProblem.class, () -> service.outgoing(invitee, group, 0, 30)).status);
    assertEquals(
        403,
        assertThrows(
                GroupProblem.class,
                () -> service.invite(invitee, group, new GroupContracts.Invite(List.of(owner))))
            .status);
  }

  @ParameterizedTest
  @ValueSource(strings = {"ADMIN", "MEMBER"})
  void creationReplayRequiresCurrentOwnerToReadInvitations(String currentRole) {
    var group = create().group().conversation().id;
    jdbc.update(
        "update conversation_members set role=? where conversation_id=? and user_id=?",
        currentRole,
        group,
        owner);

    assertEquals(currentRole, service.detail(owner, group).myRole());
    var denied = assertThrows(GroupProblem.class, this::create);
    assertEquals(403, denied.status);
    assertEquals("FORBIDDEN", denied.code);
    assertEquals(1, jdbc.queryForObject("select count(*) from group_invitations", Integer.class));
  }

  @Test
  void restRosterPaginatesActiveRolesAndConcealsGroupAfterMembershipEnds() {
    var created = create();
    UUID group = created.group().conversation().id;
    UUID admin = UUID.randomUUID();
    jdbc.update("insert into users(id) values (?)", admin);
    jdbc.update(
        "insert into conversation_members(id,conversation_id,user_id,role,status,joined_at)"
            + " values (?,?,?,'ADMIN','ACTIVE',now())",
        UUID.randomUUID(), group, admin);
    String roster = "/api/v1/groups/" + group + "/members";

    assertEquals(404, getAs(invitee, roster).getStatusCode().value());
    service.respond(invitee, created.invitations().getFirst().id, true);

    for (var viewer : Map.of(owner, "OWNER", admin, "ADMIN", invitee, "MEMBER").entrySet()) {
      var detail = getAs(viewer.getKey(), "/api/v1/groups/" + group);
      assertEquals(200, detail.getStatusCode().value());
      assertEquals(viewer.getValue(), detail.getBody().path("myRole").asText());
    }
    Map<String, String> activeRoles = new HashMap<>();
    String memberToken = jwtIssuer.token(invitee);
    for (int page = 0; page < 3; page++) {
      var result = getWithToken(memberToken, roster + "?size=1&page=" + page);
      assertEquals(200, result.getStatusCode().value());
      var response = result.getBody();
      assertEquals(page, response.path("page").asInt());
      assertEquals(page < 2, response.path("hasNext").asBoolean());
      var items = response.path("items");
      assertEquals(1, items.size());
      var member = items.get(0);
      assertEquals("ACTIVE", member.path("status").asText());
      assertNull(activeRoles.put(member.path("userId").asText(), member.path("role").asText()));
    }
    assertEquals(
        Map.of(owner.toString(), "OWNER", admin.toString(), "ADMIN", invitee.toString(), "MEMBER"),
        activeRoles);
    assertEquals(400, getAs(admin, roster + "?size=101").getStatusCode().value());

    jdbc.update(
        "update conversation_members set status='REMOVED', left_at=now()"
            + " where conversation_id=? and user_id=?",
        group,
        invitee);
    var revoked = getWithToken(memberToken, roster);
    var missing = getAs(invitee, "/api/v1/groups/" + UUID.randomUUID() + "/members");
    assertEquals(404, revoked.getStatusCode().value());
    assertEquals(404, missing.getStatusCode().value());
    assertEquals("NOT_FOUND", revoked.getBody().path("code").asText());
    assertEquals(missing.getBody().path("message"), revoked.getBody().path("message"));
    assertTrue(getAs(invitee, "/api/v1/groups").getBody().path("items").isEmpty());
    var ownerRoster = getAs(owner, roster);
    assertEquals(200, ownerRoster.getStatusCode().value());
    assertEquals(2, ownerRoster.getBody().path("items").size());
  }

  @Test
  void signedIdentityControlsAccessAcrossAccountsAndExpiredTokenIsDenied() {
    UUID group = create().group().conversation().id;
    String path = "/api/v1/groups/" + group;
    String ownerToken = jwtIssuer.token(owner);
    String otherToken = jwtIssuer.token(invitee);
    assertEquals(200, getWithToken(ownerToken, path).getStatusCode().value());

    var otherHeaders = new HttpHeaders();
    otherHeaders.setBearerAuth(otherToken);
    otherHeaders.set("X-User-Id", owner.toString());
    assertEquals(
        404,
        http.exchange(
                path + "?userId=" + owner,
                HttpMethod.GET,
                new HttpEntity<>(otherHeaders),
                JsonNode.class)
            .getStatusCode().value());

    Instant expiredAt = Instant.now().minusSeconds(31);
    var expired =
        jwtIssuer.claims(owner, UUID.randomUUID())
            .issueTime(Date.from(expiredAt.minusSeconds(900)))
            .expirationTime(Date.from(expiredAt))
            .build();
    assertEquals(401, getWithToken(jwtIssuer.sign(expired), path).getStatusCode().value());
  }

  @Test
  void isolatedFlywayHistoryContainsExactlyTheSuccessfulV1() {
    var migrations =
        jdbc.queryForList(
            "select version, script, checksum, success from flyway_schema_history"
                + " where version is not null order by installed_rank");
    assertEquals(1, migrations.size());
    var v1 = migrations.getFirst();
    assertEquals("1", v1.get("version"));
    assertEquals("V1__shared_conversations_and_group_invitations.sql", v1.get("script"));
    assertNotNull(v1.get("checksum"));
    assertEquals(true, v1.get("success"));
    System.out.println("Isolated Flyway schema history: " + v1);
  }

  private ResponseEntity<JsonNode> getAs(UUID user, String uri) {
    return getWithToken(jwtIssuer.token(user), uri);
  }

  private ResponseEntity<JsonNode> getWithToken(String token, String uri) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(token);
    return http.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
  }

  @Test
  void rateLimitIsTransactionalAndShared() {
    for (int n = 0; n < 30; n++)
      service.create(owner, "rate-limit-test-" + n, new GroupContracts.Create("Budget", List.of()));
    assertEquals(
        429,
        assertThrows(
                GroupProblem.class,
                () ->
                    service.create(
                        owner,
                        "rate-limit-test-31",
                        new GroupContracts.Create("Budget", List.of())))
            .status);
    assertEquals(30, jdbc.queryForObject("select count(*) from conversations", Integer.class));
  }

  @Test
  void oversizedJsonBodyRejected() {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(jwtIssuer.token(owner));
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.set("Idempotency-Key", "oversized-body-key");
    assertEquals(
        413,
        http.exchange(
                "/api/v1/groups",
                HttpMethod.POST,
                new HttpEntity<>("{\"name\":\"" + "x".repeat(70000) + "\"}", headers),
                String.class)
            .getStatusCode()
            .value());
  }
}
