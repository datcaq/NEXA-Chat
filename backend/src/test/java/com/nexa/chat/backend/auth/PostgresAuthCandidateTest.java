package com.nexa.chat.backend.auth;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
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
    matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/nexa_auth_disposable")
@Sql(scripts = "/auth-schema/schema-candidate.sql", executionPhase = ExecutionPhase.BEFORE_TEST_CLASS)
class PostgresAuthCandidateTest {
  private static final String PHONE_A = "+442079460958";
  private static final String PHONE_B = "+12025550123";
  private static final String PASSWORD_A = "disposable-fixture-a";
  private static final String PASSWORD_B = "disposable-fixture-b";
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
    properties.add("NEXA_AUTH_ISSUER", () -> "");
    properties.add("NEXA_AUTH_CANDIDATE_ISSUER", () -> "urn:nexa:disposable-auth-test");
    properties.add("NEXA_AUTH_SIGNING_KID", () -> "disposable-test-key");
    KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
    rsa.initialize(2048);
    var keys = rsa.generateKeyPair();
    Path privateKey = pem("PRIVATE KEY", keys.getPrivate().getEncoded());
    Path publicKey = pem("PUBLIC KEY", keys.getPublic().getEncoded());
    properties.add("NEXA_AUTH_PRIVATE_KEY_FILE", privateKey::toString);
    properties.add("NEXA_AUTH_PUBLIC_KEY_FILE", publicKey::toString);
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
