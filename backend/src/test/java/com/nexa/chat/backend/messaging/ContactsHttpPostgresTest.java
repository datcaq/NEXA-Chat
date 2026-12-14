package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "nexa.contacts.candidate.enabled=true")
class ContactsHttpPostgresTest extends CombinedPersistentBackendPostgresTest {
  private static final String ROOT = "/api/v1/contacts";
  private static final String PASSWORD = "disposable-contacts-only";

  @Test
  void aFindsBAndConcurrentRetryCreatesOneRequestOnlyRecipientCanAccept() throws Exception {
    Person a = account("+442079460181"), b = account("+12025550682"), c = account("+12025550683");
    assertEquals(404, search(a, b.phone()).getStatusCode().value());
    discoverable(b);
    var result = success(search(a, b.phone()));
    assertEquals(b.id().toString(), result.required("person").required("id").asText());
    assertFalse(result.toString().contains(b.phone()));
    assertEquals(404, search(b, a.phone()).getStatusCode().value());

    UUID key = UUID.randomUUID();
    var request = Map.of("recipientId", b.id(), "operationId", key);
    var start = new CountDownLatch(1);
    try (var workers = Executors.newFixedThreadPool(2)) {
      var one = workers.submit(() -> { assertTrue(start.await(5, TimeUnit.SECONDS)); return submit(a, request); });
      var two = workers.submit(() -> { assertTrue(start.await(5, TimeUnit.SECONDS)); return submit(a, request); });
      start.countDown();
      assertEquals(key.toString(), success(one.get(12, TimeUnit.SECONDS)).required("id").asText());
      assertEquals(key.toString(), success(two.get(12, TimeUnit.SECONDS)).required("id").asText());
    }
    UUID pairId = jdbc.queryForObject("""
        select id from nexa_relationship_candidate.relationship_pairs where account_low=? and account_high=?
        """, UUID.class, AccountPair.of(a.id(), b.id()).low(), AccountPair.of(a.id(), b.id()).high());
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.friend_requests where pair_id=?
        """, Integer.class, pairId));
    assertEquals(409, submit(a, Map.of("recipientId", b.id(), "operationId", UUID.randomUUID()))
        .getStatusCode().value());
    assertEquals(0, success(read(a, "/friend-requests/incoming")).size());
    assertEquals(0, success(read(c, "/friend-requests/incoming")).size());
    assertEquals(a.id().toString(), success(read(b, "/friend-requests/incoming")).get(0)
        .required("sender").required("id").asText());
    assertEquals(404, resolve(a, key, "accept").getStatusCode().value());
    assertEquals(404, resolve(c, key, "accept").getStatusCode().value());
    assertEquals("ACCEPTED", success(resolve(b, key, "accept")).required("status").asText());
    assertEquals("ACCEPTED", success(resolve(b, key, "accept")).required("status").asText());
    assertEquals("ACCEPTED", success(submit(a, request)).required("status").asText());
    assertEquals(0, success(read(b, "/friend-requests/incoming")).size());
    assertEquals(b.id().toString(), success(read(a, "/friends")).get(0).required("id").asText());
    assertEquals(a.id().toString(), success(read(b, "/friends")).get(0).required("id").asText());
    assertEquals(0, success(read(c, "/friends")).size());
    assertEquals(0, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_consents where pair_id=?
        """, Integer.class, pairId));
    assertEquals(0, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_authority_grants where pair_id=?
        """, Integer.class, pairId));
  }

  @Test
  void rejectBlockEligibilityRevocationAndAuthorityOutageFailClosed() {
    Person a = account("+442079460184"), b = account("+12025550685");
    discoverable(b);
    var pair = AccountPair.of(a.id(), b.id());
    for (UUID blocker : java.util.List.of(a.id(), b.id())) {
      writer.block(pair, blocker);
      assertEquals(404, search(a, b.phone()).getStatusCode().value());
      assertEquals(404, submit(a, Map.of("recipientId", b.id(), "operationId", UUID.randomUUID()))
          .getStatusCode().value());
      writer.unblock(pair, blocker);
    }
    UUID key = UUID.randomUUID();
    success(submit(a, Map.of("recipientId", b.id(), "operationId", key)));
    writer.setAccountEligibility(Map.of(a.id(), false));
    assertEquals(0, success(read(b, "/friend-requests/incoming")).size());
    assertEquals(404, resolve(b, key, "accept").getStatusCode().value());
    writer.setAccountEligibility(Map.of(a.id(), true));
    assertEquals("REJECTED", success(resolve(b, key, "reject")).required("status").asText());
    assertEquals("REJECTED", success(resolve(b, key, "reject")).required("status").asText());
    assertEquals(409, resolve(b, key, "accept").getStatusCode().value());
    assertEquals(0, success(read(b, "/friends")).size());
    assertEquals("REJECTED", jdbc.queryForObject("""
        select status from nexa_relationship_candidate.friend_requests where id=? and resolved_at is not null
        """, String.class, key));
    jdbc.execute("alter table nexa_relationship_candidate.user_discovery_settings rename to hidden_test_settings");
    try {
      var outage = search(a, b.phone());
      assertEquals(503, outage.getStatusCode().value());
      assertEquals("AUTHORITY_UNAVAILABLE", outage.getBody().required("code").asText());
      assertEquals("no-store", outage.getHeaders().getCacheControl());
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.hidden_test_settings rename to user_discovery_settings");
    }
    assertEquals(204, http.postForEntity("/api/v1/auth/logout", Map.of("refreshToken", a.refresh()),
        Void.class).getStatusCode().value());
    assertEquals(401, read(a, "/friends").getStatusCode().value());
  }

  private Person account(String phone) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into users(id) values (?)", id);
    jdbc.update("""
        insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,display_name,enabled)
        values (?,?,?,?,true)
        """, id, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(PASSWORD), "Public fixture");
    assertTrue(writer.registerAccountEligibility(id, true));
    var auth = success(http.postForEntity("/api/v1/auth/login", Map.of("phoneE164", phone, "password", PASSWORD),
        JsonNode.class));
    return new Person(id, phone, auth.required("accessToken").asText(), auth.required("refreshToken").asText());
  }

  private void discoverable(Person actor) {
    jdbc.update("insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable) values (?,true)",
        actor.id());
  }

  private ResponseEntity<JsonNode> search(Person actor, String phone) {
    return call(actor, HttpMethod.POST, "/search", Map.of("phoneE164", phone));
  }

  private ResponseEntity<JsonNode> submit(Person actor, Map<String, UUID> body) {
    return call(actor, HttpMethod.POST, "/friend-requests", body);
  }

  private ResponseEntity<JsonNode> resolve(Person actor, UUID id, String action) {
    return call(actor, HttpMethod.POST, "/friend-requests/" + id + "/" + action, null);
  }

  private ResponseEntity<JsonNode> read(Person actor, String path) {
    return call(actor, HttpMethod.GET, path, null);
  }

  private ResponseEntity<JsonNode> call(Person person, HttpMethod method, String path, Object body) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(person.bearer());
    return http.exchange(ROOT + path, method, new HttpEntity<>(body, headers), JsonNode.class);
  }

  private static JsonNode success(ResponseEntity<JsonNode> reply) {
    assertEquals(200, reply.getStatusCode().value(), () -> String.valueOf(reply.getBody()));
    return reply.getBody();
  }

  private record Person(UUID id, String phone, String bearer, String refresh) {}
}
