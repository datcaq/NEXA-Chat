package com.nexa.chat.backend.messaging;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * D4-02 candidate wire against a running owner-composed disposable backend.
 * Use a fresh DB with eligible A/B, unrelated C, no existing A/B DIRECT pair,
 * and one pre-provisioned GROUP owned only by A. This test never provisions authority.
 * Env: NEXA_D404_{HTTP_URL,JDBC_URL,DB_USER,DB_PASSWORD,GROUP_ID},
 * and NEXA_D404_{A,B,C}_{PHONE,PASSWORD}.
 */
@EnabledIfEnvironmentVariable(named = "NEXA_D404_HTTP_URL",
    matches = "https?://127[.]0[.]0[.]1:[0-9]+")
final class DirectRestPostgresTest {
  private static final String AUTH = "/api/v1/auth/";
  private static final String PROFILE = "/api/v1/users/me";
  private static final String CONVERSATIONS = "/api/v1/conversations";
  private static final ObjectMapper JSON = new ObjectMapper();

  private final HttpClient http = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
  private final List<Session> sessions = new ArrayList<>();
  private Connection db;

  @BeforeEach
  void connectToDisposablePostgres() throws SQLException {
    String jdbc = required("JDBC_URL");
    assertTrue(jdbc.matches("jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/nexa_direct_combined_disposable"),
        "Use a dedicated loopback disposable database");
    db = DriverManager.getConnection(jdbc + "?connectTimeout=5&socketTimeout=10",
        required("DB_USER"), required("DB_PASSWORD"));
    db.setReadOnly(true);
  }

  @AfterEach
  void closeObservationConnection() throws SQLException {
    if (db != null) db.close();
  }

  @AfterEach
  void revokeTestSessions() throws Exception {
    for (Session session : sessions) status(204, logout(session));
  }

