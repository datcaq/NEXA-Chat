package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.messaging.CombinedDirectBackend;
import com.nexa.chat.backend.messaging.DirectMessagingService;
import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import com.nexa.chat.backend.messaging.DirectResponseAdmission;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.net.InetSocketAddress;
import java.security.KeyStore;
import java.security.interfaces.RSAPublicKey;
import java.sql.DriverManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterAll;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.Sql.ExecutionPhase;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TEST_URL",
    matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/nexa_auth_combined_disposable")
@Import(PostgresAuthCandidateTest.DirectFixtures.class)
@Sql(scripts = {"/auth-schema/schema-candidate.sql", "/db/direct-candidate/relationship-test-fixture.sql"},
    executionPhase = ExecutionPhase.BEFORE_TEST_CLASS)
class PostgresAuthCandidateTest {
  private static final String PHONE_A = "+442079460958";
  private static final String PHONE_B = "+12025550123";
  private static final String PASSWORD_A = "disposable-fixture-a";
  private static final String PASSWORD_B = "disposable-fixture-b";
  private static final String ISSUER = "urn:nexa:disposable-auth-test";
  private static final String KID = "disposable-test-key";
  private static java.security.KeyPair signingKeys;
  private static HttpsServer jwks;
  @Autowired TestRestTemplate http;
  @Autowired JdbcTemplate jdbc;
  @Autowired PostgresAuthStore store;
  @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
  @Autowired AccessTokens access;
  @Autowired JwtDecoder decoder;
  @Autowired CombinedDirectBackend direct;
  @Autowired RequestMappingHandlerMapping requestMappings;
  @Autowired FixtureRelationship relationship;
  private UUID a;
  private UUID b;

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry properties) throws Exception {
    properties.add("spring.datasource.url", () -> System.getenv("NEXA_DISPOSABLE_AUTH_TEST_URL"));
    properties.add("spring.datasource.username", () -> System.getenv("NEXA_DISPOSABLE_AUTH_TEST_USER"));
    properties.add("spring.datasource.password", () -> System.getenv("NEXA_DISPOSABLE_AUTH_TEST_PASSWORD"));
    properties.add("nexa.auth.postgres-candidate.enabled", () -> "true");
    properties.add("spring.flyway.locations", () -> "classpath:db/migration,classpath:db/direct-candidate");
    properties.add("NEXA_AUTH_ISSUER", () -> ISSUER);
    properties.add("spring.datasource.hikari.connection-timeout", () -> "2000");
    properties.add("NEXA_AUTH_SIGNING_KID", () -> KID);
    KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
    rsa.initialize(2048);
    var keys = rsa.generateKeyPair();
    signingKeys = keys;
    Path privateKey = pem("PRIVATE KEY", keys.getPrivate().getEncoded());
    Path publicKey = pem("PUBLIC KEY", keys.getPublic().getEncoded());
    properties.add("NEXA_AUTH_PRIVATE_KEY_FILE", privateKey::toString);
    properties.add("NEXA_AUTH_PUBLIC_KEY_FILE", publicKey::toString);
    if (System.getenv("NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE") != null) {
      startJwks((RSAPublicKey) keys.getPublic());
      properties.add("NEXA_AUTH_JWK_SET_URI",
          () -> "https://127.0.0.1:" + jwks.getAddress().getPort() + "/jwks");
    } else {
      properties.add("NEXA_AUTH_JWK_SET_URI", () -> "");
    }
  }

  private static void startJwks(RSAPublicKey publicKey) throws Exception {
    char[] password = System.getenv("NEXA_DISPOSABLE_TLS_PASSWORD").toCharArray();
    var store = KeyStore.getInstance("PKCS12");
    try (var in = Files.newInputStream(Path.of(System.getenv("NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE")))) {
      store.load(in, password);
    }
    var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    managers.init(store, password);
    var tls = SSLContext.getInstance("TLS");
    tls.init(managers.getKeyManagers(), null, null);
    java.util.Arrays.fill(password, (char) 0);
    byte[] data = new JWKSet(new RSAKey.Builder(publicKey).keyID(KID)
        .algorithm(JWSAlgorithm.RS256).build()).toString().getBytes(StandardCharsets.UTF_8);
    jwks = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    jwks.setHttpsConfigurator(new HttpsConfigurator(tls));
    jwks.createContext("/jwks", exchange -> {
      try (exchange) {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, data.length);
        exchange.getResponseBody().write(data);
      }
    });
    jwks.start();
  }

  @AfterAll
  static void closeJwks() {
    if (jwks != null) jwks.stop(0);
  }

  @BeforeEach
  void provisionDisposableAccounts() {
    relationship.onAdmission = () -> {};
    jdbc.update("DELETE FROM direct_test_relationship");
    jdbc.update("DELETE FROM nexa_auth_candidate.sessions");
    jdbc.update("DELETE FROM nexa_auth_candidate.accounts");
    a = provision(PHONE_A, PASSWORD_A, "Account A");
    b = provision(PHONE_B, PASSWORD_B, "Account B");
  }

  @Test
  void proofByteLimitRejectsTruncation() {
    String boundary = Character.toString(0x754c).repeat(24);
    assertTrue(PasswordProof.valid(boundary));
    assertTrue(!PasswordProof.valid(boundary+"a"));
    assertTrue(!PasswordProof.valid("a".repeat(73)));
    assertTrue(!PasswordProof.valid("  "));
  }

  @Test
  void passwordRotationRetiresEveryFamily() throws Exception {
    var first = success(login(PHONE_A,PASSWORD_A));
    var second = success(login(PHONE_A,PASSWORD_A));
    var other = success(login(PHONE_B,PASSWORD_B));
    var session = UUID.fromString(text(first,"sessionId"));
    var tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
    var rotation = new PasswordRotation(jdbc,tx,store::lockCurrentSession);
    var next = UUID.randomUUID().toString();
    jdbc.execute(new org.springframework.core.io.ClassPathResource("v4-candidate/V20261219_401__account_preferences.sql")
        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8).split(";")[0]);
    try {
      assertEquals(PasswordRotation.Result.DENIED,rotation.change(a,session,"wrong",next));
      assertEquals(PasswordRotation.Result.DENIED,rotation.change(a,session,PASSWORD_A,""));
      assertEquals(PasswordRotation.Result.DENIED,rotation.change(b,session,PASSWORD_B,next));
      tx.executeWithoutResult(status -> {
        assertEquals(PasswordRotation.Result.CHANGED,rotation.change(a,session,PASSWORD_A,next));
        status.setRollbackOnly();
      });
      assertTrue(store.authority().isCurrent(a,session));
      assertEquals(PasswordRotation.Result.CHANGED,rotation.change(a,session,PASSWORD_A,next));
      assertEquals(401,login(PHONE_A,PASSWORD_A).getStatusCode().value());
      success(login(PHONE_A,next));
      success(profile(other,b));
      for (var device : java.util.List.of(first,second)) {
        assertEquals(401,profile(device,a).getStatusCode().value());
        assertEquals(401,tokenPost(AuthRestController.REFRESH,text(device,"refreshToken")).getStatusCode().value());
      }
    } finally {
      jdbc.execute("drop table v4_password_attempts");
    }
  }

  @Test
  void bothAccountsLoginAndOnlyReceiveTheirOwnProfile() {
    JsonNode first = success(login(PHONE_A, PASSWORD_A));
    JsonNode second = success(login(PHONE_B, PASSWORD_B));
    assertNotEquals(text(first, "sessionId"), text(second, "sessionId"));
    assertEquals(a.toString(), text(first.required("user"), "id"));
    assertEquals(b.toString(), text(second.required("user"), "id"));
    assertEquals(a.toString(), text(success(profile(first, b)), "id"));
    assertEquals(b.toString(), text(success(profile(second, a)), "id"));
    var identity = access.verify(text(first, "accessToken")).orElseThrow();
    assertEquals(a, identity.userId());
    assertEquals(UUID.fromString(text(first, "sessionId")), identity.sessionId());
  }

  @Test
  void publicRejectionDoesNotDistinguishWrongPasswordFromUnknownNumber() {
    var wrong = login(PHONE_A, "wrong");
    var unknown = login("+14155552671", "wrong");
    assertEquals(401, wrong.getStatusCode().value());
    assertEquals(401, unknown.getStatusCode().value());
    assertEquals("INVALID_CREDENTIALS", text(wrong.getBody(), "code"));
    assertEquals(text(wrong.getBody(), "code"), text(unknown.getBody(), "code"));
    assertEquals(text(wrong.getBody(), "message"), text(unknown.getBody(), "message"));
    assertEquals(0, sessions());
  }

  @Test
  void concurrentRefreshCommitsOnlyOneSuccessorAndRevokesTheReusedFamily() throws Exception {
    JsonNode first = success(login(PHONE_A, PASSWORD_A));
    JsonNode other = success(login(PHONE_A, PASSWORD_A));
    String previous = hash(text(first, "refreshToken"));
    var executor = Executors.newFixedThreadPool(2);
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try {
      var left = executor.submit(() -> rotateTogether(previous, hash("left-fixture"), ready, start));
      var right = executor.submit(() -> rotateTogether(previous, hash("right-fixture"), ready, start));
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      assertEquals(1, (left.get(10, TimeUnit.SECONDS) ? 1 : 0) + (right.get(10, TimeUnit.SECONDS) ? 1 : 0));
    } finally {
      start.countDown();
      executor.shutdownNow();
    }
    UUID retired = UUID.fromString(text(first, "sessionId"));
    assertEquals(2, jdbc.queryForObject("""
        SELECT count(*) FROM nexa_auth_candidate.refresh_credentials WHERE session_id = ?
        """, Integer.class, retired));
    assertFalse(store.authority().isCurrent(a, retired));
    assertEquals(401, profile(first, a).getStatusCode().value());
    assertEquals(200, profile(other, a).getStatusCode().value());
  }

  @Test
  void refreshPreservesSessionAndLogoutIsIdempotentWithoutRevokingAnotherSession() {
    JsonNode first = success(login(PHONE_A, PASSWORD_A));
    JsonNode second = success(login(PHONE_B, PASSWORD_B));
    JsonNode rotated = success(tokenPost(AuthRestController.REFRESH, text(first, "refreshToken")));
    assertEquals(text(first, "sessionId"), text(rotated, "sessionId"));
    assertEquals(Instant.parse(text(first, "refreshExpiresAt")),
        Instant.parse(text(rotated, "refreshExpiresAt")));
    for (int i = 0; i < 2; i++) {
      var result = tokenPost(AuthRestController.LOGOUT, text(rotated, "refreshToken"));
      assertEquals(204, result.getStatusCode().value());
      assertNull(result.getBody());
    }
    assertEquals(401, profile(rotated, a).getStatusCode().value());
    assertEquals(200, profile(second, b).getStatusCode().value());
  }

  @Test
  void failedInsertsRollBackSessionOpenAndRefreshConsumption() throws Exception {
    JsonNode active = success(login(PHONE_A, PASSWORD_A));
    String activeHash = hash(text(active, "refreshToken"));
    Instant now = Instant.now();
    assertThrows(DataIntegrityViolationException.class,
        () -> store.open(b, activeHash, now, now.plusSeconds(120)));
    assertEquals(1, sessions());

    JsonNode other = success(login(PHONE_B, PASSWORD_B));
    assertThrows(DataIntegrityViolationException.class,
        () -> store.rotate(activeHash, hash(text(other, "refreshToken")), now));
    assertTrue(store.rotate(activeHash, hash("unique-after-rollback"), now).isPresent());
    assertEquals(200, profile(active, a).getStatusCode().value());
  }

  @Test
  void databaseStoresOnlyEncodedPasswordAndRefreshHash() throws Exception {
    JsonNode auth = success(login(PHONE_A, PASSWORD_A));
    String storedPassword = jdbc.queryForObject("""
        SELECT password_hash FROM nexa_auth_candidate.accounts WHERE user_id = ?
        """, String.class, a);
    assertNotEquals(PASSWORD_A, storedPassword);
    assertTrue(PasswordEncoderFactories.createDelegatingPasswordEncoder().matches(PASSWORD_A, storedPassword));
    String persisted = jdbc.queryForObject("""
        SELECT token_hash FROM nexa_auth_candidate.refresh_credentials WHERE session_id = ?
        """, String.class, UUID.fromString(text(auth, "sessionId")));
    assertEquals(hash(text(auth, "refreshToken")), persisted);
    assertNotEquals(text(auth, "refreshToken"), persisted);
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
  void resourceServerUsesRealAuthTokensAndPreservesGroupAclAfterLogout() throws Exception {
    UUID groupA = groupOf(a, "group A");
    UUID groupB = groupOf(b, "group B");
    JsonNode first = success(login(PHONE_A, PASSWORD_A));
    JsonNode second = success(login(PHONE_B, PASSWORD_B));
    assertNotEquals(text(first, "sessionId"), text(second, "sessionId"));
    assertEquals(a.toString(), text(success(profile(first, b)), "id"));
    assertEquals(b.toString(), text(success(profile(second, a)), "id"));

    String bearerA = text(first, "accessToken");
    String bearerB = text(second, "accessToken");
    String route = "/api/v1/groups/";
    var aDetail = success(protectedGet(route + groupA, bearerA));
    assertEquals(groupA.toString(), aDetail.required("conversation").required("id").textValue());
    assertEquals("OWNER", text(aDetail, "myRole"));
    assertEquals(404, protectedGet(route + groupB, bearerA).getStatusCode().value());
    assertEquals(404, protectedGet(route + groupA, bearerB).getStatusCode().value());

    JWTClaimsSet claims = SignedJWT.parse(bearerA).getJWTClaimsSet();
    var other = KeyPairGenerator.getInstance("RSA");
    other.initialize(2048);
    assertRejected(route + groupA, signed(claims, other.generateKeyPair().getPrivate()));
    assertRejected(route + groupA, signed(new JWTClaimsSet.Builder(claims)
        .issuer("urn:other-test-issuer").build(), signingKeys.getPrivate()));
    assertRejected(route + groupA, signed(new JWTClaimsSet.Builder(claims)
        .audience("other-api").build(), signingKeys.getPrivate()));
    assertRejected(route + groupA, signed(new JWTClaimsSet.Builder(claims)
        .claim("sid", UUID.randomUUID().toString()).build(), signingKeys.getPrivate()));
    assertRejected(route + groupA, signed(new JWTClaimsSet.Builder(claims)
        .claim("sid", text(second, "sessionId")).build(), signingKeys.getPrivate()));

    assertEquals(204, tokenPost(AuthRestController.LOGOUT, text(first, "refreshToken"))
        .getStatusCode().value());
    assertRejected(route + groupA, bearerA);
    assertEquals(401, profile(first, a).getStatusCode().value());
    assertEquals(200, protectedGet(route + groupB, bearerB).getStatusCode().value());
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
  void persistentAuthorityFailsClosedWhileDisposableDatabaseRejectsConnections() throws Exception {
    UUID group = groupOf(a, "outage group");
    JsonNode auth = success(login(PHONE_A, PASSWORD_A));
    String bearer = text(auth, "accessToken");
    String route = "/api/v1/groups/" + group;
    assertEquals(200, protectedGet(route, bearer).getStatusCode().value());
    String adminUrl = System.getenv("NEXA_DISPOSABLE_AUTH_TEST_URL")
        .replace("/nexa_auth_combined_disposable", "/postgres");
    try (var db = DriverManager.getConnection(adminUrl, System.getenv("NEXA_DISPOSABLE_AUTH_TEST_USER"),
             System.getenv("NEXA_DISPOSABLE_AUTH_TEST_PASSWORD"));
         var admin = db.createStatement()) {
      admin.execute("ALTER DATABASE nexa_auth_combined_disposable ALLOW_CONNECTIONS false");
      try {
        admin.execute("""
            SELECT pg_terminate_backend(pid) FROM pg_stat_activity
            WHERE datname = 'nexa_auth_combined_disposable'
            """);
        var unavailable = protectedGet(route, bearer);
        assertEquals(503, unavailable.getStatusCode().value());
        assertEquals("AUTHORITY_UNAVAILABLE", text(unavailable.getBody(), "code"));
        assertEquals(503, profile(auth, a).getStatusCode().value());
      } finally {
        admin.execute("ALTER DATABASE nexa_auth_combined_disposable ALLOW_CONNECTIONS true");
        if (jdbc.getDataSource() instanceof com.zaxxer.hikari.HikariDataSource pool) {
          pool.getHikariPoolMXBean().softEvictConnections();
        }
      }
    }
    assertEquals(200, protectedGet(route, bearer).getStatusCode().value());
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
  void directPersistsAndEnforcesPairAccessUsingThreeRealLogins() {
    UUID c = provision("+12025550144", "disposable-fixture-c", "Account C");
    Jwt first = verified(PHONE_A, PASSWORD_A);
    Jwt second = verified(PHONE_B, PASSWORD_B);
    Jwt outsider = verified("+12025550144", "disposable-fixture-c");
    assertEquals(c.toString(), outsider.getSubject());
    UUID binding = grant(a, b);
    UUID conversation = as(first, () -> direct.open(b));
    assertEquals(conversation, as(second, () -> direct.open(a)));
    Send send = new Send(conversation, UUID.randomUUID(), binding, "first");
    var original = as(first, () -> direct.send(send));
    assertEquals(a, original.senderId());
    assertEquals(original, as(first, () -> direct.send(send)));
    assertEquals(1, messageCount(conversation));
    var conflict = assertThrows(DirectMessagingService.Rejected.class,
        () -> as(first, () -> direct.send(new Send(conversation, send.clientMessageId(), binding, "other"))));
    assertEquals(DirectMessagingService.Failure.IDEMPOTENCY_CONFLICT, conflict.failure());

    as(second, () -> direct.send(new Send(conversation, UUID.randomUUID(), binding, "reply")));
    var firstPage = as(second, () -> direct.history(conversation, null, 1));
    assertEquals(List.of(original), firstPage.messages());
    var secondPage = as(second, () -> direct.history(conversation, firstPage.next(), 1));
    assertEquals(b, secondPage.messages().getFirst().senderId());
    assertThrows(DirectMessagingService.Rejected.class,
        () -> as(outsider, () -> direct.history(conversation, null, 20)));
    assertThrows(DirectMessagingService.Rejected.class,
        () -> as(outsider, () -> direct.send(new Send(conversation, UUID.randomUUID(), binding, "denied"))));
    assertEquals(2, messageCount(conversation));

    for (String blockColumn : List.of("block_low", "block_high")) {
      jdbc.update("UPDATE direct_test_relationship SET " + blockColumn + " = true WHERE binding = ?", binding);
      assertThrows(DirectMessagingService.Rejected.class, () -> as(first, () -> direct.open(b)));
      assertThrows(DirectMessagingService.Rejected.class,
          () -> as(second, () -> direct.history(conversation, null, 20)));
      jdbc.update("UPDATE direct_test_relationship SET " + blockColumn + " = false WHERE binding = ?", binding);
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
  void logoutWaitsForSendCommitAndDeniesItsPostCommitResponse() throws Exception {
    JsonNode auth = success(login(PHONE_A, PASSWORD_A));
    Jwt first = decoder.decode(text(auth, "accessToken"));
    UUID binding = grant(a, b);
    UUID conversation = as(first, () -> direct.open(b));
    Send send = new Send(conversation, UUID.randomUUID(), binding, "committed");
    var entered = new java.util.concurrent.CompletableFuture<Integer>();
    var finishStorage = new CountDownLatch(1);
    var logoutCommitted = new CountDownLatch(1);
    relationship.onAdmission = () -> {
      if (entered.complete(backendPid())) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
          @Override public void afterCommit() { await(logoutCommitted); }
        });
        await(finishStorage);
      }
    };
    try (var workers = Executors.newFixedThreadPool(2)) {
      var sent = workers.submit(() -> assertThrows(DirectResponseAdmission.Rejected.class,
          () -> as(first, () -> direct.send(send))));
      try {
        int holder = entered.get(6, TimeUnit.SECONDS);
        var logout = workers.submit(() -> {
          try {
            return tokenPost(AuthRestController.LOGOUT, text(auth, "refreshToken")).getStatusCode().value();
          } finally {
            logoutCommitted.countDown();
          }
        });
        assertRowLockWait(holder, "logout after DIRECT write admission");
        finishStorage.countDown();
        assertEquals(204, logout.get(8, TimeUnit.SECONDS));
        assertEquals(DirectResponseAdmission.Failure.DENIED, sent.get(8, TimeUnit.SECONDS).failure());
      } finally {
        finishStorage.countDown();
        logoutCommitted.countDown();
      }
    }
    assertEquals(1, messageCount(conversation));
    assertThrows(DirectMessagingService.Rejected.class,
        () -> as(first, () -> direct.history(conversation, null, 20)));
    assertEquals(401, profile(auth, a).getStatusCode().value());
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
  void sendWaitsForRevocationCommitAndDoesNotWrite() throws Exception {
    JsonNode auth = success(login(PHONE_A, PASSWORD_A));
    Jwt first = decoder.decode(text(auth, "accessToken"));
    UUID binding = grant(a, b);
    UUID conversation = as(first, () -> direct.open(b));
    Send send = new Send(conversation, UUID.randomUUID(), binding, "must not commit");
    var entered = new java.util.concurrent.CompletableFuture<Integer>();
    var finishRevoke = new CountDownLatch(1);
    String hash = hash(text(auth, "refreshToken"));
    try (var workers = Executors.newFixedThreadPool(2)) {
      var revoking = workers.submit(() -> store.withLockedCredential(hash, (credential, mutation) -> {
        mutation.revokeFamilyAndSession(Instant.now());
        entered.complete(backendPid());
        await(finishRevoke);
        return true;
      }).orElseThrow());
      try {
        int holder = entered.get(6, TimeUnit.SECONDS);
        var sent = workers.submit(() -> assertThrows(DirectMessagingService.Rejected.class,
            () -> as(first, () -> direct.send(send))));
        assertRowLockWait(holder, "DIRECT admission after Auth revocation");
        finishRevoke.countDown();
        assertTrue(revoking.get(8, TimeUnit.SECONDS));
        assertEquals(DirectMessagingService.Failure.DENIED, sent.get(8, TimeUnit.SECONDS).failure());
      } finally {
        finishRevoke.countDown();
      }
    }
    assertEquals(0, messageCount(conversation));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
  void blockWriterHoldsThePairFenceBeforeDirectCanAdmitSend() throws Exception {
    Jwt first = verified(PHONE_A, PASSWORD_A);
    UUID binding = grant(a, b);
    UUID conversation = as(first, () -> direct.open(b));
    Send send = new Send(conversation, UUID.randomUUID(), binding, "must not commit");
    var locked = new java.util.concurrent.CompletableFuture<Integer>();
    var commit = new CountDownLatch(1);
    String pairKey = a.toString().compareTo(b.toString()) < 0 ? a + ":" + b : b + ":" + a;
    var tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
    try (var workers = Executors.newFixedThreadPool(2)) {
      var writer = workers.submit(() -> tx.executeWithoutResult(status -> {
        // Test writer uses the existing DIRECT pair lock before affecting a grant.
        jdbc.query("select pg_advisory_xact_lock(?, hashtext(?))", rows -> {},
            0x4e584441, pairKey);
        jdbc.update("update direct_test_relationship set block_low = true where binding = ?", binding);
        locked.complete(backendPid());
        await(commit);
      }));
      try {
        int holder = locked.get(6, TimeUnit.SECONDS);
        var sender = workers.submit(() -> assertThrows(DirectMessagingService.Rejected.class,
            () -> as(first, () -> direct.send(send))));
        assertLockWait(holder, "DIRECT admission after block", "%pg_advisory_xact_lock%");
        commit.countDown();
        writer.get(8, TimeUnit.SECONDS);
        assertEquals(DirectMessagingService.Failure.DENIED, sender.get(8, TimeUnit.SECONDS).failure());
      } finally {
        commit.countDown();
      }
    }
    assertEquals(0, messageCount(conversation));
  }

  private Jwt verified(String phone, String password) {
    return decoder.decode(text(success(login(phone, password)), "accessToken"));
  }

  private static <T> T as(Jwt jwt, Supplier<T> action) {
    var previous = SecurityContextHolder.getContext();
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    SecurityContextHolder.setContext(context);
    try {
      return action.get();
    } finally {
      SecurityContextHolder.setContext(previous);
    }
  }

  private UUID grant(UUID left, UUID right) {
    boolean ascending = left.toString().compareTo(right.toString()) < 0;
    UUID binding = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO direct_test_relationship(account_low, account_high, binding) VALUES (?, ?, ?)
        """, ascending ? left : right, ascending ? right : left, binding);
    return binding;
  }

  private int messageCount(UUID conversation) {
    return jdbc.queryForObject("SELECT count(*) FROM direct_text_messages WHERE conversation_id = ?",
        Integer.class, conversation);
  }

  private int backendPid() {
    return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
  }

  private void assertRowLockWait(int holder, String scenario) throws InterruptedException {
    assertLockWait(holder, scenario, "%FOR UPDATE OF s, a%");
  }

  private void assertLockWait(int holder, String scenario, String queryPattern) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    do {
      var waiters = jdbc.queryForList("""
          SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))
            AND wait_event_type = 'Lock' AND query LIKE ?
          """, Integer.class, holder, queryPattern);
      if (!waiters.isEmpty()) {
        System.out.printf("C5 %s: PostgreSQL waiter pid=%d blocked by pid=%d%n",
            scenario, waiters.getFirst(), holder);
        return;
      }
      Thread.sleep(20);
    } while (System.nanoTime() < deadline);
    fail("Expected PostgreSQL lock contention for " + scenario);
  }

  private static void await(CountDownLatch signal) {
    try {
      assertTrue(signal.await(8, TimeUnit.SECONDS));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class DirectFixtures {
    @Bean FixtureRelationship directTestRelationship(JdbcTemplate jdbc) {
      return new FixtureRelationship(jdbc);
    }
  }

  // Test policy only. Both block directions and the current grant live in disposable PostgreSQL.
  static final class FixtureRelationship implements Authority {
    private final JdbcTemplate jdbc;
    volatile Runnable onAdmission = () -> {};

    FixtureRelationship(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public UUID authenticate(Caller caller) {
      throw new AssertionError("Only the verified principal may establish caller identity");
    }

    @Override public boolean mayOpen(Caller caller, UUID account, AccountPair pair) {
      return mayDisclose(caller, account, pair);
    }

    @Override public boolean mayDisclose(Caller caller, UUID account, AccountPair pair) {
      return binding(pair).isPresent();
    }

    @Override public Admission admission(Caller caller, UUID account, AccountPair pair, UUID original) {
      onAdmission.run();
      return binding(pair).filter(original::equals).isPresent() ? Admission.ACTIVE : Admission.DENIED;
    }

    private Optional<UUID> binding(AccountPair pair) {
      return jdbc.query("""
          SELECT binding FROM direct_test_relationship WHERE account_low = ? AND account_high = ?
            AND NOT block_low AND NOT block_high
          """, (row, index) -> row.getObject(1, UUID.class), pair.low(), pair.high()).stream().findFirst();
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
  void combinedBackendLeavesProvisionalDirectRestUnregisteredByDefault() {
    JsonNode auth = success(login(PHONE_A, PASSWORD_A));
    String bearer = text(auth, "accessToken");
    assertEquals(a.toString(), text(success(profile(auth, b)), "id"));
    UUID group = groupOf(a, "Available group");
    assertEquals(200, protectedGet("/api/v1/groups/" + group, bearer).getStatusCode().value());

    assertFalse(requestMappings.getHandlerMethods().keySet().stream()
        .flatMap(mapping -> mapping.getPatternValues().stream())
        .anyMatch(path -> path.startsWith("/api/v1/conversations")));
  }

  private UUID groupOf(UUID owner, String title) {
    UUID group = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO public.conversations(id, type, title, created_at, updated_at)
        VALUES (?, 'GROUP', ?, now(), now())
        """, group, title);
    jdbc.update("""
        INSERT INTO public.conversation_members
        (id, conversation_id, user_id, role, status, joined_at)
        VALUES (?, ?, ?, 'OWNER', 'ACTIVE', now())
        """, UUID.randomUUID(), group, owner);
    return group;
  }

  private ResponseEntity<JsonNode> protectedGet(String path, String bearer) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(bearer);
    return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
  }

  private void assertRejected(String route, String bearer) {
    var response = protectedGet(route, bearer);
    assertEquals(401, response.getStatusCode().value());
    assertEquals("UNAUTHENTICATED", text(response.getBody(), "code"));
  }

  private static String signed(JWTClaimsSet claims, java.security.PrivateKey key) throws Exception {
    var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID).build(), claims);
    token.sign(new RSASSASigner(key));
    return token.serialize();
  }

  private boolean rotateTogether(String previous, String replacement, CountDownLatch ready,
      CountDownLatch start) throws Exception {
    ready.countDown();
    assertTrue(start.await(10, TimeUnit.SECONDS));
    return store.rotate(previous, replacement, Instant.now()).isPresent();
  }

  private UUID provision(String phone, String password, String name) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO public.users(id) VALUES (?)", id);
    jdbc.update("""
        INSERT INTO nexa_auth_candidate.accounts
        (user_id, phone_e164, password_hash, enabled, display_name, profile_complete)
        VALUES (?, ?, ?, true, ?, true)
        """, id, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password), name);
    return id;
  }

  private int sessions() {
    return jdbc.queryForObject("SELECT count(*) FROM nexa_auth_candidate.sessions", Integer.class);
  }

  private ResponseEntity<JsonNode> login(String phone, String password) {
    return http.postForEntity(AuthRestController.LOGIN,
        Map.of("phoneE164", phone, "password", password), JsonNode.class);
  }

  private ResponseEntity<JsonNode> profile(JsonNode context, UUID attemptedOverride) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(text(context, "accessToken"));
    return http.exchange(AuthRestController.PROFILE + "?userId=" + attemptedOverride,
        HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
  }

  private ResponseEntity<JsonNode> tokenPost(String route, String refresh) {
    return http.postForEntity(route, Map.of("refreshToken", refresh), JsonNode.class);
  }

  private static JsonNode success(ResponseEntity<JsonNode> result) {
    assertEquals(200, result.getStatusCode().value());
    return result.getBody();
  }

  private static String text(JsonNode node, String field) { return node.required(field).textValue(); }

  private static String hash(String token) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
        .digest(token.getBytes(StandardCharsets.UTF_8)));
  }

  private static Path pem(String label, byte[] bytes) throws Exception {
    Path file = Files.createTempFile("nexa-disposable-test-", ".pem");
    file.toFile().deleteOnExit();
    return Files.writeString(file, "-----BEGIN " + label + "-----\n"
        + Base64.getEncoder().encodeToString(bytes) + "\n-----END " + label + "-----\n");
  }
}
