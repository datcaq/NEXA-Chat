package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.Sql.ExecutionPhase;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TEST_URL",
    matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/nexa_auth_combined_disposable")
@Sql(scripts = "/auth-schema/schema-candidate.sql", executionPhase = ExecutionPhase.BEFORE_TEST_CLASS)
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
  @Autowired AccessTokens access;
  private UUID a;
  private UUID b;

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry properties) throws Exception {
    properties.add("spring.datasource.url", () -> System.getenv("NEXA_DISPOSABLE_AUTH_TEST_URL"));
    properties.add("spring.datasource.username", () -> System.getenv("NEXA_DISPOSABLE_AUTH_TEST_USER"));
    properties.add("spring.datasource.password", () -> System.getenv("NEXA_DISPOSABLE_AUTH_TEST_PASSWORD"));
    properties.add("nexa.auth.postgres-candidate.enabled", () -> "true");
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
    jdbc.update("DELETE FROM nexa_auth_candidate.sessions");
    jdbc.update("DELETE FROM nexa_auth_candidate.accounts");
    a = provision(PHONE_A, PASSWORD_A, "Account A");
    b = provision(PHONE_B, PASSWORD_B, "Account B");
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
        assertRejected(route, bearer);
        assertEquals(503, profile(auth, a).getStatusCode().value());
      } finally {
        admin.execute("ALTER DATABASE nexa_auth_combined_disposable ALLOW_CONNECTIONS true");
      }
    }
    assertEquals(200, protectedGet(route, bearer).getStatusCode().value());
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