  @Test
  void realLoginCanonicalOpenCommittedSendReplayHistoryAndLogout() throws Exception {
    Session a = login("A");
    Session b = login("B");
    assertNotEquals(a.actor(), b.actor());
    assertNotEquals(a.sid(), b.sid());
    assertProfile(a);
    assertProfile(b);
    JsonNode opened = open(a, b, 201);
    JsonNode reversed = open(b, a, 200);
    UUID conversation = uuid(opened, "id");
    assertEquals(conversation, uuid(reversed, "id"));
    JsonNode directItems = status(200, call("GET", CONVERSATIONS + "?type=DIRECT", a, null, null))
        .required("items");
    assertTrue(directItems.isArray());
    assertTrue(directItems.valueStream().allMatch(item -> "DIRECT".equals(item.required("type").textValue())));
    assertTrue(directItems.valueStream().anyMatch(item -> uuid(item, "id").equals(conversation)));
    UUID groupId = UUID.fromString(required("GROUP_ID"));
    assertFalse(directItems.valueStream().anyMatch(item -> uuid(item, "id").equals(groupId)));
    JsonNode ownerGroups = assertGroupsAcl(a, b);
    assertFalse(ownerGroups.valueStream()
        .anyMatch(item -> uuid(item.required("conversation"), "id").equals(conversation)));

    String messages = CONVERSATIONS + "/" + conversation + "/messages";
    UUID grant = uuid(opened, "directAuthorityId");
    UUID key = UUID.randomUUID();
    ObjectNode frozen = text(key, "Hello");
    ObjectNode spoofed = frozen.deepCopy().put("senderId", b.actor().toString());
    status(400, call("POST", messages, a, grant, spoofed));

    JsonNode first = status(201, call("POST", messages, a, grant, frozen));
    JsonNode ack = first.required("acknowledgement");
    JsonNode message = first.required("message");
    assertTrue(ack.required("persisted").isBoolean() && ack.required("persisted").booleanValue());
    for (String field : List.of("messageId", "clientMessageId", "conversationId", "senderId",
        "serverSequence", "createdAt")) {
      assertEquals(ack.required(field), message.required(field), field);
    }
    assertEquals(a.actor(), uuid(message, "senderId"));
    assertEquals(key, uuid(message, "clientMessageId"));
    assertEquals(conversation, uuid(message, "conversationId"));
    assertEquals("TEXT", message.required("type").textValue());
    assertEquals("Hello", message.required("body").textValue());
    assertCommitted(message, grant);
    assertAtomicOriginalDisclosure(uuid(message, "messageId"), grant);

    JsonNode history = status(200, call("GET", messages, b, null, null));
    assertEquals(message, history.required("items").required(0));
    assertEquals(1, history.required("items").size());
    assertTrue(history.required("nextCursor").isNull());
    long counter = conversationSequence(conversation);
    assertEquals(sequence(message), counter);
    assertEquals(first, status(200, call("POST", messages, a, grant, frozen)));
    assertEquals(counter, conversationSequence(conversation));
    assertError(409, "IDEMPOTENCY_CONFLICT", "The message key is already bound",
        call("POST", messages, a, grant, text(key, "Changed")));
    assertCommitted(message, grant);
    assertAtomicOriginalDisclosure(uuid(message, "messageId"), grant);
    assertEquals(counter, conversationSequence(conversation));

    JsonNode second = status(201, call("POST", messages, a, grant, text(UUID.randomUUID(), "Two")))
        .required("message");
    assertEquals(sequence(message) + 1, sequence(second));
    JsonNode newest = status(200, call("GET", messages + "?limit=1", b, null, null));
    assertEquals(second, newest.required("items").required(0));
    String cursor = newest.required("nextCursor").textValue();
    assertNotNull(cursor);
    Session anotherB = login("B");
    assertEquals(b.actor(), anotherB.actor());
    assertNotEquals(b.sid(), anotherB.sid());
    String continuation = messages + "?limit=1&cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8);
    assertError(400, "INVALID_CURSOR", "Invalid cursor", call("GET", continuation, anotherB, null, null));
    status(201, call("POST", messages, a, grant, text(UUID.randomUUID(), "Three")));
    JsonNode older = status(200, call("GET", messages + "?limit=1&cursor="
        + URLEncoder.encode(cursor, StandardCharsets.UTF_8), b, null, null));
    assertEquals(message, older.required("items").required(0));
    assertEquals(1, older.required("items").size());
    assertTrue(older.required("nextCursor").isNull());

    Session c = login("C");
    assertNotEquals(a.actor(), c.actor());
    assertNotEquals(b.actor(), c.actor());
    assertProfile(c);
    assertEquals(0, status(200, call("GET", CONVERSATIONS + "?type=DIRECT", c, null, null))
        .required("items").size());
    assertError(404, "NOT_FOUND", "Resource not found", call("GET", messages, c, null, null));
    assertError(404, "NOT_FOUND", "Resource not found", call("POST", messages, c, grant, frozen));

    status(204, logout(a));
    assertPersistedBinding(a, true);
    status(401, call("GET", PROFILE, a, null, null));
    assertDirectAuthenticationRejected(call("GET", CONVERSATIONS + "?type=DIRECT", a, null, null));
    assertDirectAuthenticationRejected(call("GET", messages, a, null, null));
    assertDirectAuthenticationRejected(call("POST", messages, a, grant, frozen));
    assertDirectAuthenticationRejected(call("POST", CONVERSATIONS + "/direct", a, null,
        JSON.createObjectNode().put("peerUserId", b.actor().toString())));
    status(200, call("GET", messages, b, null, null));
    assertProfile(b);
    assertProfile(c);
    assertCommitted(message, grant);
  }

  @Test
  void groupsListAndDetailRemainAccountScoped() throws Exception {
    Session a = login("A");
    Session c = login("C");
    assertGroupsAcl(a, c);
  }

