package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose.OPEN;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose.ORIGINAL_OPERATION;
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
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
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
import org.springframework.test.annotation.DirtiesContext;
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
    "server.address=127.0.0.1",
    "nexa.auth.postgres-candidate.enabled=true",
    "nexa.privacy.postgres-candidate.enabled=true",
    "nexa.groups.postgres-directory-candidate.enabled=true",
    "nexa.messaging.direct-rest.enabled=true",
    "nexa.messaging.direct-wss.enabled=true",
    "nexa.messaging.direct-wss.max-queue=2",
    "nexa.messaging.direct-wss.max-subscriptions=1",
    "nexa.messaging.direct-wss.messages-per-second=4",
    "nexa.messaging.direct-wss.heartbeat-seconds=60",
    "nexa.messaging.direct-wss.idle-seconds=90",
    "nexa.messaging.direct-rest.cursor-key-id=37",
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate"
})
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ActiveProfiles("direct-disposable-test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(CombinedPersistentBackendPostgresTest.ConflictHooks.class)
class CombinedPersistentBackendPostgresTest extends DirectRestPostgresTest {
  private static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine")
      .withDatabaseName("nexa_direct_combined_disposable")
      .withPassword(UUID.randomUUID().toString());
  private static final String PASSWORD = UUID.randomUUID().toString();
  private static final String ISSUER = "urn:nexa:combined-persistent-test";
  private static final String KEY_ID = "combined-persistent-test";
  private static HttpsServer jwks;
  private static Path privateKey;
  private static java.security.KeyPair signingKeys;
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
  @Autowired WssBarrier wssBarrier;
  @Autowired org.apache.catalina.connector.Connector wssConnector;
  @LocalServerPort int port;
  private Map<String, String> wireFixture;
  private int fixtureIndex;

  private TransactionTemplate transaction;
  private DirectMessageStore storage;

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry registry) throws Exception {
    DB.start();
    byte[] cursorKey = new byte[32];
    new java.security.SecureRandom().nextBytes(cursorKey);
    registry.add("nexa.messaging.direct-rest.cursor-key",
        () -> Base64.getEncoder().encodeToString(cursorKey));
    var keyPair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
    signingKeys = keyPair;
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
    registry.add("nexa.contacts.candidate.enabled", () -> "true");
    registry.add("nexa.user-api.enabled", () -> "true");
    registry.add("spring.servlet.multipart.enabled", () -> "true");
    registry.add("spring.servlet.multipart.max-file-size", () -> "3MB");
    registry.add("nexa.media.direct-candidate.enabled", () -> "true");
    registry.add("nexa.messaging.direct-epochs.enabled", () -> "true");
    registry.add("nexa.media.settlement-candidate.enabled", () -> "true");
    registry.add("nexa.media.direct-candidate.staging-directory", () -> System.getProperty("java.io.tmpdir"));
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
    applyDisposableSchema(jdbc, manager);
    jdbc.execute(new ClassPathResource("db/media-candidate/schema-candidate.sql")
        .getContentAsString(StandardCharsets.UTF_8));
    UUID existing = provision("+12025552211"), opted = provision("+12025552212");
    jdbc.update("insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable) values (?,true)", opted);
    var migrations = org.flywaydb.core.Flyway.configure().dataSource(jdbc.getDataSource())
        .locations("classpath:user-api-candidate").table("user_api_candidate_history")
        .baselineVersion("2").baselineOnMigrate(true).load();
    assertEquals(2, migrations.migrate().migrationsExecuted);
    assertEquals(0, migrations.migrate().migrationsExecuted);
    var upgrade = org.flywaydb.core.Flyway.configure().dataSource(jdbc.getDataSource())
        .locations("classpath:user-api-candidate","classpath:media-settlement-candidate","classpath:revocation-candidate")
        .table("user_api_candidate_history").load();
    assertEquals(2,upgrade.migrate().migrationsExecuted);
    upgrade.validate();
    assertEquals(0,upgrade.migrate().migrationsExecuted);
    assertEquals(false,jdbc.queryForObject("""
        select discoverable from nexa_relationship_candidate.user_discovery_settings
        where user_id=? and version=0
        """,Boolean.class,existing));
    assertEquals(true,jdbc.queryForObject("""
        select discoverable from nexa_relationship_candidate.user_discovery_settings
        where user_id=? and version=0
        """,Boolean.class,opted));
  }

  static void applyDisposableSchema(JdbcTemplate jdbc, PlatformTransactionManager manager) throws Exception {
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
    UUID originalMessage = UUID.fromString(
        committed.getBody().required("message").required("messageId").asText());
    long originalSequence = storage.watermark(original.conversation());
    long requestedSequence = storage.watermark(requested.conversation());
    assertEquals(409, wireSend(a, requested, key, "cross-scope").getStatusCode().value());
    assertSequenceCounters(original, originalSequence, requested, requestedSequence);
    var concealed = conflictAfterPause(a, requested, key, () -> {
      transaction.executeWithoutResult(status -> {
        writer.retireGrant(requested.pair(), a.user(), requested.grant());
        System.out.printf("DIRECT HTTP requested retirement xid=%s%n",
            jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
      });
      assertEquals("RETIRED", jdbc.queryForObject("""
          select lifecycle from nexa_relationship_candidate.direct_authority_grants where id=?
          """, String.class, requested.grant().id()));
      transaction.executeWithoutResult(status -> {
        storage.lockAuthority(original.pair());
        var decision = authority.decide(a.caller(), new RelationshipAuthority.Query(original.pair(),
            ORIGINAL_OPERATION, original.grant(), originalMessage));
        assertEquals(ALLOWED, decision.verdict());
        System.out.printf("DIRECT HTTP original disclosure witness=%s xid=%s%n", decision.verdict(),
            jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
      });
      assertSequenceCounters(original, originalSequence, requested, requestedSequence);
    });
    UUID concealedRequestId = assertConcealedConflict(concealed, originalMessage, key, a.user(), b.user(), c.user(),
        original.conversation(), requested.conversation(), original.grant().id(), requested.grant().id());
    assertSequenceCounters(original, originalSequence, requested, requestedSequence);
    assertEquals(1, messages(original));
    assertEquals("original visible only to AB", jdbc.queryForObject("""
        select payload from direct_text_messages where id=? and conversation_id=? and client_message_id=?
        """, String.class, originalMessage, original.conversation(), key));
    assertEquals(0, messages(requested));
    assertEquals(404, get(messagesPath(original), c).getStatusCode().value());

    var renewed = wireOpen(a, c);
    assertEquals(409, wireSend(a, renewed, key, "cross-scope").getStatusCode().value());
    assertSequenceCounters(original, originalSequence, renewed, requestedSequence);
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
    UUID hiddenRequestId = assertConcealedConflict(originalHidden, originalMessage, key, a.user(), b.user(), c.user(),
        original.conversation(), renewed.conversation(), original.grant().id(), renewed.grant().id());
    assertNotEquals(concealedRequestId, hiddenRequestId);
    assertSequenceCounters(original, originalSequence, renewed, requestedSequence);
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

  private void assertSequenceCounters(Opened original, long originalSequence, Opened requested,
                                      long requestedSequence) {
    assertEquals(originalSequence, storage.watermark(original.conversation()));
    assertEquals(requestedSequence, storage.watermark(requested.conversation()));
  }

  private static UUID assertConcealedConflict(ResponseEntity<JsonNode> concealed, UUID... protectedIds) {
    assertEquals(404, concealed.getStatusCode().value());
    assertEquals("no-store", concealed.getHeaders().getCacheControl());
    assertTrue(concealed.getHeaders().getContentType().isCompatibleWith(org.springframework.http.MediaType.APPLICATION_JSON));
    assertNull(concealed.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
    var body = concealed.getBody();
    assertTrue(body.isObject());
    assertEquals(5, body.size());
    assertEquals("NOT_FOUND", body.required("code").asText());
    assertEquals("Resource not found", body.required("message").asText());
    assertTrue(body.required("details").isNull());
    assertTrue(body.required("retryAfterSeconds").isNull());
    String requestId = body.required("requestId").asText();
    UUID canonical = UUID.fromString(requestId);
    assertEquals(canonical.toString(), requestId);
    assertFalse(List.of(protectedIds).contains(canonical));
    return canonical;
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

  @Test
  void wssReconnectReplacesPriorGenerationAndLiveUsesHistory() throws Exception {
    Actor a = login("+12025551171"), b = login("+12025551172");
    Opened direct = wireOpen(a, b);
    assertEquals(direct.conversation(), wireOpen(b, a).conversation());
    allowHistory(b.user(), direct.conversation());
    writer.setDisclosure(direct.pair(), b.user(),
        new PostgresRelationshipWriter.Disclosure(false, true, true, true));
    try (var left = new Peer(a); var old = new Peer(b)) {
      assertEquals(201, subscribe(b, old.generation, direct).getStatusCode().value());
      try (var replacement = new Peer(b)) {
        assertNotEquals(old.generation, replacement.generation);
        assertEquals(1000, old.closed.get(8, TimeUnit.SECONDS));
        assertEquals(404, subscribe(b, old.generation, direct).getStatusCode().value());
        assertEquals(201, subscribe(b, replacement.generation, direct).getStatusCode().value());
        left.send(direct, UUID.randomUUID(), "Replacement fixture");
        var ack = left.next("message.ack").required("payload");
        var live = replacement.next("message.live");
        assertEquals(replacement.generation, live.required("connectionGeneration").asText());
        assertEquals(ack.required("messageId"), live.at("/payload/messageId"));
        assertTrue(old.frames.isEmpty());
        assertEquals(1, messages(direct));
        assertEquals(ack.required("messageId"),
            ok(get(messagesPath(direct), b)).required("items").get(0).required("messageId"));
        System.out.println("WSS UUID generation replacement and recipient HISTORY without OPEN verified");
      }
    }
  }

  @Test
  void wssIneligibleCurrentSessionNeverReachesReady() {
    Actor a = login("+12025551173");
    writer.setAccountEligibility(Map.of(a.user(), false));
    var rejected = assertThrows(java.util.concurrent.ExecutionException.class, () ->
        java.net.http.HttpClient.newHttpClient().newWebSocketBuilder()
            .header("Authorization", "Bearer " + a.bearer())
            .buildAsync(java.net.URI.create("wss://127.0.0.1:" + wssConnector.getLocalPort() + "/realtime"),
                new java.net.http.WebSocket.Listener() {})
            .get(8, TimeUnit.SECONDS));
    assertEquals(401, assertInstanceOf(java.net.http.WebSocketHandshakeException.class,
        rejected.getCause()).getResponse().statusCode());
  }


  @Test
  void wssBidirectionalReplayAndIsolation() throws Exception {
    Actor a = login("+12025550831"), b = login("+12025550832"), c = login("+12025550833");
    Opened ab = wireOpen(a, b), ba = wireOpen(b, a);
    assertEquals(ab.conversation(), ba.conversation());
    allowHistory(a.user(), ab.conversation());
    allowHistory(b.user(), ab.conversation());
    try (var left = new Peer(a); var right = new Peer(b); var outsider = new Peer(c)) {
      assertNotEquals(left.generation, right.generation);
      assertEquals(404, subscribe(c, left.generation, ab).getStatusCode().value());
      assertEquals(404, subscribe(c, outsider.generation, ab).getStatusCode().value());
      assertEquals(404, subscribe(a, UUID.randomUUID().toString(), ab).getStatusCode().value());
      assertEquals(201, subscribe(a, left.generation, ab).getStatusCode().value());
      var rightSubscription = subscribe(b, right.generation, ba);
      assertEquals(201, rightSubscription.getStatusCode().value());
      UUID key = UUID.randomUUID();
      left.send(ab, key, "WSS A");
      var ack = left.next("message.ack").required("payload");
      var live = right.next("message.live").required("payload");
      assertEquals(ack.required("messageId"), live.required("messageId"));
      assertEquals("1", live.required("serverSequence").asText());
      assertEquals("WSS A", live.required("body").asText());
      assertEquals(a.user().toString(), live.required("senderId").asText());
      assertEquals(5, live.size());
      left.send(ab, key, "WSS A");
      assertEquals(ack, left.next("message.ack").required("payload"));
      assertEquals(200, wireSend(a, ab, key, "WSS A").getStatusCode().value());
      String subscription = rightSubscription.getBody().required("subscriptionId").asText();
      right.socket.sendText(right.json.writeValueAsString(Map.of("type", "subscription.close",
          "connectionGeneration", right.generation, "subscriptionId", subscription)), true)
          .get(8, TimeUnit.SECONDS);
      assertEquals(subscription, right.next("subscription.closed").required("subscriptionId").asText());
      UUID replyKey = UUID.randomUUID();
      right.send(ba, replyKey, "WSS B");
      var reply = right.next("message.ack").required("payload");
      assertEquals(reply.required("messageId"), left.next("message.live").required("payload").required("messageId"));
      assertEquals("2", reply.required("serverSequence").asText());
      assertEquals(2, messages(ab));
      assertEquals(2, storage.watermark(ab.conversation()));
      assertCommittedDisclosure(a, ab, key, "WSS A", ack);
      assertCommittedDisclosure(b, ba, replyKey, "WSS B", reply);
      var history = ok(get(messagesPath(ab), b)).required("items");
      assertEquals(2, history.size());
      assertEquals(live.required("messageId"), history.get(0).required("messageId"));
      assertEquals(reply.required("messageId"), history.get(1).required("messageId"));
      assertEquals(404, get(messagesPath(ab), c).getStatusCode().value());
      assertNull(outsider.frames.poll(500, TimeUnit.MILLISECONDS));
    }
  }

  @Test
  void wssCommittedSendSurvivesSenderRevocationAndStillReachesRecipient() throws Exception {
    Actor a = login("+12025550841"), b = login("+12025550842");
    Opened ab = wireOpen(a, b);
    assertEquals(ab.conversation(), wireOpen(b, a).conversation());
    allowHistory(b.user(), ab.conversation());
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, ab).getStatusCode().value());
      UUID key = UUID.randomUUID();
      var pause = wssBarrier.arm(DirectWebSocketGateway.Stage.COMMITTED, key);
      try {
        left.send(ab, key, "committed before revoke");
        await(pause.reached());
        assertEquals(1, messages(ab));
        assertEquals(204, http.postForEntity("/api/v1/auth/logout",
            Map.of("refreshToken", a.refresh()), Void.class).getStatusCode().value());
        System.out.printf("WSS revocation witness xid=%s%n",
            jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
      } finally {
        pause.release().countDown();
      }
      assertEquals(1008, left.closed.get(8, TimeUnit.SECONDS));
      assertTrue(left.frames.isEmpty());
      var saved = storage.findMessage(a.user(), key).orElseThrow();
      assertEquals(saved.message().id().toString(), right.next("message.live").at("/payload/messageId").asText());
      assertEquals(1, storage.watermark(ab.conversation()));
      assertEquals(401, get(messagesPath(ab), a).getStatusCode().value());
    }
  }

  @Test
  void wssRecipientRevocationSuppressesBeforeEnqueueAndBeforeDelivery() throws Exception {
    checkRecipientRevocation(DirectWebSocketGateway.Stage.BEFORE_ENQUEUE, "+12025550851", "+12025550852");
    checkRecipientRevocation(DirectWebSocketGateway.Stage.BEFORE_DELIVERY, "+12025550853", "+12025550854");
  }

  private void checkRecipientRevocation(DirectWebSocketGateway.Stage stage, String phoneA, String phoneB)
      throws Exception {
    Actor a = login(phoneA), b = login(phoneB);
    Opened ab = wireOpen(a, b);
    assertEquals(ab.conversation(), wireOpen(b, a).conversation());
    allowHistory(b.user(), ab.conversation());
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, ab).getStatusCode().value());
      UUID key = UUID.randomUUID();
      var pause = wssBarrier.arm(stage, key);
      try {
        left.send(ab, key, "recipient revoked");
        await(pause.reached());
        assertEquals(1, messages(ab));
        assertEquals(204, http.postForEntity("/api/v1/auth/logout",
            Map.of("refreshToken", b.refresh()), Void.class).getStatusCode().value());
      } finally {
        pause.release().countDown();
      }
      left.next("message.ack");
      assertEquals(1008, right.closed.get(8, TimeUnit.SECONDS));
      assertTrue(right.frames.isEmpty());
      assertEquals(1, storage.watermark(ab.conversation()));
    }
  }

  @Test
  void wssHandshakeSeparatesInvalidBearerFromSessionStoreOutage() throws Exception {
    Actor actor = login("+12025550861");
    assertHandshakeStatus("invalid", 401);
    jdbc.execute("alter table nexa_auth_candidate.sessions rename to d7_unavailable_sessions");
    try {
      assertHandshakeStatus(actor.bearer(), 503);
    } finally {
      jdbc.execute("alter table nexa_auth_candidate.d7_unavailable_sessions rename to sessions");
    }
    try (var peer = new Peer(actor)) {
      assertNotNull(peer.generation);
    }
  }

  @Test
  void wssSessionAuthorityOutageAfterCommitSuppressesBothOutputs() throws Exception {
    Actor a = login("+12025550793"), b = login("+12025550794");
    Opened ab = wireOpen(a, b), ba = wireOpen(b, a);
    allowHistory(b.user(), ab.conversation());
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, ba).getStatusCode().value());
      UUID key = UUID.randomUUID();
      var pause = wssBarrier.arm(DirectWebSocketGateway.Stage.COMMITTED, key);
      boolean tableRenamed = false;
      try {
        left.send(ab, key, "committed before outage");
        await(pause.reached());
        assertEquals(1, messages(ab));
        jdbc.execute("alter table nexa_auth_candidate.sessions rename to d7_paused_sessions");
        tableRenamed = true;
        var unavailable = subscribe(b, right.generation, ba);
        assertEquals(503, unavailable.getStatusCode().value());
        assertEquals("AUTHORITY_UNAVAILABLE", unavailable.getBody().required("code").asText());
        pause.release().countDown();
        assertEquals(1011, left.closed.get(8, TimeUnit.SECONDS));
        assertEquals(1011, right.closed.get(8, TimeUnit.SECONDS));
        assertTrue(left.frames.isEmpty());
        assertTrue(right.frames.isEmpty());
      } finally {
        pause.release().countDown();
        if (tableRenamed) jdbc.execute("alter table nexa_auth_candidate.d7_paused_sessions rename to sessions");
      }
      assertEquals(1, storage.watermark(ab.conversation()));
      assertEquals(1, ok(get(messagesPath(ab), b)).required("items").size());
    }
  }

  @Test
  void wssRejectsOversizedFrameWithoutDispatch() throws Exception {
    Actor actor = login("+12025550795");
    try (var peer = new Peer(actor)) {
      peer.socket.sendText("x".repeat(16385), true).get(8, TimeUnit.SECONDS);
      assertEquals(1009, peer.closed.get(8, TimeUnit.SECONDS));
      assertTrue(peer.frames.isEmpty());
    }
  }

  @Test
  void wssRejectsExpiredSignedTokenForCurrentSession() throws Exception {
    Actor a = login("+12025550963"), b = login("+12025550964");
    Opened ab = wireOpen(a, b);
    var current = SignedJWT.parse(a.bearer());
    var expiredAt = java.time.Instant.now().minusSeconds(120);
    var claims = new JWTClaimsSet.Builder(current.getJWTClaimsSet())
        .issueTime(java.util.Date.from(expiredAt.minusSeconds(900)))
        .notBeforeTime(java.util.Date.from(expiredAt.minusSeconds(900)))
        .expirationTime(java.util.Date.from(expiredAt))
        .build();
    var expired = new SignedJWT(current.getHeader(), claims);
    expired.sign(new RSASSASigner(signingKeys.getPrivate()));
    assertHandshakeStatus(expired.serialize(), 401);
    var rejected = get(messagesPath(ab), new Actor(a.user(), expired.serialize(), a.refresh(), a.caller()));
    assertEquals(401, rejected.getStatusCode().value());
    assertTrue(rejected.getHeaders().getCacheControl().contains("no-store"));
    assertEquals("UNAUTHENTICATED", rejected.getBody().required("code").asText());
    try (var currentPeer = new Peer(a)) {
      assertEquals(201, subscribe(a, currentPeer.generation, ab).getStatusCode().value());
    }
    assertEquals(0, messages(ab));
    assertEquals(0, storage.watermark(ab.conversation()));
  }

  @Test
  void wssEnforcesSubscriptionCapacityForAuthorizedConversation() throws Exception {
    Actor a = login("+12025550965"), b = login("+12025550966"), c = login("+12025550967");
    Opened ab = wireOpen(a, b), ac = wireOpen(a, c), ca = wireOpen(c, a);
    allowHistory(a.user(), ac.conversation());
    try (var receiver = new Peer(a); var sender = new Peer(c)) {
      var first = subscribe(a, receiver.generation, ab);
      assertEquals(201, first.getStatusCode().value());
      var excess = subscribe(a, receiver.generation, ac);
      assertEquals(503, excess.getStatusCode().value());
      assertFalse(excess.getBody().has("subscriptionId"));
      sender.send(ca, UUID.randomUUID(), "capacity must conceal live");
      sender.next("message.ack");
      receiver.socket.sendText(receiver.json.writeValueAsString(Map.of("type", "subscription.close",
          "connectionGeneration", receiver.generation,
          "subscriptionId", first.getBody().required("subscriptionId").asText())), true)
          .get(8, TimeUnit.SECONDS);
      receiver.next("subscription.closed");
      assertEquals(201, subscribe(a, receiver.generation, ac).getStatusCode().value());
      assertEquals(1, ok(get(messagesPath(ac), a)).required("items").size());
    }
  }

  @Test
  void wssRateLimitRejectsExcessSendWithoutAllocation() throws Exception {
    Actor a = login("+12025550968"), b = login("+12025550969");
    Opened ab = wireOpen(a, b), ba = wireOpen(b, a);
    allowHistory(a.user(), ab.conversation());
    allowHistory(b.user(), ab.conversation());
    wssBarrier.freezeRateWindow(a.user());
    try (var sender = new Peer(a); var receiver = new Peer(b)) {
      assertEquals(201, subscribe(b, receiver.generation, ba).getStatusCode().value());
      for (int index = 1; index <= 4; index++) {
        sender.send(ab, UUID.randomUUID(), "rate allowed " + index);
        assertEquals(Integer.toString(index), sender.next("message.ack").at("/payload/serverSequence").asText());
        receiver.next("message.live");
      }
      UUID rejected = UUID.randomUUID();
      sender.send(ab, rejected, "rate rejected");
      assertEquals(1008, sender.closed.get(8, TimeUnit.SECONDS));
      assertTrue(sender.frames.isEmpty());
      assertNull(receiver.frames.poll(500, TimeUnit.MILLISECONDS));
      assertTrue(storage.findMessage(a.user(), rejected).isEmpty());
      assertEquals(4, messages(ab));
      assertEquals(4, storage.watermark(ab.conversation()));
      assertEquals(4, jdbc.queryForObject("""
          select count(*) from nexa_relationship_candidate.direct_operation_disclosures where grant_id=?
          """, Integer.class, ab.grant().id()));
      assertEquals(4, ok(get(messagesPath(ab), a)).required("items").size());
    } finally {
      wssBarrier.resumeRateWindow();
    }
  }

  @Test
  void wssEstablishedExpiredSessionCannotSendOrReceive() throws Exception {
    Actor a = login("+12025550970"), b = login("+12025550971");
    Opened ab = wireOpen(a, b), ba = wireOpen(b, a);
    allowHistory(a.user(), ab.conversation());
    allowHistory(b.user(), ab.conversation());
    Actor secondSession = loginExisting("+12025550970", a.user());
    assertNotEquals(a.caller().sessionId(), secondSession.caller().sessionId());
    var expires = java.time.Instant.now().plusSeconds(5);
    Actor shortSender = expiring(a, expires), shortRecipient = expiring(secondSession, expires);
    try (var sender = new Peer(shortSender); var recipient = new Peer(shortRecipient); var other = new Peer(b)) {
      assertEquals(201, subscribe(shortSender, sender.generation, ab).getStatusCode().value());
      assertEquals(201, subscribe(shortRecipient, recipient.generation, ab).getStatusCode().value());
      UUID prior = UUID.randomUUID();
      sender.send(ab, prior, "before expiry");
      var priorAck = sender.next("message.ack");
      // Established WebSocket connections enforce the exact JWT expiry.
      long wait = java.time.Duration.between(java.time.Instant.now(), expires).toMillis();
      assertTrue(wait > 0 && wait <= 5000);
      Thread.sleep(wait + 25);
      UUID rejected = UUID.randomUUID();
      // Expiry may close the socket before the client's send reaches the wire.
      // Only tolerate that specific race. Still require the server policy close below.
      try {
        sender.send(ab, rejected, "after expiry");
      } catch (java.util.concurrent.ExecutionException failure) {
        if (!(failure.getCause() instanceof java.io.IOException io)
            || !"Output closed".equals(io.getMessage()) || !sender.socket.isOutputClosed()) {
          throw failure;
        }
      }
      assertEquals(1008, sender.closed.get(8, TimeUnit.SECONDS));
      assertTrue(sender.frames.isEmpty());
      other.send(ba, UUID.randomUUID(), "recipient delivery opportunity");
      other.next("message.ack");
      assertEquals(1008, recipient.closed.get(8, TimeUnit.SECONDS));
      assertTrue(recipient.frames.isEmpty());
      assertTrue(storage.findMessage(a.user(), rejected).isEmpty());
      assertEquals(priorAck.at("/payload/messageId").asText(),
          storage.findMessage(a.user(), prior).orElseThrow().message().id().toString());
      assertEquals(2, storage.watermark(ab.conversation()));
      assertEquals(2, messages(ab));
      assertEquals(2, ok(get(messagesPath(ab), a)).required("items").size());
    }
  }

  @Test
  void wssDefaultOffRejectsRealAuthenticatedUpgradeAndKeepsRest() throws Exception {
    Actor a = login("+12025550972"), b = login("+12025550973");
    Opened ab = wireOpen(a, b);
    allowHistory(a.user(), ab.conversation());
    UUID group = seedGroup(a, b);
    try (var disabled = new org.springframework.boot.builder.SpringApplicationBuilder(
        com.nexa.chat.backend.NexaBackend.class, ConflictHooks.class)
        .profiles("direct-disposable-test")
        .run("--server.address=127.0.0.1", "--server.port=0",
            "--spring.datasource.url=" + DB.getJdbcUrl(),
            "--spring.datasource.username=" + DB.getUsername(),
            "--spring.datasource.password=" + DB.getPassword(),
            "--NEXA_AUTH_ISSUER=" + ISSUER,
            "--NEXA_AUTH_SIGNING_KID=" + KEY_ID,
            "--NEXA_AUTH_PRIVATE_KEY_FILE=" + privateKey,
            "--NEXA_AUTH_PUBLIC_KEY_FILE=" + publicKey,
            "--NEXA_AUTH_JWK_SET_URI=https://127.0.0.1:" + jwks.getAddress().getPort() + "/jwks",
            "--nexa.auth.postgres-candidate.enabled=true",
            "--nexa.privacy.postgres-candidate.enabled=true",
            "--nexa.messaging.direct-rest.enabled=true",
            "--nexa.messaging.direct-wss.enabled=false",
            "--nexa.messaging.direct-rest.cursor-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "--nexa.messaging.direct-rest.cursor-key-id=37",
            "--spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate")) {
      var connector = disabled.getBean(org.apache.catalina.connector.Connector.class);
      String host = "127.0.0.1:" + connector.getLocalPort();
      var frames = new java.util.concurrent.atomic.AtomicInteger();
      var rejected = assertThrows(java.util.concurrent.ExecutionException.class, () ->
          java.net.http.HttpClient.newHttpClient().newWebSocketBuilder()
              .header("Authorization", "Bearer " + a.bearer())
              .buildAsync(java.net.URI.create("wss://" + host + "/realtime"),
                  new java.net.http.WebSocket.Listener() {
                    @Override public java.util.concurrent.CompletionStage<?> onText(
                        java.net.http.WebSocket socket, CharSequence data, boolean last) {
                      frames.incrementAndGet();
                      return null;
                    }
                  }).get(8, TimeUnit.SECONDS));
      var failure = assertInstanceOf(java.net.http.WebSocketHandshakeException.class, rejected.getCause());
      assertEquals(404, failure.getResponse().statusCode());
      var missingRoute = get("https://" + host + "/realtime", a);
      assertEquals(404, missingRoute.getStatusCode().value());
      assertEquals("NOT_FOUND", missingRoute.getBody().required("code").asText());
      assertEquals(0, frames.get());
      assertTrue(disabled.getBeansOfType(DirectWebSocketGateway.class).isEmpty());
      assertEquals(0, messages(ab));
      assertEquals(0, storage.watermark(ab.conversation()));
      String https = "https://" + host;
      assertTrue(ok(get(https + messagesPath(ab), a)).required("items").isEmpty());
      ok(get(https + "/api/v1/groups/" + group, b));
    }
  }

  private void assertHandshakeStatus(String bearer, int status) {
    var rejected = assertThrows(java.util.concurrent.ExecutionException.class, () ->
        java.net.http.HttpClient.newHttpClient().newWebSocketBuilder()
            .header("Authorization", "Bearer " + bearer)
            .buildAsync(java.net.URI.create("wss://127.0.0.1:" + wssConnector.getLocalPort() + "/realtime"),
                new java.net.http.WebSocket.Listener() {}).get(8, TimeUnit.SECONDS));
    var failure = assertInstanceOf(java.net.http.WebSocketHandshakeException.class, rejected.getCause());
    assertEquals(status, failure.getResponse().statusCode());
    assertTrue(failure.getResponse().headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
  }

  @Test
  void wssDisconnectAfterCommitRecoversThroughRestAndExactRetry() throws Exception {
    Actor a = login("+12025550871"), b = login("+12025550872");
    Opened ab = wireOpen(a, b);
    allowHistory(a.user(), ab.conversation());
    UUID key = UUID.randomUUID();
    String generation;
    String retiredSubscription;
    try (var first = new Peer(a)) {
      generation = first.generation;
      var subscribed = subscribe(a, generation, ab);
      assertEquals(201, subscribed.getStatusCode().value());
      retiredSubscription = subscribed.getBody().required("subscriptionId").asText();
      var pause = wssBarrier.arm(DirectWebSocketGateway.Stage.COMMITTED, key);
      try {
        first.send(ab, key, "recover committed");
        await(pause.reached());
        assertEquals(1, storage.watermark(ab.conversation()));
        first.close();
      } finally {
        pause.release().countDown();
      }
    }
    try (var next = new Peer(a)) {
      assertNotEquals(generation, next.generation);
      assertEquals(404, subscribe(a, generation, ab).getStatusCode().value());
      var subscribed = subscribe(a, next.generation, ab);
      assertEquals(201, subscribed.getStatusCode().value());
      assertNotEquals(retiredSubscription, subscribed.getBody().required("subscriptionId").asText());
      next.socket.sendText(next.json.writeValueAsString(Map.of("type", "subscription.close",
          "connectionGeneration", next.generation, "subscriptionId", retiredSubscription)), true)
          .get(8, TimeUnit.SECONDS);
      next.next("sync.error");
      var history = ok(get(messagesPath(ab), a)).required("items");
      assertEquals(1, history.size());
      next.send(ab, key, "recover committed");
      assertEquals(history.get(0).required("messageId"), next.next("message.ack").at("/payload/messageId"));
      assertEquals(1, messages(ab));
      assertEquals(1, storage.watermark(ab.conversation()));
    }
  }

  @Test
  void wssMandatoryDisclosureFailureRollsBackAndExactRetryCreatesOnce() throws Exception {
    Actor a = login("+12025550881"), b = login("+12025550882");
    Opened ab = wireOpen(a, b), ba = wireOpen(b, a);
    allowHistory(b.user(), ab.conversation());
    UUID key = UUID.randomUUID();
    String disclosures = "nexa_relationship_candidate.direct_operation_disclosures";
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, ba).getStatusCode().value());
      jdbc.execute("alter table " + disclosures
          + " add constraint d7_disclosure_failure check (authorized_revision is null) not valid");
      try {
        left.send(ab, key, "rollback then retry");
        assertEquals(1011, left.closed.get(8, TimeUnit.SECONDS));
        assertTrue(left.frames.isEmpty());
        assertTrue(storage.findMessage(a.user(), key).isEmpty());
        assertEquals(0, messages(ab));
        assertEquals(0, jdbc.queryForObject("select count(*) from " + disclosures + " where grant_id=?",
            Integer.class, ab.grant().id()));
        assertEquals(0, storage.watermark(ab.conversation()));
      } finally {
        jdbc.execute("alter table " + disclosures + " drop constraint d7_disclosure_failure");
      }
      try (var retry = new Peer(a)) {
        retry.send(ab, key, "rollback then retry");
        var ack = retry.next("message.ack").required("payload");
        assertEquals(ack.required("messageId"), right.next("message.live").at("/payload/messageId"));
        assertEquals("1", ack.required("serverSequence").asText());
        assertEquals(1, messages(ab));
      }
    }
  }

  @Test
  void wssQueueOverflowClosesSlowReceiverWithoutRollingBackMessages() throws Exception {
    Actor a = login("+12025550891"), b = login("+12025550892");
    Opened ab = wireOpen(a, b), ba = wireOpen(b, a);
    allowHistory(b.user(), ab.conversation());
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, ba).getStatusCode().value());
      UUID key = UUID.randomUUID();
      var pause = wssBarrier.arm(DirectWebSocketGateway.Stage.BEFORE_DELIVERY, key);
      try {
        left.send(ab, key, "held receiver");
        left.next("message.ack");
        await(pause.reached());
        for (int index = 0; index < 3; index++) {
          left.send(ab, UUID.randomUUID(), "overflow " + index);
          left.next("message.ack");
        }
        assertEquals(1013, right.closed.get(8, TimeUnit.SECONDS));
        assertTrue(right.frames.isEmpty());
        assertEquals(4, messages(ab));
        assertEquals(4, storage.watermark(ab.conversation()));
        assertEquals(4, ok(get(messagesPath(ab), b)).required("items").size());
      } finally {
        pause.release().countDown();
      }
    }
  }

  private void assertCommittedDisclosure(Actor actor, Opened opened, UUID key, String body, JsonNode ack) {
    var saved = storage.findMessage(actor.user(), key).orElseThrow();
    var message = saved.message();
    assertEquals(actor.user(), message.senderId());
    assertEquals(key, message.clientMessageId());
    assertTrue(saved.matches(new Send(opened.conversation(), key, opened.grant().id(), body)));
    assertEquals(ack.required("messageId").asText(), message.id().toString());
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_operation_disclosures
        where message_id=? and grant_id=? and original_visible and not retired_replay
          and authorized_revision is not null
        """, Integer.class, message.id(), opened.grant().id()));
    assertOriginalAllowed(actor, opened, message.id());
  }

  private void assertOriginalAllowed(Actor actor, Opened conversation, UUID message) {
    transaction.executeWithoutResult(status -> {
      storage.lockAuthority(conversation.pair());
      assertEquals(ALLOWED, authority.decide(actor.caller(), new RelationshipAuthority.Query(
          conversation.pair(), ORIGINAL_OPERATION, conversation.grant(), message)).verdict());
    });
  }

  private ResponseEntity<JsonNode> subscribe(Actor actor, String generation, Opened opened) {
    var request = headers(actor);
    request.set("X-Realtime-Connection", generation);
    return http.exchange("/realtime/subscriptions", HttpMethod.POST,
        new HttpEntity<>(Map.of("conversationId", opened.conversation()), request), JsonNode.class);
  }

  private final class Peer implements java.net.http.WebSocket.Listener, AutoCloseable {
    private final com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
    private final java.util.concurrent.BlockingQueue<JsonNode> frames = new java.util.concurrent.LinkedBlockingQueue<>();
    private final java.util.concurrent.CompletableFuture<Integer> closed = new java.util.concurrent.CompletableFuture<>();
    private final StringBuilder frame = new StringBuilder();
    private final java.net.http.WebSocket socket;
    private final String generation;

    Peer(Actor actor) throws Exception {
      socket = java.net.http.HttpClient.newHttpClient().newWebSocketBuilder()
          .connectTimeout(java.time.Duration.ofSeconds(8))
          .header("Authorization", "Bearer " + actor.bearer())
          .buildAsync(java.net.URI.create("wss://127.0.0.1:" + wssConnector.getLocalPort() + "/realtime"), this)
          .get(8, TimeUnit.SECONDS);
      var ready = next("connection.ready");
      assertEquals(actor.user().toString(), ready.required("authenticatedUserId").asText());
      assertEquals(1, ready.required("schemaVersion").asInt());
      generation = ready.required("connectionGeneration").asText();
      assertEquals(UUID.fromString(generation).toString(), generation);
    }

    @Override public java.util.concurrent.CompletionStage<?> onText(
        java.net.http.WebSocket socket, CharSequence data, boolean last) {
      frame.append(data);
      if (last) {
        try {
          frames.add(json.readTree(frame.toString()));
          frame.setLength(0);
        } catch (java.io.IOException malformed) {
          closed.completeExceptionally(malformed);
        }
      }
      socket.request(1);
      return null;
    }

    @Override public java.util.concurrent.CompletionStage<?> onClose(
        java.net.http.WebSocket socket, int status, String reason) {
      closed.complete(status);
      return null;
    }

    @Override public void onError(java.net.http.WebSocket socket, Throwable error) {
      closed.completeExceptionally(error);
    }

    JsonNode next(String type) throws InterruptedException {
      var value = frames.poll(8, TimeUnit.SECONDS);
      assertNotNull(value, "Missing " + type);
      assertEquals(type, value.required("type").asText());
      return value;
    }

    void send(Opened opened, UUID key, String body) throws Exception {
      socket.sendText(json.writeValueAsString(Map.of("type", "message.send", "schemaVersion", 1,
          "conversationId", opened.conversation(), "payload", Map.of("directAuthorityId", opened.grant().id(),
          "clientMessageId", key, "body", body))), true).get(8, TimeUnit.SECONDS);
    }

    @Override public void close() { socket.abort(); }
  }

  static final class WssBarrier implements DirectWebSocketGateway.TestBarrier {
    private final java.util.concurrent.ConcurrentMap<UUID, Gate> pending = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile UUID frozenRateActor;

    void freezeRateWindow(UUID actor) { frozenRateActor = actor; }
    void resumeRateWindow() { frozenRateActor = null; }

    @Override public long rateLimitNanoTime(UUID actor) {
      return actor.equals(frozenRateActor) ? 0 : System.nanoTime();
    }

    record Gate(DirectWebSocketGateway.Stage stage, CountDownLatch reached, CountDownLatch release) {}
    Gate arm(DirectWebSocketGateway.Stage stage, UUID key) {
      var gate = new Gate(stage, new CountDownLatch(1), new CountDownLatch(1));
      assertNull(pending.putIfAbsent(key, gate));
      return gate;
    }
    @Override public void reached(DirectWebSocketGateway.Stage stage, Message message) {
      var gate = pending.get(message.clientMessageId());
      if (gate == null || gate.stage() != stage || !pending.remove(message.clientMessageId(), gate)) return;
      assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
      System.out.printf("WSS barrier %s sequence=%d%n", stage, message.serverSequence());
      gate.reached().countDown();
      await(gate.release());
    }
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
  void preintegrationAbcDemoVerifiesInvitationInboxAndAtomicDenials() {
    var fixture = newGroupsFixture("+1202555061");
    var a = fixture.owner();
    var b = fixture.invitee();
    var c = fixture.outsider();
    String key = UUID.randomUUID().toString();
    String name = "Pre-integration demo";
    UUID group = fixture.createGroup(key, name);
    assertEquals(group, fixture.createGroup(key, name));
    String groupPath = "/api/v1/groups/" + group;
    var detail = ok(get(groupPath, a));
    assertEquals("OWNER", detail.required("myRole").asText());
    assertEquals(1, detail.required("memberCount").asInt());
    assertEquals(detail, ok(get("/api/v1/groups", a)).required("items").get(0));
    var changed = fixture.create(key, "Changed request", List.of());
    assertEquals(409, changed.getStatusCode().value());
    assertEquals("IDEMPOTENCY_CONFLICT", changed.getBody().required("code").asText());
    assertEquals(1, fixture.ownedGroups());
    assertEquals(1, fixture.creationKeys());

    String failedKey = UUID.randomUUID().toString();
    int ownerBudget = fixture.writeBudget(a);
    var deniedCreate = fixture.create(failedKey, "Requires invitation", List.of(b.user()));
    assertEquals(503, deniedCreate.getStatusCode().value());
    assertEquals("DIRECTORY_UNAVAILABLE", deniedCreate.getBody().required("code").asText());
    assertEquals(ownerBudget, fixture.writeBudget(a));
    assertEquals(1, fixture.ownedGroups());
    assertEquals(1, fixture.creationKeys());
    assertEquals(0, fixture.invitationCount(group));

    UUID invitation = fixture.seedPendingInvitation(group);
    var inbox = ok(get("/api/v1/group-invitations", b)).required("items");
    assertEquals(1, inbox.size());
    assertEquals(invitation.toString(), inbox.get(0).required("id").asText());
    assertEquals("PENDING", inbox.get(0).required("status").asText());
    assertTrue(ok(get("/api/v1/group-invitations", c)).required("items").isEmpty());
    for (Actor visitor : List.of(b, c)) {
      assertTrue(ok(get("/api/v1/groups", visitor)).required("items").isEmpty());
      assertEquals("NOT_FOUND", concealedCode(get(groupPath, visitor)));
      assertEquals("NOT_FOUND", concealedCode(get(groupPath + "/members", visitor)));
    }
    assertEquals("NOT_FOUND", concealedCode(fixture.respond(invitation, "accept", c)));
    assertEquals("NOT_FOUND", concealedCode(fixture.respond(invitation, "reject", c)));

    int inviteeBudget = fixture.writeBudget(b);
    var accept = fixture.respond(invitation, "accept", b);
    assertEquals(503, accept.getStatusCode().value());
    assertEquals("DIRECTORY_UNAVAILABLE", accept.getBody().required("code").asText());
    assertEquals(inviteeBudget, fixture.writeBudget(b));
    fixture.assertInvitationState(group, invitation, "PENDING", false);

    assertEquals("REJECTED", ok(fixture.respond(invitation, "reject", b)).required("status").asText());
    assertTrue(ok(get("/api/v1/group-invitations", b)).required("items").isEmpty());
    var rejected = ok(get("/api/v1/group-invitations?status=REJECTED", b)).required("items");
    assertEquals(invitation.toString(), rejected.get(0).required("id").asText());
    fixture.assertInvitationState(group, invitation, "REJECTED", true);

    Opened direct = wireOpen(a, b);
    allowHistory(b.user(), direct.conversation());
    var sent = wireSend(a, direct, UUID.randomUUID(), "Disposable A/B history");
    assertEquals(201, sent.getStatusCode().value());
    assertEquals(1, ok(get(messagesPath(direct), b)).required("items").size());
    var denial = get(messagesPath(direct), c);
    assertEquals("NOT_FOUND", concealedCode(denial));
    assertFalse(denial.getBody().has("items"));
    assertFalse(denial.getBody().toString().contains("Disposable A/B history"));
    assertEquals(1, messages(direct));
    System.out.println("Groups demo: create/replay=201 changed-payload=409 inbox/reject=200 "
        + "outsider=404 accept=503 rollback=verified direct-history=200/404");
  }

  @Test
  void preintegrationDatabaseRejectsInvalidGroupReferencesAndDuplicates() {
    var fixture = newGroupsFixture("+1202555062");
    String key = UUID.randomUUID().toString();
    UUID group = fixture.createGroup(key, "Integrity demo");
    UUID missing = UUID.randomUUID();
    UUID a = fixture.owner().user();
    UUID b = fixture.invitee().user();
    String membership = """
        INSERT INTO conversation_members(id,conversation_id,user_id,role,status,joined_at)
        VALUES (?,?,?,?,'ACTIVE',statement_timestamp())
        """;
    String invitation = """
        INSERT INTO group_invitations(id,conversation_id,inviter_user_id,invitee_user_id,status,created_at)
        VALUES (?,?,?,?,'PENDING',statement_timestamp())
        """;
    String reservation = """
        INSERT INTO group_creation_keys(id,user_id,key,request_hash,conversation_id)
        VALUES (?,?,?,?,?)
        """;
    assertSqlState("23503", membership, UUID.randomUUID(), missing, b, "MEMBER");
    assertSqlState("23503", membership, UUID.randomUUID(), group, missing, "MEMBER");
    assertSqlState("23505", membership, UUID.randomUUID(), group, a, "MEMBER");
    assertSqlState("23505", membership, UUID.randomUUID(), group, b, "OWNER");
    assertSqlState("23503", invitation, UUID.randomUUID(), missing, a, b);
    assertSqlState("23503", invitation, UUID.randomUUID(), group, missing, b);
    assertSqlState("23503", invitation, UUID.randomUUID(), group, a, missing);
    fixture.seedPendingInvitation(group);
    assertSqlState("23505", invitation, UUID.randomUUID(), group, a, b);
    assertSqlState("23503", reservation, UUID.randomUUID(), missing, key, "test", group);
    assertSqlState("23503", reservation, UUID.randomUUID(), a, UUID.randomUUID().toString(), "test", missing);
    assertSqlState("23505", reservation, UUID.randomUUID(), a, key, "test", group);
    assertEquals(1, fixture.activeMembers(group));
    assertEquals(1, fixture.invitationCount(group));
    assertEquals(1, fixture.creationKeys());
    System.out.println("Groups V1 integrity: SQLSTATE 23503/23505 enforced for member, owner, invitation and key rows");
  }

  @Test
  void preintegrationConcurrentAcceptAndRejectSerializeWithoutMembership() throws Exception {
    var fixture = newGroupsFixture("+1202555063");
    UUID group = fixture.createGroup(UUID.randomUUID().toString(), "Concurrent invitation");
    UUID invitation = fixture.seedPendingInvitation(group);
    var b = fixture.invitee();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var replies = transaction.execute(tx -> {
        jdbc.queryForObject("SELECT id FROM group_invitations WHERE id=? FOR UPDATE", UUID.class, invitation);
        var accept = workers.submit(() -> fixture.respond(invitation, "accept", b));
        var reject = workers.submit(() -> fixture.respond(invitation, "reject", b));
        int waiters = awaitGroupLockWaiters(2);
        System.out.printf("Groups invitation race: PostgreSQL pg_blocking_pids confirms %d waiters%n", waiters);
        return List.of(accept, reject);
      });
      var accept = replies.get(0).get(8, TimeUnit.SECONDS);
      var reject = replies.get(1).get(8, TimeUnit.SECONDS);
      int acceptance = accept.getStatusCode().value();
      assertTrue(acceptance == 503 || acceptance == 409);
      assertEquals(acceptance == 503 ? "DIRECTORY_UNAVAILABLE" : "INVITATION_PROCESSED",
          accept.getBody().required("code").asText());
      assertEquals(200, reject.getStatusCode().value());
    }
    fixture.assertInvitationState(group, invitation, "REJECTED", true);
    assertEquals(1, fixture.writeBudget(b));
  }

  @Test
  void preintegrationConcurrentMembershipWritesPreserveUniqueness() throws Exception {
    var fixture = newGroupsFixture("+1202555064");
    UUID group = fixture.createGroup(UUID.randomUUID().toString(), "Concurrent membership");
    var b = fixture.invitee();
    String path = "/api/v1/groups/" + group;
    String insert = """
        INSERT INTO conversation_members(id,conversation_id,user_id,role,status,joined_at)
        VALUES (?,?,?,'MEMBER','ACTIVE',statement_timestamp())
        """;
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var duplicate = transaction.execute(tx -> {
        jdbc.update(insert, UUID.randomUUID(), group, b.user());
        var pending = workers.submit(() ->
            assertSqlState("23505", insert, UUID.randomUUID(), group, b.user()));
        int waiters = awaitGroupLockWaiters(1);
        assertEquals("NOT_FOUND", concealedCode(get(path, b)));
        System.out.printf("Groups membership race: PostgreSQL pg_blocking_pids confirms %d waiter%n", waiters);
        return pending;
      });
      duplicate.get(8, TimeUnit.SECONDS);
    }
    assertEquals("MEMBER", ok(get(path, b)).required("myRole").asText());
    assertEquals("NOT_FOUND", concealedCode(get(path, fixture.outsider())));
    assertEquals(2, fixture.activeMembers(group));
  }

  private int awaitGroupLockWaiters(int expected) {
    int holder = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
    int waiters;
    do {
      jdbc.execute("SELECT pg_stat_clear_snapshot()");
      waiters = jdbc.queryForObject("""
          WITH RECURSIVE wait_chain(pid) AS (
            SELECT ?::integer
            UNION
            SELECT activity.pid FROM pg_stat_activity activity JOIN wait_chain blocker
              ON blocker.pid = ANY(pg_blocking_pids(activity.pid))
            WHERE activity.datname = current_database()
          )
          SELECT count(*) - 1 FROM wait_chain
          """, Integer.class, holder);
      if (waiters >= expected) return waiters;
      java.util.concurrent.locks.LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
    } while (System.nanoTime() < deadline);
    assertEquals(expected, waiters, "Expected concurrent PostgreSQL lock waiters");
    return waiters;
  }

  private void assertSqlState(String state, String sql, Object... arguments) {
    var exception = assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
        () -> jdbc.update(sql, arguments));
    var cause = assertInstanceOf(java.sql.SQLException.class, exception.getMostSpecificCause());
    assertEquals(state, cause.getSQLState());
  }

  private static String concealedCode(ResponseEntity<JsonNode> response) {
    assertEquals(404, response.getStatusCode().value());
    return response.getBody().required("code").asText();
  }

  private GroupsFixture newGroupsFixture(String prefix) {
    var fixture = new GroupsFixture(login(prefix + "1"), login(prefix + "2"), login(prefix + "3"));
    for (Actor actor : List.of(fixture.owner(), fixture.invitee(), fixture.outsider())) {
      assertEquals(actor.user().toString(), ok(get("/api/v1/users/me", actor)).required("id").asText());
      assertTrue(sessions.isCurrent(actor.user(), actor.caller().sessionId()));
    }
    return fixture;
  }

  private final class GroupsFixture {
    private final Actor owner;
    private final Actor invitee;
    private final Actor outsider;

    GroupsFixture(Actor owner, Actor invitee, Actor outsider) {
      this.owner = owner;
      this.invitee = invitee;
      this.outsider = outsider;
    }

    Actor owner() { return owner; }
    Actor invitee() { return invitee; }
    Actor outsider() { return outsider; }

    ResponseEntity<JsonNode> create(String key, String title, List<UUID> invitees) {
      var requestHeaders = headers(owner);
      requestHeaders.set("Idempotency-Key", key);
      return http.postForEntity("/api/v1/groups",
          new HttpEntity<>(Map.of("name", title, "inviteeUserIds", invitees), requestHeaders), JsonNode.class);
    }

    UUID createGroup(String key, String title) {
      var response = create(key, title, List.of());
      assertEquals(201, response.getStatusCode().value());
      return UUID.fromString(response.getBody().required("group").required("conversation").required("id").asText());
    }

    UUID seedPendingInvitation(UUID group) {
      UUID id = UUID.randomUUID();
      jdbc.update("""
          INSERT INTO group_invitations(id,conversation_id,inviter_user_id,invitee_user_id,status,created_at)
          VALUES (?,?,?,?,'PENDING',statement_timestamp())
          """, id, group, owner.user(), invitee.user());
      return id;
    }

    ResponseEntity<JsonNode> respond(UUID invitation, String action, Actor actor) {
      return http.postForEntity("/api/v1/group-invitations/" + invitation + "/" + action,
          new HttpEntity<>(headers(actor)), JsonNode.class);
    }

    int writeBudget(Actor actor) {
      return jdbc.queryForObject("""
          SELECT coalesce((SELECT operations FROM group_write_budgets WHERE user_id=?),0)
          """, Integer.class, actor.user());
    }

    int ownedGroups() {
      return jdbc.queryForObject("""
          SELECT count(*) FROM conversation_members m JOIN conversations c ON c.id=m.conversation_id
          WHERE m.user_id=? AND m.role='OWNER' AND c.type='GROUP'
          """, Integer.class, owner.user());
    }

    int creationKeys() {
      return jdbc.queryForObject("SELECT count(*) FROM group_creation_keys WHERE user_id=?",
          Integer.class, owner.user());
    }

    int invitationCount(UUID group) {
      return jdbc.queryForObject("SELECT count(*) FROM group_invitations WHERE conversation_id=?",
          Integer.class, group);
    }

    void assertInvitationState(UUID group, UUID invitation, String status, boolean answered) {
      try {
        String sql = new ClassPathResource("day7-preintegration/verify-group-state.sql")
            .getContentAsString(StandardCharsets.UTF_8);
        var row = jdbc.queryForMap(sql, invitation, group);
        assertEquals(status, row.get("invitation_status"));
        assertEquals(answered, row.get("invitation_answered"));
        assertEquals(1L, row.get("active_members"));
      } catch (java.io.IOException e) {
        throw new java.io.UncheckedIOException(e);
      }
    }

    int activeMembers(UUID group) {
      return jdbc.queryForObject("""
          SELECT count(*) FROM conversation_members WHERE conversation_id=? AND status='ACTIVE'
          """, Integer.class, group);
    }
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
        String cacheControl = outage.getHeaders().getCacheControl();
        assertNotNull(cacheControl, path);
        assertTrue(java.util.Arrays.stream(cacheControl.split(",")).map(String::strip)
            .anyMatch("no-store"::equals), path);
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
    @Bean WssBarrier wssBarrier() { return new WssBarrier(); }

    @Bean org.apache.catalina.connector.Connector wssConnector() {
      var connector = new org.apache.catalina.connector.Connector();
      connector.setPort(0);
      connector.setScheme("https");
      connector.setSecure(true);
      connector.setProperty("address", "127.0.0.1");
      var protocol = (org.apache.coyote.http11.AbstractHttp11Protocol<?>) connector.getProtocolHandler();
      protocol.setSSLEnabled(true);
      var config = new org.apache.tomcat.util.net.SSLHostConfig();
      var certificate = new org.apache.tomcat.util.net.SSLHostConfigCertificate(
          config, org.apache.tomcat.util.net.SSLHostConfigCertificate.Type.RSA);
      certificate.setCertificateKeystoreFile(System.getenv("NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE"));
      certificate.setCertificateKeystorePassword(System.getenv("NEXA_DISPOSABLE_TLS_PASSWORD"));
      certificate.setCertificateKeystoreType("PKCS12");
      config.addCertificate(certificate);
      protocol.addSslHostConfig(config);
      return connector;
    }

    @Bean org.springframework.boot.web.server.WebServerFactoryCustomizer<
        org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory> wssTls(
        org.apache.catalina.connector.Connector connector) {
      return factory -> factory.addAdditionalTomcatConnectors(connector);
    }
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

  private Actor expiring(Actor actor, java.time.Instant expires) throws Exception {
    var original = SignedJWT.parse(actor.bearer());
    var shortToken = new SignedJWT(original.getHeader(), new JWTClaimsSet.Builder(original.getJWTClaimsSet())
        .expirationTime(java.util.Date.from(expires)).build());
    shortToken.sign(new RSASSASigner(signingKeys.getPrivate()));
    return new Actor(actor.user(), shortToken.serialize(), actor.refresh(), actor.caller());
  }

  private final com.fasterxml.jackson.databind.ObjectMapper userMapper = new com.fasterxml.jackson.databind.ObjectMapper();

  private java.net.http.HttpResponse<byte[]> userCall(Actor actor, String method, String suffix,
      String type, byte[] bytes, int status) throws Exception {
    var builder = java.net.http.HttpRequest.newBuilder(java.net.URI.create(
        "https://127.0.0.1:" + wssConnector.getLocalPort() + "/api/v1/users/me" + suffix))
        .timeout(java.time.Duration.ofSeconds(20));
    if (actor != null) builder.header("Authorization", "Bearer " + actor.bearer());
    if (type != null) builder.header("Content-Type", type);
    try (var client = java.net.http.HttpClient.newHttpClient()) {
      var response = client.send(builder.method(method,
        bytes == null ? java.net.http.HttpRequest.BodyPublishers.noBody()
            : java.net.http.HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(bytes)))
        .build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray());
    if (status > 0) assertEquals(status, response.statusCode());
    assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
    return response;
    }
  }

  private JsonNode api(Actor actor, String method, String path, Object body, int status) throws Exception {
    return userMapper.readTree(userCall(actor, method, path, body == null ? null : "application/json",
        body == null ? null : userMapper.writeValueAsBytes(body), status).body());
  }

  @Test void userProfilePatch() throws Exception {
    Actor a = login("+12025552101"), b = login("+12025552102");
    api(null, "PATCH", "", Map.of(), 401);
    api(a, "PATCH", "", Map.of("bio","x"), 400);
    for (var bad : List.of(Map.of("userId",1),Map.of("displayName"," "),Map.of("bio",true),
        Map.of("bio","a".repeat(501)),Map.of("displayName","a".repeat(81))))
      api(a, "PATCH", "", userMapper.createObjectNode().put("expectedVersion",0)
          .setAll((com.fasterxml.jackson.databind.node.ObjectNode) userMapper.valueToTree(bad)), 400);
    String name = Character.toString(0x1f642).repeat(80);
    var first = api(a,"PATCH","",Map.of("expectedVersion",0,"displayName",name,"bio","abc"),200);
    assertEquals(name, first.required("displayName").asText());
    assertEquals(1, first.required("version").asInt());
    var second = api(a,"PATCH","",Map.of("expectedVersion",1,"displayName"," A "),200);
    assertEquals("abc", second.required("bio").asText());
    assertEquals("A", second.required("displayName").asText());
    api(a,"PATCH","",Map.of("expectedVersion",1,"bio",""),409);
    assertTrue(api(a,"PATCH","",userMapper.createObjectNode().put("expectedVersion",2)
        .putNull("bio"),200).required("bio").isNull());
    assertEquals(0, api(b,"GET","",null,200).required("version").asInt());
  }

  private JsonNode upload(Actor a, long version, String mime, byte[] data, int status) throws Exception {
    var out = new java.io.ByteArrayOutputStream();
    out.write(("--avatar\r\nContent-Disposition: form-data; name=\"version\"\r\n\r\n" + version +
        "\r\n--avatar\r\nContent-Disposition: form-data; name=\"file\"; filename=\"ignored.jpg\"\r\n" +
        "Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
    out.write(data);
    out.write("\r\n--avatar--\r\n".getBytes(StandardCharsets.US_ASCII));
    return userMapper.readTree(userCall(a,"POST","/avatar","multipart/form-data; boundary=avatar",
        out.toByteArray(),status).body());
  }

  private byte[] image(String type, int width) throws Exception {
    var bytes = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(width, 2,
        java.awt.image.BufferedImage.TYPE_INT_RGB),type,bytes);
    return bytes.toByteArray();
  }

  @Test void userProfileAvatar() throws Exception {
    Actor a = login("+12025552103"), b = login("+12025552104");
    var png = image("png", 5);
    var corrupt = png.clone();
    corrupt[29] ^= 1;
    upload(a,0,"image/png",corrupt,422);
    upload(a,0,"image/jpeg",png,422);
    upload(a,0,"image/png",new byte[24],422);
    upload(a,0,"image/png",image("png",4097),422);
    upload(a,0,"image/png",new byte[2097153],413);
    upload(a,0,"text/plain",png,415);
    var first = upload(a,0,"image/png",png,200);
    assertEquals(5, first.required("avatar").required("width").asInt());
    upload(a,0,"image/png",png,409);
    userCall(b,"GET","/avatar",null,null,404);
    userCall(null,"GET","/avatar",null,null,401);
    var read = userCall(a,"GET","/avatar",null,null,200);
    assertEquals(5,javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(read.body())).getWidth());
    var second = upload(a,1,"image/jpeg",image("jpeg",8),200);
    assertNotEquals(first.required("avatar").required("id"), second.required("avatar").required("id"));
    assertEquals(second.required("avatar"),api(a,"GET","",null,200).required("avatar"));
    assertEquals(1,jdbc.queryForObject("select count(*) from nexa_auth_candidate.private_avatars where user_id=?",
        Integer.class,a.user()));
    jdbc.execute("alter table nexa_auth_candidate.private_avatars add constraint fail_write check(width<>9)");
    try { upload(a,2,"image/png",image("png",9),503); }
    finally { jdbc.execute("alter table nexa_auth_candidate.private_avatars drop constraint fail_write"); }
    assertEquals(second,api(a,"GET","",null,200));
    verifyAvatarRestart(a, second);
  }

  private void verifyAvatarRestart(Actor a,JsonNode expected) throws Exception {
    byte[] cursor = new byte[32];
    new java.security.SecureRandom().nextBytes(cursor);
    try (var fresh = new org.springframework.boot.builder.SpringApplicationBuilder(
        com.nexa.chat.backend.NexaBackend.class, ConflictHooks.class)
        .profiles("direct-disposable-test")
        .run("--server.address=127.0.0.1","--server.port=0",
            "--spring.datasource.url="+DB.getJdbcUrl(),
            "--spring.datasource.username="+DB.getUsername(),
            "--spring.datasource.password="+DB.getPassword(),
            "--NEXA_AUTH_ISSUER="+ISSUER,"--NEXA_AUTH_SIGNING_KID="+KEY_ID,
            "--NEXA_AUTH_PRIVATE_KEY_FILE="+privateKey,"--NEXA_AUTH_PUBLIC_KEY_FILE="+publicKey,
            "--NEXA_AUTH_JWK_SET_URI=https://127.0.0.1:"+jwks.getAddress().getPort()+"/jwks",
            "--nexa.auth.postgres-candidate.enabled=true","--nexa.user-api.enabled=true",
            "--nexa.privacy.postgres-candidate.enabled=true","--nexa.messaging.direct-rest.enabled=true",
            "--nexa.messaging.direct-rest.cursor-key="+java.util.Base64.getEncoder().encodeToString(cursor),
            "--nexa.messaging.direct-rest.cursor-key-id=37",
            "--spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate")) {
      var connector = fresh.getBean(org.apache.catalina.connector.Connector.class);
      String url = "https://127.0.0.1:"+connector.getLocalPort()+"/api/v1/users/me";
      assertEquals(expected,ok(get(url,a)));
      var image = http.exchange(url+"/avatar",HttpMethod.GET,new HttpEntity<>(headers(a)),byte[].class);
      assertEquals(200,image.getStatusCode().value());
      assertEquals(8,javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(image.getBody())).getWidth());
    }
  }

  private void patchRace(Actor actor,String path,String field,Object value) throws Exception {
    byte[] body = userMapper.writeValueAsBytes(Map.of("expectedVersion",0,field,value));
    var gate = new java.util.concurrent.CyclicBarrier(2);
    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
      java.util.concurrent.Callable<Integer> patch = () -> {
        gate.await(5,TimeUnit.SECONDS);
        return userCall(actor,"PATCH",path,"application/json",body,0).statusCode();
      };
      var one = pool.submit(patch);
      var two = pool.submit(patch);
      assertEquals(java.util.Set.of(200,409),java.util.Set.of(one.get(),two.get()));
    }
    assertEquals(1,api(actor,"GET",path,null,200).required("version").asInt());
  }

  @Test void userProfileRace() throws Exception {
    patchRace(login("+12025552105"),"","displayName","Test");
  }

  @Test void userBlockDirectional() throws Exception {
    Actor a = login("+12025552106"), b = login("+12025552107");
    String path = "/blocks/" + b.user(), reverse = "/blocks/" + a.user();
    api(a,"PUT",reverse,null,400);
    api(a,"PUT","/blocks/invalid",null,400);
    api(a,"PUT",path,Map.of("actor",b.user()),400);
    api(a,"PUT",path,null,404);
    api(a,"PUT","/blocks/"+UUID.randomUUID(),null,404);
    assertFalse(api(a,"GET",path,null,200).required("blocked").asBoolean());
    var group = seedGroup(a,b);
    var ab = wireOpen(a,b);
    var ba = wireOpen(b,a);
    allowHistory(a.user(),ab.conversation());
    UUID key = UUID.randomUUID();
    assertEquals(201,wireSend(a,ab,key,"before").getStatusCode().value());
    for (int i=0;i<2;i++) api(a,"PUT",path,null,204);
    assertTrue(api(a,"GET",path,null,200).required("blocked").asBoolean());
    assertFalse(api(b,"GET",reverse,null,200).required("blocked").asBoolean());
    assertEquals(404,get(messagesPath(ab),a).getStatusCode().value());
    for (Actor member : List.of(a,b)) {
      assertEquals(200,get("/api/v1/groups/"+group,member).getStatusCode().value());
    }
    assertEquals("OWNER",jdbc.queryForObject(
        "select role from conversation_members where conversation_id=? and user_id=?",String.class,group,a.user()));
    assertEquals(404,http.postForEntity("/api/v1/conversations/direct",
        new HttpEntity<>(Map.of("peerUserId",a.user()),headers(b)),JsonNode.class).getStatusCode().value());
    assertEquals(404,wireSend(a,ab,key,"before").getStatusCode().value());
    assertEquals(404,wireSend(b,ba,UUID.randomUUID(),"after").getStatusCode().value());
    api(b,"PUT",reverse,null,204);
    for (int i=0;i<2;i++) api(a,"DELETE",path,null,204);
    assertTrue(api(b,"GET",reverse,null,200).required("blocked").asBoolean());
    api(b,"DELETE",reverse,null,204);
    assertEquals(404,wireSend(a,ab,UUID.randomUUID(),"stale").getStatusCode().value());
    assertEquals(1,messages(ab));
    assertEquals(1,storage.watermark(ab.conversation()));
  }

  @Test void userWssBlockQueuedDelivery() throws Exception {
    Actor a = login("+12025552108"), b = login("+12025552109"), c = login("+12025552110");
    var ab = wireOpen(a,b);
    wireOpen(b,a);
    var bc = wireOpen(b,c);
    allowHistory(b.user(),ab.conversation());
    allowHistory(b.user(),bc.conversation());
    try (var left = new Peer(a); var right = new Peer(b)) {
      var result = subscribe(b,right.generation,ab);
      assertEquals(201,result.getStatusCode().value());
      var sub = result.getBody();
      var key = UUID.randomUUID();
      var pause = wssBarrier.arm(DirectWebSocketGateway.Stage.BEFORE_DELIVERY,key);
      try {
        left.send(ab,key,"queued");
        var ack = left.next("message.ack");
        System.out.printf("User WSS %s session=A1 peer=B1 conversation=AB message=%s request=%s%n",
            java.time.Instant.now(),ack.at("/payload/messageId"),key);
        await(pause.reached());
        assertEquals(1,messages(ab));
        api(b,"PUT","/blocks/"+a.user(),null,204);
        assertEquals(404,subscribe(b,right.generation,ab).getStatusCode().value());
        assertEquals(201,subscribe(b,right.generation,bc).getStatusCode().value());
      } finally { pause.release().countDown(); }
      left.send(ab,UUID.randomUUID(),"blocked");
      var frame = left.next("sync.error");
      assertEquals("NOT_FOUND",frame.at("/payload/code").asText());
      assertFalse(frame.toString().contains("queued"));
      System.out.printf("User WSS error requestId=%s%n",frame.at("/payload/requestId"));
      assertEquals(1,storage.watermark(ab.conversation()));
      assertTrue(right.frames.isEmpty());
      System.out.printf("User WSS %s A/B conversation=AB sub=%s xid=%s committed=1 sync.error NOT_FOUND%n",
          java.time.Instant.now(),sub.required("subscriptionId"),jdbc.queryForObject(
          "select xmin::text from nexa_relationship_candidate.user_blocks where pair_id=(select id from nexa_relationship_candidate.relationship_pairs where account_low=? and account_high=?)",
          String.class,ab.pair().low(),ab.pair().high()));
    }
    try (var again = new Peer(b)) {
      assertEquals(404,subscribe(b,again.generation,ab).getStatusCode().value());
    }
  }

  private void waitForPairWaiters(int expected) {
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    do {
      int count = jdbc.queryForObject("""
          select count(*) from pg_locks where locktype='advisory' and not granted
            and classid=1314407489 and cardinality(pg_blocking_pids(pid))>0
          """,Integer.class);
      if (count >= expected) {
        System.out.println("Relationship C5 DIRECT pair waiters=" + count);
        return;
      }
    } while (System.nanoTime() < deadline);
    fail("Expected DIRECT pair waiters " + expected + jdbc.queryForList("""
        select pid,locktype,mode,classid,pg_blocking_pids(pid) from pg_locks where not granted
        """));
  }

  @Test void userRaceBlockBeforeRestAndWss() throws Exception {
    Actor a = login("+12025552111"), b = login("+12025552112");
    var ab = wireOpen(a,b);
    var ba = wireOpen(b,a);
    try (var left = new Peer(a); var pool = java.util.concurrent.Executors.newFixedThreadPool(3)) {
      var release = new CountDownLatch(1);
      var locked = new CountDownLatch(1);
      var holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
        writer.lockPair(ab.pair());
        locked.countDown();
        await(release);
      }));
      java.util.concurrent.Future<JsonNode> block;
      java.util.concurrent.Future<ResponseEntity<JsonNode>> send;
      try {
        await(locked);
        block = pool.submit(() -> api(b,"PUT","/blocks/"+a.user(),null,204));
        waitForPairWaiters(1);
        send = pool.submit(() -> wireSend(b,ba,UUID.randomUUID(),"rest"));
        left.send(ab,UUID.randomUUID(),"socket");
        waitForPairWaiters(3);
      } finally { release.countDown(); }
      holder.get();
      block.get();
      assertEquals(404,send.get().getStatusCode().value());
      assertEquals("NOT_FOUND",left.next("sync.error").at("/payload/code").asText());
      assertEquals(0,messages(ab));
      assertEquals(0,storage.watermark(ab.conversation()));
    }
  }

  @Test void userPrivacySettings() throws Exception {
    var a = login("+12025552113");
    var b = login("+12025552114");
    String path = "/privacy";
    var initial = api(b,"GET",path,null,200);
    assertFalse(initial.required("discoverable").asBoolean());
    assertEquals(0,initial.required("version").asInt());
    api(b,"PATCH",path,Map.of("discoverable",true),400);
    api(b,"PATCH",path,Map.of("expectedVersion",0,"discoverable","true"),400);
    api(b,"PATCH",path,Map.of("expectedVersion",0,"discoverable",true,"userId",a.user()),400);
    var lookup = new HttpEntity<>(Map.of("phoneE164","+12025552114"),headers(a));
    String search = "/api/v1/contacts/search";
    assertEquals(404,http.postForEntity(search,lookup,JsonNode.class).getStatusCode().value());
    var enable = Map.of("expectedVersion",0,"discoverable",true);
    assertTrue(api(b,"PATCH",path,enable,200).required("discoverable").asBoolean());
    api(b,"PATCH",path,enable,409);
    var result = http.postForEntity(search,lookup,JsonNode.class);
    assertEquals("no-store",result.getHeaders().getCacheControl());
    assertFalse(ok(result).toString().contains("+12025552114"));
    assertEquals(initial,api(a,"GET",path,null,200));
    seedPair(a.user(),b.user());
    api(b,"PUT","/blocks/"+a.user(),null,204);
    assertEquals(404,http.postForEntity(search,lookup,JsonNode.class).getStatusCode().value());
    api(b,"DELETE","/blocks/"+a.user(),null,204);
    assertEquals(200,http.postForEntity(search,lookup,JsonNode.class).getStatusCode().value());
    api(b,"PATCH",path,Map.of("expectedVersion",1,"discoverable",false),200);
    assertEquals(404,http.postForEntity(search,lookup,JsonNode.class).getStatusCode().value());
  }

  @Test void userPrivacyRace() throws Exception {
    patchRace(login("+12025552115"),"/privacy","discoverable",true);
  }

  @Test void userHttpLogout() throws Exception {
    Actor a = login("+12025552116"), b = login("+12025552117");
    var expired = expiring(a,java.time.Instant.now().minusSeconds(120));
    api(expired,"PATCH","",Map.of("expectedVersion",0,"bio","expired"),401);
    api(expired,"PATCH","/privacy",Map.of("expectedVersion",0,"discoverable",true),401);
    api(expired,"PUT","/blocks/"+b.user(),null,401);
    userCall(expired,"GET","/avatar",null,null,401);
    api(a,"PATCH","",Map.of("expectedVersion",0,"bio",""),200);
    assertEquals("",api(a,"GET","",null,200).required("bio").asText());
    assertEquals(204,http.postForEntity("/api/v1/auth/logout",
        Map.of("refreshToken",a.refresh()),Void.class).getStatusCode().value());
    api(a,"PATCH","",Map.of("expectedVersion",1,"bio","denied"),401);
    api(a,"GET","/privacy",null,401);
    api(a,"PUT","/blocks/"+b.user(),null,401);
    userCall(a,"GET","/avatar",null,null,401);
  }

  @Test void userPrivacyOptOutSerializesWithSearch() throws Exception {
    Actor a = login("+12025552121"), b = login("+12025552122");
    api(b,"PATCH","/privacy",Map.of("expectedVersion",0,"discoverable",true),200);
    var lookup = new HttpEntity<>(Map.of("phoneE164","+12025552122"),headers(a));
    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(3)) {
      var release = new CountDownLatch(1);
      var locked = new java.util.concurrent.CompletableFuture<Integer>();
      var holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
        jdbc.queryForObject("select user_id from nexa_relationship_candidate.account_eligibility where user_id=? for update",
            UUID.class,b.user());
        locked.complete(jdbc.queryForObject("select pg_backend_pid()",Integer.class));
        await(release);
      }));
      java.util.concurrent.Future<JsonNode> patch;
      java.util.concurrent.Future<ResponseEntity<JsonNode>> search;
      try {
        int pid = locked.get(5,TimeUnit.SECONDS);
        patch = pool.submit(() -> api(b,"PATCH","/privacy",Map.of("expectedVersion",1,"discoverable",false),200));
        int waiter = waitingOn(pid);
        search = pool.submit(() -> http.postForEntity("/api/v1/contacts/search",lookup,JsonNode.class));
        int reader = waitingOn(waiter);
        System.out.printf("Privacy fence holder=%d patch=%d search=%d%n",pid,waiter,reader);
      } finally { release.countDown(); }
      holder.get();
      assertFalse(patch.get().required("discoverable").booleanValue());
      assertEquals(404,search.get().getStatusCode().value());
    }
  }

  private int waitingOn(int pid) {
    long deadline = System.nanoTime()+Duration.ofSeconds(3).toNanos();
    do {
      var waiting = jdbc.queryForList("select pid from pg_stat_activity where ?=any(pg_blocking_pids(pid))",
          Integer.class,pid);
      if (!waiting.isEmpty()) return waiting.getFirst();
    } while (System.nanoTime()<deadline);
    throw new AssertionError("Missing PostgreSQL lock wait");
  }

  private UUID mediaUpload(Actor a,Opened ab,String name) throws Exception {
    byte[] bytes = ("%PDF-1.7\n" + name.repeat(50) + "\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);
    var h = headers(a);
    h.setContentType(org.springframework.http.MediaType.APPLICATION_PDF);
    h.set("Idempotency-Key", UUID.randomUUID().toString());
    h.set("X-Direct-Authority-Id",ab.grant().id().toString());
    h.set("X-File-Name",name+".pdf");
    h.set("X-Content-SHA256",java.util.HexFormat.of().formatHex(
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
    var upload = http.postForEntity("/api/v1/conversations/"+ab.conversation()+"/attachments",
        new HttpEntity<>(bytes,h),JsonNode.class);
    assertEquals(201,upload.getStatusCode().value(),()->String.valueOf(upload.getBody()));
    if (name.equals("restart")) {
      bytes[16] ^= 1;
      h.set("X-Content-SHA256",java.util.HexFormat.of().formatHex(
          java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
      assertEquals(409,http.postForEntity("/api/v1/conversations/"+ab.conversation()+"/attachments",
          new HttpEntity<>(bytes,h),JsonNode.class).getStatusCode().value());
    }
    return UUID.fromString(upload.getBody().required("attachmentId").asText());
  }

  private ResponseEntity<JsonNode> sendMedia(Actor a, Opened ab, UUID key, UUID... ids) {
    var h = headers(a);
    h.set(DirectRestContracts.AUTHORITY_HEADER,ab.grant().id().toString());
    var json = userMapper.createObjectNode().put("clientMessageId",key.toString()).put("type","MEDIA")
        .put("body","").putNull("replyToMessageId");
    json.set("attachmentIds",userMapper.valueToTree(ids));
    return http.postForEntity(messagesPath(ab),new HttpEntity<>(json,h),JsonNode.class);
  }

  @Test void settlementClockReversalAndExpiryNeverSpendSequence() throws Exception {
    Actor a=login("+12025552391"),b=login("+12025552392");
    var ab=wireOpen(a,b);
    UUID key=UUID.randomUUID();
    UUID future=mediaUpload(a,ab,"ahead"),expired=mediaUpload(a,ab,"past");
    // Only these two new disposable fixtures. Leave their deadlines untouched after denial.
    assertEquals(1,jdbc.update("update media_candidate_uploads set created_at=clock_timestamp()+interval '5 minutes' where id=?",future));
    assertEquals(1,jdbc.update("update media_candidate_uploads set created_at=clock_timestamp()-interval '25 hours', upload_expires_at=clock_timestamp()-interval '1 hour' where id=?",expired));
    for(UUID id:java.util.List.of(future,expired)){
      assertEquals(404,sendMedia(a,ab,key,id).getStatusCode().value());
      assertEquals(0,storage.watermark(ab.conversation()));
      assertEquals(0,messages(ab));
      assertEquals(1,jdbc.queryForObject("select count(*) from media_candidate_uploads where id=? and message_id is null",Integer.class,id));
    }
    UUID valid=mediaUpload(a,ab,"normal");
    var first=sendMedia(a,ab,key,valid);
    assertEquals(201,first.getStatusCode().value());
    assertEquals(first.getBody(),ok(sendMedia(a,ab,key,valid)));
    assertEquals(1,storage.watermark(ab.conversation()));
    assertEquals(1,messages(ab));
  }

  @Test void settlementReplayLiveAndHistory() throws Exception {
    Actor a=login("+12025552301"),b=login("+12025552302");
    var ab=wireOpen(a,b);
    var ba=wireOpen(b,a);
    allowHistory(b.user(),ab.conversation());
    UUID one=mediaUpload(a,ab,"one"),two=mediaUpload(a,ab,"two"),key=UUID.randomUUID();
    assertEquals(400,sendMedia(a,ab,key,one,one).getStatusCode().value());
    assertEquals(404,sendMedia(b,ba,key,one).getStatusCode().value());
    try(var peer=new Peer(b)) {
      assertEquals(201,subscribe(b,peer.generation,ab).getStatusCode().value());
      var response=sendMedia(a,ab,key,two,one);
      assertEquals(201,response.getStatusCode().value(),()->String.valueOf(response.getBody()));
      var data=response.getBody();
      var items=data.at("/message/attachments");
      assertEquals(2,items.size(), data::toString);
      assertEquals(two.toString(),items.get(0).required("attachmentId").asText());
      assertEquals("two.pdf",items.get(0).required("originalFileName").asText());
      assertEquals(items,data.at("/acknowledgement/attachments"));
      assertEquals(items,peer.next("message.live").at("/payload/attachments"));
      assertEquals(items,ok(get(messagesPath(ab),b)).at("/items/0/attachments"));
      assertEquals(data,ok(sendMedia(a,ab,key,two,one)));
      assertEquals(409,sendMedia(a,ab,key,one,two).getStatusCode().value());
      assertEquals(404,sendMedia(a,ab,UUID.randomUUID(),one).getStatusCode().value());
      assertEquals(1,storage.watermark(ab.conversation()));
      assertEquals(2,jdbc.queryForObject("select count(*) from media_candidate_uploads where message_id=?",
          Integer.class,UUID.fromString(data.at("/message/messageId").asText())));
    }
  }

  @Test void settlementRollbackAndConcurrentReuse() throws Exception {
    Actor a=login("+12025552303"),b=login("+12025552304");
    var ab=wireOpen(a,b);
    UUID one=mediaUpload(a,ab,"first"),two=mediaUpload(a,ab,"second");
    jdbc.update("update media_candidate_uploads set upload_expires_at=clock_timestamp() where id=?",two);
    assertEquals(404,sendMedia(a,ab,UUID.randomUUID(),one,two).getStatusCode().value());
    jdbc.execute("alter table media_candidate_uploads add constraint forced_link_failure check(id<>'"+one+"' or message_id is null)");
    try { assertEquals(503,sendMedia(a,ab,UUID.randomUUID(),one).getStatusCode().value()); }
    finally { jdbc.execute("alter table media_candidate_uploads drop constraint forced_link_failure"); }
    assertEquals(0,storage.watermark(ab.conversation()));
    assertEquals(0,messages(ab));
    try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
      var gate=new java.util.concurrent.CyclicBarrier(2);
      java.util.concurrent.Callable<Integer> send=()->{
        gate.await(5,TimeUnit.SECONDS);
        return sendMedia(a,ab,UUID.randomUUID(),one).getStatusCode().value();
      };
      var first=pool.submit(send);
      var second=pool.submit(send);
      assertEquals(java.util.Set.of(201,404),java.util.Set.of(first.get(),second.get()));
    }
    assertEquals(1,messages(ab));
    assertEquals(1,storage.watermark(ab.conversation()));
  }

  public static class RemoteNode {
    public static void main(String[] args) throws Exception {
      byte[] key=new byte[32];
      new java.security.SecureRandom().nextBytes(key);
      try(var host=new org.springframework.boot.builder.SpringApplicationBuilder(
          com.nexa.chat.backend.NexaBackend.class,ConflictHooks.class).profiles("direct-disposable-test")
          .run("--server.address=127.0.0.1","--server.port=0","--spring.flyway.enabled=false",
            "--nexa.media.direct-candidate.staging-directory="+System.getProperty("java.io.tmpdir"),
            "--nexa.media.direct-candidate.enabled=true","--nexa.media.settlement-candidate.enabled=true",
            "--nexa.auth.postgres-candidate.enabled=true","--nexa.user-api.enabled=true",
            "--nexa.privacy.postgres-candidate.enabled=true","--nexa.messaging.direct-rest.enabled=true",
            "--nexa.messaging.direct-rest.cursor-key="+java.util.Base64.getEncoder().encodeToString(key),
            "--nexa.messaging.direct-rest.cursor-key-id=37")) {
        Files.writeString(Path.of(args[0]),""+host.getBean(org.apache.catalina.connector.Connector.class).getLocalPort());
        System.in.read();
      }
    }
  }

  @Test void multiNodeBlockRetiresRemoteSubscription() throws Exception {
    Actor a=login("+12025552351"),b=login("+12025552352"),c=login("+12025552353");
    var ab=wireOpen(a,b);
    wireOpen(b,a);
    var bc=wireOpen(b,c);
    allowHistory(b.user(),ab.conversation());
    UUID upload=mediaUpload(a,ab,"restart"),key=UUID.randomUUID();
    var created=sendMedia(a,ab,key,upload);
    assertEquals(201,created.getStatusCode().value());
    withRemoteNode(false,(base,child) -> {
      var stored=ok(get(base+messagesPath(ab),b)).at("/items/0");
      assertEquals(created.getBody().required("message"),stored);
      var replay=headers(a);
      replay.set(DirectRestContracts.AUTHORITY_HEADER,ab.grant().id().toString());
      var body=userMapper.createObjectNode().put("clientMessageId",key.toString()).put("type","MEDIA")
          .put("body","").putNull("replyToMessageId");
      body.putArray("attachmentIds").add(upload.toString());
      assertEquals(created.getBody(),ok(http.postForEntity(base+messagesPath(ab),new HttpEntity<>(body,replay),JsonNode.class)));
      assertEquals(1,messages(ab));
      String url=base+"/api/v1/users/me/blocks/"+a.user();
      try(var peer=new Peer(b)) {
        var h=headers(b);
        h.set("X-Realtime-Connection",peer.generation);
        h.set("X-Nexa-Retirement","1");
        var sub=http.exchange("/realtime/subscriptions",HttpMethod.POST,
            new HttpEntity<>(Map.of("conversationId",ab.conversation()),h),JsonNode.class);
        assertEquals(201,sub.getStatusCode().value());
        long start=System.nanoTime();
        for(var method:List.of(HttpMethod.PUT,HttpMethod.PUT,HttpMethod.DELETE))
          assertEquals(204,http.exchange(url,method,new HttpEntity<>(headers(b)),Void.class).getStatusCode().value());
        var frame=peer.next("subscription.retired");
        System.out.printf("H06 DIRECT request-to-observation-ms=%d%n",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
        assertEquals(sub.getBody().required("subscriptionId"),frame.required("subscriptionId"));
        assertEquals("NOT_FOUND",frame.required("code").asText());
        assertEquals(1L,jdbc.queryForObject("select epoch from public.direct_retirements where conversation_id=?",Long.class,ab.conversation()));
        assertEquals(201,subscribe(b,peer.generation,bc).getStatusCode().value());
        System.out.printf("Remote block writer PID=%d observer PID=%d epoch=1%n",child.pid(),ProcessHandle.current().pid());
      }
    });
  }

  @FunctionalInterface
  interface RemoteCheck { void run(String base,Process child) throws Exception; }

  static void withRemoteNode(boolean groups,RemoteCheck check) throws Exception {
    Path file=Files.createTempFile("node",".args"),port=Files.createTempFile("node",".port");
    Files.writeString(file,"-cp\n\""+System.getProperty("java.class.path").replace('\\','/')+"\"\n");
    var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
        "@"+file,RemoteNode.class.getName(),port.toString()).redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.INHERIT);
    builder.environment().putAll(Map.of("SPRING_DATASOURCE_URL",DB.getJdbcUrl(),
        "SPRING_DATASOURCE_USERNAME",DB.getUsername(),"SPRING_DATASOURCE_PASSWORD",DB.getPassword(),
        "NEXA_AUTH_ISSUER",ISSUER,"NEXA_AUTH_SIGNING_KID",KEY_ID,"NEXA_AUTH_PRIVATE_KEY_FILE",privateKey.toString(),
        "NEXA_AUTH_PUBLIC_KEY_FILE",publicKey.toString(),"NEXA_AUTH_JWK_SET_URI","https://127.0.0.1:"+jwks.getAddress().getPort()+"/jwks"));
    if(groups) {
      builder.environment().putAll(Map.of(
          "NEXA_GROUPS_LIFECYCLE_CANDIDATE_ENABLED","true",
          "NEXA_TEST_ACCELERATION_ENABLED","true",
          "NEXA_GROUPS_MEMBERSHIP_PERIOD_CANDIDATE_ENABLED","true",
          "NEXA_GROUPS_POSTGRES_DIRECTORY_CANDIDATE_ENABLED","true"));
    }
    Process child=builder.start();
    try {
      long deadline=System.nanoTime()+java.time.Duration.ofSeconds(75).toNanos();
      while(child.isAlive() && Files.size(port)==0 && System.nanoTime()<deadline)
        child.waitFor(100,java.util.concurrent.TimeUnit.MILLISECONDS);
      assertTrue(child.isAlive() && Files.size(port)>0,"remote TLS host startup");
      String base="https://127.0.0.1:"+Files.readString(port);
      check.run(base,child);
    } finally {
      child.getOutputStream().close();
      if(!child.waitFor(10,java.util.concurrent.TimeUnit.SECONDS)) child.destroyForcibly().waitFor();
      Files.deleteIfExists(file);
      Files.deleteIfExists(port);
    }
  }

  private Actor login(String phone) {
    return loginExisting(phone, provision(phone));
  }

  private Actor loginExisting(String phone, UUID user) {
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
