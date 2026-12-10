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
    "server.address=127.0.0.1", "nexa.auth.postgres-candidate.enabled=true",
    "nexa.privacy.postgres-candidate.enabled=true", "nexa.groups.postgres-directory-candidate.enabled=true",
    "nexa.groups.membership-period-candidate.enabled=true", "nexa.messaging.group-candidate.enabled=true",
    "nexa.messaging.group-candidate.cursor-ttl-seconds=600", "nexa.messaging.group-candidate.max-body-bytes=16000",
    "nexa.messaging.group-candidate.lock-timeout-ms=750",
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
    properties.add("nexa.messaging.group-candidate.cursor-key", () -> Base64.getEncoder().encodeToString(key));
  }
  @BeforeAll static void schema(@Autowired JdbcTemplate jdbc, @Autowired PlatformTransactionManager manager) throws Exception {
    GroupCandidateOperationsPostgresTest.schema(jdbc, manager);
  }
  @AfterAll static void stop() throws Exception { CombinedPersistentBackendPostgresTest.stopJwks(); }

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

  private void checkRetirement(DirectWebSocketGateway.Stage stage) throws Exception {
    Actor a = actor(), b = actor(); UUID group = group(a, b);
    try (var left = new Peer(a); var right = new Peer(b)) {
      assertEquals(201, subscribe(b, right.generation, group).getStatusCode().value());
      var gate = barrier.arm(stage, group, b.id());
      try {
        left.send(group, UUID.randomUUID(), "Must remain concealed after retirement");
        left.next("group.message.ack"); assertTrue(gate.reached().await(8, TimeUnit.SECONDS));
        retire(group, b); gate.release().countDown();
        assertTrue(gate.finished().await(8, TimeUnit.SECONDS)); assertNoFrame(right);
        assertEquals(404, subscribe(b, right.generation, group).getStatusCode().value());
        assertEquals(1, count(group));
      } finally { gate.release().countDown(); }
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

  private ResponseEntity<JsonNode> subscribe(Actor actor, String generation, UUID group) {
    var headers = new HttpHeaders(); headers.setBearerAuth(actor.bearer()); headers.set("X-Realtime-Connection", generation);
    return http.exchange("/realtime/subscriptions", HttpMethod.POST,
        new HttpEntity<>(Map.of("conversationId", group), headers), JsonNode.class);
  }
  private Actor actor() {
    UUID id = UUID.randomUUID(); String phone = "+1202555" + phones.incrementAndGet(), password = UUID.randomUUID().toString();
    jdbc.update("insert into users(id) values (?)", id);
    jdbc.update("insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled) values (?,?,?,true)",
        id, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password));
    assertTrue(relationships.registerAccountEligibility(id, true));
    var result = http.postForEntity("/api/v1/auth/login", Map.of("phoneE164", phone, "password", password), JsonNode.class);
    assertEquals(200, result.getStatusCode().value()); var auth = result.getBody(); assertNotNull(auth);
    String bearer = auth.required("accessToken").asText();
    var caller = VerifiedCaller.fromAuthentication(new JwtAuthenticationToken(decoder.decode(bearer), List.of()));
    assertNotNull(caller); return new Actor(id, bearer, auth.required("refreshToken").asText(), caller);
  }
  private UUID group(Actor owner, Actor member) {
    UUID group = membership.create(owner.id(), owner.caller().sessionId(), UUID.randomUUID().toString(),
        new GroupContracts.Create("GROUP shared WSS candidate", List.of())).group().conversation().id;
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
      jdbc.update("insert into conversation_members(id,conversation_id,user_id,role,status,joined_at) values (?,?,?,'MEMBER','ACTIVE',clock_timestamp())",
          UUID.randomUUID(), group, member.id());
    }); return group;
  }
  private void retire(UUID group, Actor actor) {
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
      jdbc.update("update conversation_members set status='REMOVED',left_at=clock_timestamp() where conversation_id=? and user_id=?",
          group, actor.id());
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
    @Override public void close() { socket.abort(); }
  }
}