  private JsonNode assertGroupsAcl(Session owner, Session outsider) throws Exception {
    UUID groupId = UUID.fromString(required("GROUP_ID"));
    String route = "/api/v1/groups/" + groupId;
    JsonNode group = status(200, call("GET", route, owner, null, null));
    assertEquals(groupId, uuid(group.required("conversation"), "id"));
    assertEquals("GROUP", group.required("conversation").required("type").textValue());
    assertEquals("OWNER", group.required("myRole").textValue());
    status(404, call("GET", route, outsider, null, null));

    JsonNode ownerGroups = groupList(owner);
    assertTrue(ownerGroups.valueStream()
        .anyMatch(item -> uuid(item.required("conversation"), "id").equals(groupId)));
    assertFalse(groupList(outsider).valueStream()
        .anyMatch(item -> uuid(item.required("conversation"), "id").equals(groupId)));
    return ownerGroups;
  }

  private JsonNode groupList(Session session) throws Exception {
    JsonNode items = status(200, call("GET", "/api/v1/groups?page=0&size=100", session, null, null))
        .required("items");
    assertTrue(items.isArray());
    assertTrue(items.valueStream()
        .allMatch(item -> "GROUP".equals(item.required("conversation").required("type").textValue())));
    return items;
  }

  private void assertProfile(Session session) throws Exception {
    assertPersistedBinding(session, false);
    JsonNode profile = status(200, call("GET", PROFILE, session, null, null));
    assertEquals(session.actor(), uuid(profile, "id"));
  }

  private long conversationSequence(UUID conversation) throws SQLException {
    try (var query = db.prepareStatement(
        "select last_sequence from direct_pairs where conversation_id = ?")) {
      query.setObject(1, conversation);
      try (var row = query.executeQuery()) {
        assertTrue(row.next());
        return row.getLong(1);
      }
    }
  }

  private Session login(String account) throws Exception {
    ObjectNode body = JSON.createObjectNode().put("phoneE164", required(account + "_PHONE"))
        .put("password", required(account + "_PASSWORD"));
    JsonNode result = status(200, call("POST", AUTH + "login", null, null, body));
    Session session = new Session(uuid(result.required("user"), "id"), uuid(result, "sessionId"),
        result.required("accessToken").textValue(), result.required("refreshToken").textValue());
    sessions.add(session);
    return session;
  }

  private HttpResponse<String> logout(Session session) throws Exception {
    return call("POST", AUTH + "logout", null, null,
        JSON.createObjectNode().put("refreshToken", session.refresh()));
  }

  private JsonNode open(Session requester, Session peer, int expected) throws Exception {
    JsonNode direct = status(expected, call("POST", CONVERSATIONS + "/direct", requester, null,
        JSON.createObjectNode().put("peerUserId", peer.actor().toString())));
    assertEquals("DIRECT", direct.required("type").textValue());
    assertEquals(peer.actor(), uuid(direct, "peerUserId"));
    return direct;
  }

  private static ObjectNode text(UUID key, String body) {
    ObjectNode request = JSON.createObjectNode().put("clientMessageId", key.toString())
        .put("type", "TEXT").put("body", body).putNull("replyToMessageId");
    request.putArray("attachmentIds");
    return request;
  }

  private void assertPersistedBinding(Session session, boolean revoked) throws SQLException {
    try (var query = db.prepareStatement("""
        select user_id, revoked_at is not null from nexa_auth_candidate.sessions where id = ?
        """)) {
      query.setObject(1, session.sid());
      try (var row = query.executeQuery()) {
        assertTrue(row.next());
        assertEquals(session.actor(), row.getObject(1, UUID.class));
        assertEquals(revoked, row.getBoolean(2));
        assertFalse(row.next());
      }
    }
  }

  private void assertCommitted(JsonNode message, UUID grant) throws SQLException {
    try (var query = db.prepareStatement("""
        select id, conversation_id, authority_binding, payload, server_sequence, created_at
        from direct_text_messages where sender_id = ? and client_message_id = ?
        """)) {
      query.setObject(1, uuid(message, "senderId"));
      query.setObject(2, uuid(message, "clientMessageId"));
      try (var row = query.executeQuery()) {
        assertTrue(row.next(), "ACK must correspond to a committed PostgreSQL row");
        assertEquals(uuid(message, "messageId"), row.getObject(1, UUID.class));
        assertEquals(uuid(message, "conversationId"), row.getObject(2, UUID.class));
        assertEquals(grant, row.getObject(3, UUID.class));
        assertEquals(message.required("body").textValue(), row.getString(4));
        assertEquals(sequence(message), row.getLong(5));
        String timestamp = message.required("createdAt").textValue();
        assertTrue(timestamp.matches(".+[.][0-9]{6}Z"));
        assertEquals(Instant.parse(timestamp), row.getObject(6, OffsetDateTime.class).toInstant());
        assertFalse(row.next());
      }
    }
  }

