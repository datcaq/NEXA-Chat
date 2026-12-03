package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose.OPEN;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.messaging.DirectMessagingService.Message;
import com.nexa.chat.backend.messaging.DirectMessagingService.Send;
import com.nexa.chat.backend.privacy.AtomicOriginalDisclosure;
import com.nexa.chat.backend.privacy.PostgresDirectAdmission;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import com.nexa.chat.backend.privacy.RelationshipAuthority;
import com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey;
import com.nexa.chat.backend.security.SessionAuthority;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.containers.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "nexa.auth.postgres-candidate.enabled=true",
    "nexa.privacy.postgres-candidate.enabled=true",
    "nexa.groups.postgres-directory-candidate.enabled=true",
    "nexa.messaging.direct-rest.enabled=true",
    "nexa.messaging.direct-rest.cursor-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "nexa.messaging.direct-rest.cursor-key-id=37",
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate"
})
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ActiveProfiles("direct-disposable-test")
@Import(CombinedPersistentBackendPostgresTest.ConflictHooks.class)
class CombinedPersistentBackendPostgresTest extends DirectRestPostgresTest {
  private static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine")
      .withDatabaseName("nexa_direct_combined_disposable");
  private static final String PASSWORD = "disposable-combined-password";
  private static final String ISSUER = "urn:nexa:combined-persistent-test";
  private static final String KEY_ID = "combined-persistent-test";
  private static HttpsServer jwks;
  private static Path privateKey;
  private static Path publicKey;

  @Autowired TestRestTemplate http;
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager manager;
  @Autowired JwtDecoder decoder;
  @Autowired SessionAuthority sessions;
  @Autowired RelationshipAuthority authority;
  @Autowired PostgresRelationshipWriter writer;
  @Autowired PostgresHistoryVisibility visibility;
  @Autowired AtomicOriginalDisclosure atomic;
  @Autowired PostgresDirectAdmission admission;
  @Autowired RequestMappingHandlerMapping mappings;
  @Autowired ConflictBarrier conflictBarrier;
  @LocalServerPort int port;
  private Map<String, String> wireFixture;
  private int fixtureIndex;

