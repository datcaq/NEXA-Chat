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
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate"
})
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CombinedPersistentBackendPostgresTest {
  private static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine");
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
        .noneMatch(handler -> handler.getBeanType().equals(DirectMessagingController.class)));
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

  private Actor login(String phone) {
    UUID user = UUID.randomUUID();
    jdbc.update("INSERT INTO users(id) VALUES (?)", user);
    jdbc.update("""
        INSERT INTO nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled)
        VALUES (?,?,?,true)
        """, user, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(PASSWORD));
    assertTrue(writer.registerAccountEligibility(user, true));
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
    UUID group = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO conversations(id,type,title,created_at,updated_at)
        VALUES (?,'GROUP','Persistent ACL',statement_timestamp(),statement_timestamp())
        """, group);
    jdbc.update("""
        INSERT INTO conversation_members(id,conversation_id,user_id,role,status,joined_at)
        VALUES (?,?,?,'OWNER','ACTIVE',statement_timestamp()),(?,?,?,'MEMBER','ACTIVE',statement_timestamp())
        """, UUID.randomUUID(), group, owner.user(), UUID.randomUUID(), group, member.user());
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