  private void assertAtomicOriginalDisclosure(UUID message, UUID grant) throws SQLException {
    try (var query = db.prepareStatement("""
        select m.xmin::text, d.xmin::text, d.grant_id, d.original_visible,
               d.authorized_revision is not null, g.generation
          from direct_text_messages m
          join nexa_relationship_candidate.direct_operation_disclosures d on d.message_id=m.id
          join nexa_relationship_candidate.direct_authority_grants g on g.id=d.grant_id
         where m.id=?
        """)) {
      query.setObject(1, message);
      try (var row = query.executeQuery()) {
        assertTrue(row.next(), "ACK requires persistent original-operation disclosure");
        assertEquals(row.getString(1), row.getString(2), "Message and disclosure must share the insertion XID");
        assertEquals(grant, row.getObject(3, UUID.class));
        assertTrue(row.getBoolean(4));
        assertTrue(row.getBoolean(5));
        assertTrue(row.getLong(6) > 0);
        assertFalse(row.next());
      }
    }
  }

  private HttpResponse<String> call(String method, String route, Session session, UUID grant,
                                    JsonNode body) throws Exception {
    var request = HttpRequest.newBuilder(URI.create(required("HTTP_URL") + route))
        .timeout(Duration.ofSeconds(15)).header("Accept", "application/json");
    if (session != null) request.header("Authorization", "Bearer " + session.bearer());
    if (grant != null) request.header("X-Direct-Authority", grant.toString());
    if (body != null) request.header("Content-Type", "application/json");
    request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static JsonNode status(int expected, HttpResponse<String> response) throws Exception {
    assertEquals(expected, response.statusCode(), response.request().method()
        + " " + response.uri().getPath());
    return expected == 204 ? JSON.nullNode() : JSON.readTree(response.body());
  }

  private static void assertError(int expected, String code, String message,
                                  HttpResponse<String> response) throws Exception {
    JsonNode body = status(expected, response);
    assertEquals(5, body.size());
    assertEquals(code, body.required("code").textValue());
    assertEquals(message, body.required("message").textValue());
    uuid(body, "requestId");
    assertTrue(body.required("details").isNull());
    assertTrue(body.required("retryAfterSeconds").isNull());
    if (expected == 404) {
      assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
      assertTrue(response.headers().firstValue("Content-Type").orElseThrow()
          .startsWith("application/json"));
      assertTrue(response.headers().firstValue("Retry-After").isEmpty());
    }
  }

  private static void assertDirectAuthenticationRejected(HttpResponse<String> response) throws Exception {
    assertError(401, "UNAUTHENTICATED", "Authentication required", response);
    assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElseThrow());
    assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
    assertTrue(response.headers().firstValue("Retry-After").isEmpty());
  }

  private static UUID uuid(JsonNode node, String field) {
    String value = node.required(field).textValue();
    assertNotNull(value, field);
    UUID id = UUID.fromString(value);
    assertEquals(id.toString(), value, field);
    return id;
  }

  private static long sequence(JsonNode message) {
    String value = message.required("serverSequence").textValue();
    assertNotNull(value);
    assertTrue(value.matches("[1-9][0-9]*"));
    return Long.parseLong(value);
  }

  private static String required(String suffix) {
    String name = "NEXA_D404_" + suffix;
    String value = System.getenv(name);
    assertNotNull(value, "Set " + name + " for disposable acceptance");
    assertFalse(value.isBlank(), "Set " + name + " for disposable acceptance");
    return value;
  }

  private record Session(UUID actor, UUID sid, String bearer, String refresh) {
    @Override public String toString() { return "Session credentials [redacted]"; }
  }
}