  private TransactionTemplate transaction;
  private DirectMessageStore storage;

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry registry) throws Exception {
    DB.start();
    var keyPair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
    privateKey = pem("PRIVATE KEY", keyPair.getPrivate().getEncoded());
    publicKey = pem("PUBLIC KEY", keyPair.getPublic().getEncoded());
    var keyStore = KeyStore.getInstance("PKCS12");
    char[] password = System.getenv("NEXA_DISPOSABLE_TLS_PASSWORD").toCharArray();
    try (var input = Files.newInputStream(Path.of(System.getenv("NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE")))) {
      keyStore.load(input, password);
    }
    var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keyManagers.init(keyStore, password);
    java.util.Arrays.fill(password, '\0');
    var context = SSLContext.getInstance("TLS");
    context.init(keyManagers.getKeyManagers(), null, null);
    byte[] response = new JWKSet(new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
        .keyID(KEY_ID).algorithm(JWSAlgorithm.RS256).build()).toString().getBytes(StandardCharsets.UTF_8);
    jwks = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    jwks.setHttpsConfigurator(new HttpsConfigurator(context));
    jwks.createContext("/jwks", exchange -> {
      try (exchange) {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
      }
    });
    jwks.start();
    registry.add("spring.datasource.url", DB::getJdbcUrl);
    registry.add("spring.datasource.username", DB::getUsername);
    registry.add("spring.datasource.password", DB::getPassword);
    registry.add("NEXA_AUTH_ISSUER", () -> ISSUER);
    registry.add("NEXA_AUTH_SIGNING_KID", () -> KEY_ID);
    registry.add("NEXA_AUTH_PRIVATE_KEY_FILE", privateKey::toString);
    registry.add("NEXA_AUTH_PUBLIC_KEY_FILE", publicKey::toString);
    registry.add("NEXA_AUTH_JWK_SET_URI", () -> "https://127.0.0.1:" + jwks.getAddress().getPort() + "/jwks");
  }

  @AfterAll
  static void stopJwks() throws Exception {
    if (jwks != null) jwks.stop(0);
    DB.stop();
    if (privateKey != null) Files.deleteIfExists(privateKey);
    if (publicKey != null) Files.deleteIfExists(publicKey);
  }

  @BeforeAll
  void applyDisposableSchema() throws Exception {
    String auth = new ClassPathResource("auth-schema/schema-candidate.sql").getContentAsString(StandardCharsets.UTF_8);
    String privacy = new ClassPathResource("db/relationship-candidate/schema-candidate.sql")
        .getContentAsString(StandardCharsets.UTF_8);
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.execute(auth);
      jdbc.execute(privacy);
    });
  }

  @BeforeEach
  void useHostDatabase() {
    assertTrue(jdbc.queryForObject("show server_version", String.class).startsWith("16.16"));
    transaction = new TransactionTemplate(manager);
    storage = new DirectMessageStore(jdbc);
    wireFixture = null;
  }

  @Test
  void realAuthAndGroupsAclShareTheDatabaseWithPersistentDirectAuthority() {
    Actor a = login("+12025550901");
    Actor b = login("+12025550902");
    Actor c = login("+12025550903");
    for (Actor actor : List.of(a, b, c)) {
      assertEquals(actor.user().toString(), ok(get("/api/v1/users/me", actor)).required("id").asText());
      assertTrue(sessions.isCurrent(actor.user(), actor.caller().sessionId()));
    }
    UUID group = seedGroup(a, b);
    for (Actor member : List.of(a, b)) {
      assertEquals(200, get("/api/v1/groups/" + group, member).getStatusCode().value());
    }
    assertEquals(404, get("/api/v1/groups/" + group, c).getStatusCode().value());

    Opened direct = open(a, b);
    assertEquals(direct.conversation(), open(a, b).conversation());
    UUID key = UUID.randomUUID();
    Message message = transaction.execute(status -> create(a, direct, key));
    var evidence = evidence(direct, message);
    assertEquals(ALLOWED, admission.admit(a.caller(), PostgresDirectAdmission.Outcome.CREATED, evidence, message.text()));
    assertEquals(ALLOWED, admission.admit(a.caller(), PostgresDirectAdmission.Outcome.REPLAYED, evidence, message.text()));
    assertEquals(DENIED, admission.admit(c.caller(), PostgresDirectAdmission.Outcome.REPLAYED, evidence, message.text()));
    assertThrows(AtomicOriginalDisclosure.Denied.class,
        () -> transaction.execute(status -> create(c, direct, UUID.randomUUID())));
    assertEquals(1, messages(direct));
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_operation_disclosures where message_id=?
        """, Integer.class, message.id()));

    visibility.replace(direct.pair(), b.user(), direct.conversation(), List.of(new Interval(1, 3)));
    var before = transaction.execute(status -> visibility.read(b.caller(), direct.pair(), direct.conversation(), 1))
        .orElseThrow();
    assertEquals(List.of(new Interval(1, 1)), before.intervals());
    writer.setDisclosure(direct.pair(), a.user(), new PostgresRelationshipWriter.Disclosure(true, true, false, true));
    assertEquals(before, transaction.execute(status ->
        visibility.read(b.caller(), direct.pair(), direct.conversation(), 1)).orElseThrow());
    assertTrue(transaction.execute(status ->
        visibility.read(c.caller(), direct.pair(), direct.conversation(), 1)).isEmpty());

    for (Actor blocker : List.of(a, b)) {
      writer.block(direct.pair(), blocker.user());
      assertEquals(DENIED, openVerdict(a, direct.pair()));
      writer.unblock(direct.pair(), blocker.user());
    }
    writer.setAccountEligibility(Map.of(b.user(), false));
    assertEquals(DENIED, openVerdict(a, direct.pair()));
    assertTrue(mappings.getHandlerMethods().values().stream()
        .anyMatch(handler -> handler.getBeanType().equals(DirectMessagingController.class)));
  }

  @Test
  void httpLogoutWaitsForAtomicSendAndFinalAdmissionDeniesWithoutDeletingIt() throws Exception {
    Actor a = login("+12025550911");
    Actor b = login("+12025550912");
    var direct = open(a, b);
    var blocker = new CompletableFuture<Integer>();
    var release = new CountDownLatch(1);
    try (var workers = Executors.newFixedThreadPool(2)) {
      var send = workers.submit(() -> transaction.execute(status -> {
        Message message = create(a, direct, UUID.randomUUID());
        int pid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        System.out.printf("Combined atomic send pid=%d xid=%s%n", pid,
            jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
        blocker.complete(pid);
        await(release);
        return message;
      }));
      try {
        int sender = blocker.get(8, TimeUnit.SECONDS);
        var logout = workers.submit(() -> http.postForEntity("/api/v1/auth/logout",
            Map.of("refreshToken", a.refresh()), JsonNode.class));
        long deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        List<Integer> waiters = List.of();
        while (waiters.isEmpty() && System.nanoTime() < deadline) {
          waiters = jdbc.queryForList("""
              select pid from pg_stat_activity where ?=any(pg_blocking_pids(pid))
              """, Integer.class, sender);
          if (waiters.isEmpty()) Thread.sleep(20);
        }
        assertFalse(waiters.isEmpty(), "Expected HTTP logout to wait on PostgreSQL");
        System.out.printf("Combined HTTP logout waiter=%d blocker=%d%n", waiters.getFirst(), sender);
        release.countDown();
        Message committed = send.get(8, TimeUnit.SECONDS);
        assertEquals(204, logout.get(8, TimeUnit.SECONDS).getStatusCode().value());
        assertEquals(401, get("/api/v1/users/me", a).getStatusCode().value());
        assertFalse(sessions.isCurrent(a.user(), a.caller().sessionId()));
        assertEquals(DENIED, admission.admit(a.caller(), PostgresDirectAdmission.Outcome.CREATED,
            evidence(direct, committed), committed.text()));
        assertEquals(1, messages(direct));
      } finally {
        release.countDown();
      }
    }
  }

  @Override
  protected String required(String suffix) {
    return switch (suffix) {
      case "HTTP_URL" -> "http://127.0.0.1:" + port;
      case "JDBC_URL" -> "jdbc:postgresql://127.0.0.1:" + DB.getMappedPort(5432) + "/" + DB.getDatabaseName();
      case "DB_USER" -> DB.getUsername();
      case "DB_PASSWORD" -> DB.getPassword();
      default -> {
        if (wireFixture == null) seedWireFixture();
        yield java.util.Objects.requireNonNull(wireFixture.get(suffix), suffix);
      }
    };
  }

  private void seedWireFixture() {
    String prefix = "+12025551" + ++fixtureIndex;
    String a = prefix + "01", b = prefix + "02", c = prefix + "03";
    UUID first = provision(a), second = provision(b);
    provision(c);
    seedPair(first, second);
    UUID group = seedGroup(first, null);
    wireFixture = Map.of("A_PHONE", a, "B_PHONE", b, "C_PHONE", c, "A_PASSWORD", PASSWORD,
        "B_PASSWORD", PASSWORD, "C_PASSWORD", PASSWORD, "GROUP_ID", group.toString());
  }

  private AccountPair seedPair(UUID first, UUID second) {
    AccountPair pair = AccountPair.of(first, second);
    var all = new PostgresRelationshipWriter.Disclosure(true, true, true, true);
    for (UUID actor : List.of(first, second)) {
      writer.setDisclosure(pair, actor, all);
      writer.grantConsent(pair, actor);
      writer.setFreshOriginalPermission(pair, actor, true);
    }
    return pair;
  }

  @Override
  protected void allowHistory(UUID actor, UUID conversation) {
    visibility.replace(storage.findPair(conversation).orElseThrow(), actor, conversation,
        List.of(new Interval(1, Long.MAX_VALUE)));
  }

  @Test
  void httpConflictRetirementConcealsProofAndPreservesTheOriginal() throws Exception {
    Actor a = login("+12025550801"), b = login("+12025550802"), c = login("+12025550803");
    var original = wireOpen(a, b);
    var requested = wireOpen(a, c);
    UUID key = UUID.randomUUID();
    var committed = wireSend(a, original, key, "original visible only to AB");
    assertEquals(201, committed.getStatusCode().value());
    assertEquals(409, wireSend(a, requested, key, "cross-scope").getStatusCode().value());
    var concealed = conflictAfterPause(a, requested, key, () -> {
      transaction.executeWithoutResult(status -> {
        writer.retireGrant(requested.pair(), a.user(), requested.grant());
        System.out.printf("DIRECT HTTP requested retirement xid=%s%n",
            jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
      });
      assertEquals("RETIRED", jdbc.queryForObject("""
          select lifecycle from nexa_relationship_candidate.direct_authority_grants where id=?
          """, String.class, requested.grant().id()));
    });
    assertConcealedConflict(concealed);
    assertEquals(1, messages(original));
    UUID originalMessage = UUID.fromString(
        committed.getBody().required("message").required("messageId").asText());
    assertEquals("original visible only to AB", jdbc.queryForObject("""
        select payload from direct_text_messages where id=? and conversation_id=? and client_message_id=?
        """, String.class, originalMessage, original.conversation(), key));
    assertEquals(0, messages(requested));
    assertEquals(404, get(messagesPath(original), c).getStatusCode().value());

    var renewed = wireOpen(a, c);
    assertEquals(409, wireSend(a, renewed, key, "cross-scope").getStatusCode().value());
    var originalHidden = conflictAfterPause(a, renewed, key, () -> {
      transaction.executeWithoutResult(status -> {
        assertTrue(writer.revokeOriginalDisclosure(original.pair(), a.user(), originalMessage, original.grant()));
        System.out.printf("DIRECT HTTP original disclosure revocation xid=%s%n",
            jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
      });
      assertEquals("ACTIVE", jdbc.queryForObject("""
          select lifecycle from nexa_relationship_candidate.direct_authority_grants where id=?
          """, String.class, renewed.grant().id()));
    });
    assertConcealedConflict(originalHidden);
    assertEquals(1, messages(original));
  }

  private ResponseEntity<JsonNode> conflictAfterPause(Actor actor, Opened requested, UUID key, Runnable change)
      throws Exception {
    var pause = conflictBarrier.arm(key);
    try (var workers = Executors.newFixedThreadPool(1)) {
      var response = workers.submit(() -> wireSend(actor, requested, key, "cross-scope"));
      try {
        assertTrue(pause.reached().await(8, TimeUnit.SECONDS));
        change.run();
      } finally {
        conflictBarrier.release(key, pause);
      }
      return response.get(8, TimeUnit.SECONDS);
    }
  }

  private static void assertConcealedConflict(ResponseEntity<JsonNode> concealed) {
    assertEquals(404, concealed.getStatusCode().value());
    assertEquals("NOT_FOUND", concealed.getBody().required("code").asText());
    assertTrue(concealed.getBody().required("details").isNull());
    assertFalse(concealed.getBody().has("messageId"));
    assertFalse(concealed.getBody().toString().contains("original visible only to AB"));
  }

  @Test
  void httpHistoryFencesWatermarkVisibilityAndCursorScope() {
    Actor a = login("+12025550811"), b = login("+12025550812"), c = login("+12025550813");
    var direct = wireOpen(a, b);
    var alternate = wireOpen(b, c);
    allowHistory(a.user(), direct.conversation());
    visibility.replace(direct.pair(), b.user(), direct.conversation(),
        List.of(new Interval(1, 1), new Interval(3, Long.MAX_VALUE)));
    allowHistory(b.user(), alternate.conversation());
    assertEquals(200, get("/api/v1/conversations/" + direct.conversation(), a).getStatusCode().value());
    assertEquals(404, get("/api/v1/conversations/" + direct.conversation(), c).getStatusCode().value());
    for (int i = 1; i <= 3; i++) {
      assertEquals(201, wireSend(a, direct, UUID.randomUUID(), "sequence " + i).getStatusCode().value());
    }
    String page = messagesPath(direct) + "?limit=1";
    var newest = ok(get(page, b));
    assertEquals(3, newest.required("items").get(0).required("serverSequence").asLong());
    String cursor = newest.required("nextCursor").asText();
    String next = "&cursor=" + cursor;
    assertEquals(400, get(page + next, a).getStatusCode().value());
    assertEquals(400, get(messagesPath(alternate) + "?limit=1" + next, b).getStatusCode().value());
    byte[] ciphertext = Base64.getUrlDecoder().decode(cursor);
    ciphertext[ciphertext.length - 1] ^= 1;
    assertInvalidCursor(page, b, ciphertext);
    byte[] unknownKey = Base64.getUrlDecoder().decode(cursor);
    java.nio.ByteBuffer.wrap(unknownKey).putInt(1, 38);
    assertInvalidCursor(page, b, unknownKey);
    writer.setDisclosure(direct.pair(), a.user(), new PostgresRelationshipWriter.Disclosure(true, true, false, true));
    assertEquals(201, wireSend(a, direct, UUID.randomUUID(), "outside watermark").getStatusCode().value());
    var older = ok(get(page + next, b));
    assertEquals(1, older.required("items").size());
    assertEquals(1, older.required("items").get(0).required("serverSequence").asLong());
    assertTrue(older.required("nextCursor").isNull());
    visibility.replace(direct.pair(), b.user(), direct.conversation(), List.of(new Interval(3, 4)));
    var stale = get(page + next, b);
    assertEquals(409, stale.getStatusCode().value());
    assertEquals("MEMBERSHIP_CHANGED", stale.getBody().required("code").asText());
  }

  private void assertInvalidCursor(String page, Actor actor, byte[] mutated) {
    var encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(mutated);
    var rejected = get(page + "&cursor=" + encoded, actor);
    assertEquals(400, rejected.getStatusCode().value());
    assertEquals("INVALID_CURSOR", rejected.getBody().required("code").asText());
  }

  @Test
  void day7CreatesAndListsGroupWithRealAccountsAndIsolatesOtherUsers() {
    Actor a = login("+12025550701"), b = login("+12025550702"), c = login("+12025550703");
    var createHeaders = headers(a);
    createHeaders.set("Idempotency-Key", UUID.randomUUID().toString());
    var create = new HttpEntity<>(Map.of("name", "Day 7 group", "inviteeUserIds", List.of()), createHeaders);
    var created = http.postForEntity("/api/v1/groups", create, JsonNode.class);
    assertEquals(201, created.getStatusCode().value());
    var group = created.getBody().required("group");
    String groupId = group.required("conversation").required("id").asText();
    String path = "/api/v1/groups/" + groupId;
    assertEquals("OWNER", group.required("myRole").asText());
    assertEquals(a.user().toString(),
        created.getBody().required("creatorMembership").required("userId").asText());
    var replay = http.postForEntity("/api/v1/groups", create, JsonNode.class);
    assertEquals(201, replay.getStatusCode().value());
    for (JsonNode summary : List.of(replay.getBody().required("group"), ok(get(path, a)),
        ok(get("/api/v1/groups", a)).required("items").get(0))) {
      assertEquals(groupId, summary.required("conversation").required("id").asText());
      assertEquals("Day 7 group", summary.required("conversation").required("title").asText());
      assertEquals("OWNER", summary.required("myRole").asText());
      assertEquals(1, summary.required("memberCount").asInt());
    }
    assertEquals(1, jdbc.queryForObject("""
        SELECT count(*) FROM conversation_members WHERE conversation_id=? AND user_id=?
        AND role='OWNER' AND status='ACTIVE'
        """, Integer.class, UUID.fromString(groupId), a.user()));

    for (Actor outsider : List.of(b, c)) {
      assertTrue(ok(get("/api/v1/groups", outsider)).required("items").isEmpty());
      assertEquals(404, get(path, outsider).getStatusCode().value());
      assertEquals(404, get(path + "/members", outsider).getStatusCode().value());
    }
    var invite = http.postForEntity(path + "/invitations",
        new HttpEntity<>(Map.of("inviteeUserIds", List.of(b.user())), headers(a)), JsonNode.class);
    assertEquals(503, invite.getStatusCode().value());
    assertEquals("DIRECTORY_UNAVAILABLE", invite.getBody().required("code").asText());
    assertEquals(0, jdbc.queryForObject("""
        SELECT count(*) FROM group_invitations WHERE conversation_id=?
        """, Integer.class, UUID.fromString(groupId)));

    Opened direct = wireOpen(a, b);
    var directDenial = get(messagesPath(direct), c);
    assertEquals(404, directDenial.getStatusCode().value());
    assertEquals("NOT_FOUND", directDenial.getBody().required("code").asText());
    assertFalse(directDenial.getBody().has("items"));

    writer.setAccountEligibility(Map.of(a.user(), false));
    createHeaders.set("Idempotency-Key", UUID.randomUUID().toString());
    var denied = http.postForEntity("/api/v1/groups", create, JsonNode.class);
    assertEquals(404, denied.getStatusCode().value());
    assertEquals(1, jdbc.queryForObject(
        """
        SELECT count(*) FROM conversation_members m JOIN conversations c ON c.id=m.conversation_id
        WHERE m.user_id=? AND c.type='GROUP'
        """, Integer.class, a.user()));
  }


  @Test
  void day7OnlyVerifiedInviteeCanRejectAndAcceptanceFailsClosedWithoutTv1Policy() {
    Actor a = login("+12025550711"), b = login("+12025550712"), c = login("+12025550713");
    UUID group = seedGroup(a.user(), null);
    UUID invitation = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO group_invitations(id,conversation_id,inviter_user_id,invitee_user_id,status,created_at)
        VALUES (?,?,?,?,'PENDING',statement_timestamp())
        """, invitation, group, a.user(), b.user());
    String path = "/api/v1/group-invitations/" + invitation;
    assertEquals(404, http.postForEntity(path + "/reject", new HttpEntity<>(headers(c)), JsonNode.class)
        .getStatusCode().value());
    var accept = http.postForEntity(path + "/accept", new HttpEntity<>(headers(b)), JsonNode.class);
    assertEquals(503, accept.getStatusCode().value());
    assertEquals("DIRECTORY_UNAVAILABLE", accept.getBody().required("code").asText());
    assertEquals("PENDING", jdbc.queryForObject(
        "SELECT status FROM group_invitations WHERE id=?", String.class, invitation));
    assertEquals(404, get("/api/v1/groups/" + group, b).getStatusCode().value());
    var reject = http.postForEntity(path + "/reject", new HttpEntity<>(headers(b)), JsonNode.class);
    assertEquals(200, reject.getStatusCode().value());
    assertEquals("REJECTED", jdbc.queryForObject(
        "SELECT status FROM group_invitations WHERE id=? AND responded_at IS NOT NULL", String.class, invitation));
    assertEquals(1, jdbc.queryForObject(
        "SELECT count(*) FROM conversation_members WHERE conversation_id=?", Integer.class, group));
  }

  @Test
  void resourceServerReturns503ForSessionDatabaseOutageAnd401ForInvalidToken() {
    Actor a = login("+12025550821"), b = login("+12025550822");
    String group = "/api/v1/groups/" + seedGroup(a.user(), b.user());
    String direct = "/api/v1/conversations?type=DIRECT";
    assertEquals(200, get(group, a).getStatusCode().value());
    jdbc.execute("alter table nexa_auth_candidate.sessions rename to d413_unavailable_sessions");
    try {
      for (String path : List.of(group, direct)) {
        var outage = get(path, a);
        assertEquals(503, outage.getStatusCode().value());
        assertTrue(outage.getHeaders().getCacheControl() != null
            && List.of(outage.getHeaders().getCacheControl().split("\\s*,\\s*")).contains("no-store"));
        assertEquals("AUTHORITY_UNAVAILABLE", outage.getBody().required("code").asText());
      }
      var headers = new HttpHeaders();
      String[] parts = a.bearer().split("[.]");
      byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
      signature[0] ^= 1;
      parts[2] = Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
      headers.setBearerAuth(String.join(".", parts));
      assertEquals(401, http.exchange(direct, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class)
          .getStatusCode().value());
    } finally {
      jdbc.execute("alter table nexa_auth_candidate.d413_unavailable_sessions rename to sessions");
    }
    assertEquals(200, get(group, a).getStatusCode().value());
  }

  private Opened wireOpen(Actor actor, Actor peer) {
    var pair = seedPair(actor.user(), peer.user());
    var result = http.exchange("/api/v1/conversations/direct", HttpMethod.POST,
        new HttpEntity<>(Map.of("peerUserId", peer.user()), headers(actor)), JsonNode.class);
    assertTrue(result.getStatusCode().value() == 201 || result.getStatusCode().value() == 200,
        () -> String.valueOf(result.getBody()));
    UUID conversation = UUID.fromString(result.getBody().required("id").asText());
    UUID grantId = UUID.fromString(result.getBody().required("directAuthorityId").asText());
    long generation = jdbc.queryForObject("""
        select generation from nexa_relationship_candidate.direct_authority_grants where id=?
        """, Long.class, grantId);
    return new Opened(pair, conversation, new GrantKey(grantId, generation));
  }

  private ResponseEntity<JsonNode> wireSend(Actor actor, Opened conversation, UUID key, String text) {
    HttpHeaders headers = headers(actor);
    headers.set(DirectRestContracts.AUTHORITY_HEADER, conversation.grant().id().toString());
    var body = new java.util.LinkedHashMap<String, Object>();
    body.put("type", "TEXT");
    body.put("clientMessageId", key);
    body.put("body", text);
    body.put("attachmentIds", List.of());
    body.put("replyToMessageId", null);
    return http.exchange(messagesPath(conversation), HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
  }

  private static HttpHeaders headers(Actor actor) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(actor.bearer());
    return headers;
  }

  private static String messagesPath(Opened conversation) {
    return "/api/v1/conversations/" + conversation.conversation() + "/messages";
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class ConflictHooks {
    @Bean ConflictBarrier conflictBarrier() { return new ConflictBarrier(); }
  }

  static final class ConflictBarrier implements DirectRestRuntimeConfiguration.TestConflictPause {
    record Pause(CountDownLatch reached, CountDownLatch release) {}
    private final java.util.concurrent.ConcurrentMap<UUID, Pause> pending =
        new java.util.concurrent.ConcurrentHashMap<>();

    Pause arm(UUID key) {
      var pause = new Pause(new CountDownLatch(1), new CountDownLatch(1));
      assertNull(pending.putIfAbsent(key, pause));
      return pause;
    }

    @Override public void accept(Send operation) {
      var pause = pending.get(operation.clientMessageId());
      if (pause == null) return;
      assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
      pause.reached().countDown();
      await(pause.release());
    }

    void release(UUID key, Pause pause) {
      pending.remove(key, pause);
      pause.release().countDown();
    }
  }

  private UUID provision(String phone) {
    UUID user = UUID.randomUUID();
    jdbc.update("INSERT INTO users(id) VALUES (?)", user);
    jdbc.update("""
        INSERT INTO nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled)
        VALUES (?,?,?,true)
        """, user, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(PASSWORD));
    assertTrue(writer.registerAccountEligibility(user, true));
    return user;
  }

  private Actor login(String phone) {
    UUID user = provision(phone);
    var auth = ok(http.postForEntity("/api/v1/auth/login",
        Map.of("phoneE164", phone, "password", PASSWORD), JsonNode.class));
    String token = auth.required("accessToken").asText();
    var verified = VerifiedCaller.fromAuthentication(new JwtAuthenticationToken(decoder.decode(token), List.of()));
    assertNotNull(verified);
    assertEquals(user, verified.userId());
    assertEquals(auth.required("sessionId").asText(), verified.sessionId().toString());
    return new Actor(user, token, auth.required("refreshToken").asText(), verified);
  }

  private UUID seedGroup(Actor owner, Actor member) {
    return seedGroup(owner.user(), member.user());
  }

  private UUID seedGroup(UUID owner, UUID member) {
    UUID group = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO conversations(id,type,title,created_at,updated_at)
        VALUES (?,'GROUP','Persistent ACL',statement_timestamp(),statement_timestamp())
        """, group);
    jdbc.update("""
        INSERT INTO conversation_members(id,conversation_id,user_id,role,status,joined_at)
        VALUES (?,?,?,'OWNER','ACTIVE',statement_timestamp())
        """, UUID.randomUUID(), group, owner);
    if (member != null) {
      jdbc.update("""
          INSERT INTO conversation_members(id,conversation_id,user_id,role,status,joined_at)
          VALUES (?,?,?,'MEMBER','ACTIVE',statement_timestamp())
          """, UUID.randomUUID(), group, member);
    }
    return group;
  }

  private Opened open(Actor actor, Actor peer) {
    var pair = AccountPair.of(actor.user(), peer.user());
    var all = new PostgresRelationshipWriter.Disclosure(true, true, true, true);
    writer.setDisclosure(pair, actor.user(), all);
    writer.setDisclosure(pair, peer.user(), all);
    writer.grantConsent(pair, actor.user());
    writer.setFreshOriginalPermission(pair, actor.user(), true);
    return transaction.execute(status -> {
      storage.limitLockWait();
      storage.lockAuthority(pair);
      assertEquals(ALLOWED, authority.decide(actor.caller(), new RelationshipAuthority.Query(pair, OPEN, null, null)).verdict());
      UUID conversation = storage.findConversation(pair).orElseGet(() -> storage.createConversation(pair));
      var grant = writer.issueForOpen(pair, actor.user(), actor.caller().sessionId()).orElseThrow();
      return new Opened(pair, conversation, grant);
    });
  }

  private RelationshipAuthority.Verdict openVerdict(Actor actor, AccountPair pair) {
    return transaction.execute(status -> {
      storage.lockAuthority(pair);
      return authority.decide(actor.caller(), new RelationshipAuthority.Query(pair, OPEN, null, null)).verdict();
    });
  }

  private Message create(Actor actor, Opened opened, UUID key) {
    var op = new Send(opened.conversation(), key, opened.grant().id(), "combined text");
    return atomic.create(actor.caller(), opened.pair(), opened.conversation(), opened.grant(), key,
        () -> storage.insertMessage(actor.user(), op, storage.allocateSequence(opened.conversation()).orElseThrow()));
  }

  private static PostgresDirectAdmission.Evidence evidence(Opened opened, Message message) {
    return new PostgresDirectAdmission.Evidence(opened.pair(), opened.pair(), opened.conversation(),
        opened.conversation(), message.id(), message.clientMessageId(), opened.grant().id(), opened.grant());
  }

  private int messages(Opened opened) {
    return jdbc.queryForObject("select count(*) from direct_text_messages where conversation_id=?", Integer.class,
        opened.conversation());
  }

  private ResponseEntity<JsonNode> get(String path, Actor actor) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(actor.bearer());
    return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
  }

  private static JsonNode ok(ResponseEntity<JsonNode> response) {
    assertEquals(200, response.getStatusCode().value(), () -> String.valueOf(response.getBody()));
    return response.getBody();
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(8, TimeUnit.SECONDS));
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new AssertionError(interrupted);
    }
  }

  private static Path pem(String label, byte[] data) throws Exception {
    Path file = Files.createTempFile("nexa-combined-", ".pem");
    file.toFile().deleteOnExit();
    return Files.writeString(file, "-----BEGIN " + label + "-----\n"
        + Base64.getEncoder().encodeToString(data) + "\n-----END " + label + "-----\n");
  }

  private record Actor(UUID user, String bearer, String refresh, VerifiedCaller caller) {}
  private record Opened(AccountPair pair, UUID conversation, GrantKey grant) {}
}
