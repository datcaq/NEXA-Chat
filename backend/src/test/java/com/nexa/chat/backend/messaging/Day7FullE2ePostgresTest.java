package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRealtimeRecipientAdmission.Result.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval;
import com.nexa.chat.backend.privacy.PostgresRelationshipWriter;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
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
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    "nexa.user-api.enabled=true",
    "nexa.auth.postgres-candidate.enabled=true",
    "nexa.privacy.postgres-candidate.enabled=true",
    "nexa.contacts.candidate.enabled=true",
    "nexa.groups.postgres-directory-candidate.enabled=true",
    "nexa.groups.relationship-invitations-candidate.enabled=true",
    "nexa.groups.people-directory-candidate.enabled=true",
    "nexa.groups.membership-period-candidate.enabled=true",
    "nexa.messaging.direct-rest.enabled=true",
    "nexa.media.direct-candidate.enabled=true",
    "nexa.media.direct-candidate.staging-directory=${java.io.tmpdir}",
    "nexa.messaging.realtime.host-candidate-enabled=true",
    "nexa.messaging.direct-rest.cursor-key-id=37",
    "spring.flyway.locations=classpath:db/migration,classpath:db/direct-candidate"
})
@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE", matches = ".+")
@ActiveProfiles("direct-disposable-test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.context.annotation.Import(Day7FullE2ePostgresTest.MediaTestEvents.class)
class Day7FullE2ePostgresTest {
  private static final String CONTACTS = "/api/v1/contacts";
  private static final String GROUPS = "/api/v1/groups";
  @Autowired TestRestTemplate http;
  @Autowired JdbcTemplate jdbc;
  @Autowired PlatformTransactionManager manager;
  @Autowired PostgresRelationshipWriter writer;
  @Autowired PostgresHistoryVisibility visibility;
  @Autowired DirectRealtimeRecipientAdmission recipientAdmission;
  @Autowired com.nexa.chat.backend.privacy.PostgresDirectAdmission senderAdmission;
  @Autowired JwtDecoder decoder;
  @Autowired com.nexa.chat.backend.groups.GroupMessageMembershipFence groupMessageFence;
  @Autowired DirectMediaR1 media;
  @Autowired MediaPause mediaPause;

  @org.springframework.boot.test.context.TestConfiguration
  static class MediaTestEvents {
    @org.springframework.context.annotation.Bean
    MediaPause mediaPause() { return new MediaPause(); }
  }

  static class MediaPause implements DirectMediaController.TransferWitness {
    volatile UUID attachment;
    volatile java.util.concurrent.CountDownLatch flushed = new java.util.concurrent.CountDownLatch(1);
    volatile java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);

    void prepare(UUID candidate) {
      flushed = new java.util.concurrent.CountDownLatch(1);
      resume = new java.util.concurrent.CountDownLatch(1);
      attachment = candidate;
    }

    @Override
    public void flushed(UUID candidate, int chunk) throws java.io.IOException {
      if (!candidate.equals(attachment) || chunk != 0) return;
      flushed.countDown();
      try {
        if (!resume.await(10, TimeUnit.SECONDS)) throw new java.io.IOException("Media test pause expired");
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new java.io.IOException("Media test pause interrupted");
      }
    }
  }

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry registry) throws Exception {
    CombinedPersistentBackendPostgresTest.configure(registry);
  }

  @BeforeAll
  static void schema(@Autowired JdbcTemplate jdbc, @Autowired PlatformTransactionManager manager)
      throws Exception {
    assertTrue(jdbc.queryForObject("show server_version", String.class).startsWith("16.16"));
    CombinedPersistentBackendPostgresTest.applyDisposableSchema(jdbc, manager);
    for (String file : List.of("V3__private_avatar.sql","V4__privacy_versions.sql"))
      jdbc.execute(new org.springframework.core.io.ClassPathResource("user-api-candidate/" + file)
          .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    var mediaSchema = new org.springframework.core.io.ClassPathResource(
        "db/media-candidate/schema-candidate.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    var groupSchema = new org.springframework.core.io.ClassPathResource(
        "db/groups-candidate/membership-periods.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.execute(mediaSchema);
      jdbc.execute(groupSchema);
    });
  }

  @AfterAll
  static void stop() throws Exception {
    CombinedPersistentBackendPostgresTest.stopJwks();
  }

  @Test
  void concurrentOwnerInvitationRequestsCreateOneEffectivePendingInvitation() throws Exception {
    Actor owner = account("+12025551790"), invitee = account("+12025551791"), outsider = account("+12025551792");
    discoverable(invitee);
    friend(owner, invitee, outsider);
    UUID group = createGroup(owner, "Concurrent invitation creation");
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var start = new java.util.concurrent.CountDownLatch(1);
      var first = workers.submit(() -> { start.await(); return invite(group, owner, invitee); });
      var second = workers.submit(() -> { start.await(); return invite(group, owner, invitee); });
      start.countDown();
      var one = first.get(15, TimeUnit.SECONDS);
      var two = second.get(15, TimeUnit.SECONDS);
      assertEquals(java.util.Set.of(200, 409), java.util.Set.of(one.getStatusCode().value(), two.getStatusCode().value()));
      var successful = one.getStatusCode().value() == 200 ? one : two;
      UUID invitation = invitationId(successful);
      assertEquals(1, jdbc.queryForObject("""
          select count(*) from group_invitations
          where conversation_id=? and invitee_user_id=? and status='PENDING'
          """, Integer.class, group, invitee.id()));
      body(404, resolveGroup(invitation, "accept", outsider));
      assertPending(invitation, group);
    }
  }

  @Test
  void groupRejoinUsesExplicitNewInvitationAndCapturesFreshPeriod() {
    Actor a = account("+12025551387"), b = account("+12025551388"), c = account("+12025551389");
    discoverable(b);
    friend(a, b, c);
    UUID group = createGroup(a, "Group rejoin");
    UUID invite = invitationId(invite(group, a, b));
    body(200, resolveGroup(invite, "accept", b));
    UUID member = jdbc.queryForObject("""
        select id from conversation_members where conversation_id=? and user_id=?
        """, UUID.class, group, b.id());
    var first = periods(group, b);
    assertEquals(1, first.size());
    assertEquals(1L, first.getFirst().get("revision"));
    assertNull(first.getFirst().get("ended_at"));
    new TransactionTemplate(manager).executeWithoutResult(status -> {
      jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
      assertEquals(1, jdbc.update("""
          update conversation_members set status='REMOVED', left_at=clock_timestamp()
          where conversation_id=? and user_id=?
          """, group, b.id()));
    });
    body(404, get(GROUPS + "/" + group + "/members", b));
    body(409, resolveGroup(invite, "accept", b));
    UUID replacement = invitationId(invite(group, a, b));
    assertNotEquals(invite, replacement);
    body(200, resolveGroup(replacement, "accept", b));
    assertEquals(200, get(GROUPS + "/" + group + "/members", b).getStatusCode().value());
    var history = periods(group, b);
    assertEquals(2, history.size());
    assertEquals(first.getFirst().get("id"), history.getFirst().get("id"));
    assertNotNull(history.getFirst().get("ended_at"));
    assertEquals("REMOVED", history.getFirst().get("end_reason"));
    assertEquals(2L, history.getLast().get("revision"));
    assertNull(history.getLast().get("ended_at"));
    assertNotEquals(history.getFirst().get("id"), history.getLast().get("id"));
    assertEquals(member, jdbc.queryForObject("""
        select id from conversation_members where conversation_id=? and user_id=?
        """, UUID.class, group, b.id()));
  }

  private List<Map<String, Object>> periods(UUID group, Actor member) {
    return jdbc.queryForList("""
        select id,revision,ended_at,end_reason from group_candidate_membership_periods
        where conversation_id=? and user_id=? order by revision
        """, group, member.id());
  }

  @Test
  void directMediaHttpUploadReplaysAndDownloadUsesCurrentMessageVisibility() throws Exception {
    Actor a = account("+12025551384"), b = account("+12025551385"), c = account("+12025551386");
    discoverable(b);
    friend(a, b, c);
    var pair = AccountPair.of(a.id(), b.id());
    var facts = new PostgresRelationshipWriter.Disclosure(true, true, true, true);
    for (Actor actor : List.of(a, b)) {
      writer.setDisclosure(pair, actor.id(), facts);
      writer.setFreshOriginalPermission(pair, actor.id(), true);
    }
    var opened = body(201, post("/api/v1/conversations/direct", a, Map.of("peerUserId", b.id())));
    UUID conversation = uuid(opened, "id");
    body(200, post("/api/v1/conversations/direct", b, Map.of("peerUserId", a.id())));
    UUID grant = uuid(opened, "directAuthorityId");
    UUID operation = UUID.randomUUID();
    String base = "/api/v1/conversations/" + conversation;
    byte[] pdf = ("%PDF-1.7\n" + "x".repeat(70000) + "\n%%EOF\n")
        .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(pdf));
    var headers = headers(a);
    headers.set("Content-Type", "application/pdf");
    headers.set("X-File-Name", "R%C3%A9sum%C3%A9.pdf");
    headers.set("Idempotency-Key", operation.toString());
    headers.set("X-Direct-Authority-Id", grant.toString());
    headers.set("X-Content-SHA256", "0".repeat(64));
    assertEquals("CHECKSUM_MISMATCH", body(422, http.postForEntity(base + "/attachments",
        new HttpEntity<>(pdf, headers), JsonNode.class)).path("code").asText());
    headers.set("X-Content-SHA256", digest);
    var outsiderHeaders = new HttpHeaders();
    outsiderHeaders.putAll(headers);
    outsiderHeaders.setBearerAuth(c.bearer());
    body(404, http.postForEntity(base + "/attachments", new HttpEntity<>(pdf, outsiderHeaders), JsonNode.class));
    UUID attachment;
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = workers.submit(() -> http.postForEntity(base + "/attachments",
          new HttpEntity<>(pdf, headers), JsonNode.class));
      var second = workers.submit(() -> http.postForEntity(base + "/attachments",
          new HttpEntity<>(pdf, headers), JsonNode.class));
      var one = first.get(15, TimeUnit.SECONDS);
      var two = second.get(15, TimeUnit.SECONDS);
      assertEquals(java.util.Set.of(200, 201),
          java.util.Set.of(one.getStatusCode().value(), two.getStatusCode().value()));
      attachment = uuid(one.getBody(), "attachmentId");
      assertEquals(attachment, uuid(two.getBody(), "attachmentId"));
      assertEquals("Résumé.pdf", one.getBody().required("originalFileName").asText());
      assertTrue(one.getBody().required("messageId").isNull());
    }
    assertEquals(2, jdbc.queryForObject("""
        select count(*) from media_candidate_chunks where attachment_id=?
        """, Integer.class, attachment));
    assertEquals(0L, jdbc.queryForObject("select last_sequence from direct_pairs where conversation_id=?",
        Long.class, conversation));
    headers.set("X-File-Name", "changed.pdf");
    body(409, http.postForEntity(base + "/attachments", new HttpEntity<>(pdf, headers), JsonNode.class));

    var sent = body(201, send(base + "/messages", a, grant, UUID.randomUUID(), "Disposable link witness"));
    UUID message = uuid(sent.required("message"), "messageId");
    String download = base + "/messages/" + message + "/attachments/" + attachment;
    body(404, get(download, b));
    // Fixture only. Existing TEXT SEND still rejects attachment IDs.
    assertEquals(1, jdbc.update("update media_candidate_uploads set message_id=? where id=?", message, attachment));
    body(404, get(download, c));
    visibility.replace(pair, b.id(), conversation, List.of(new Interval(1, Long.MAX_VALUE)));
    var valid = http.exchange(download, HttpMethod.GET, new HttpEntity<>(headers(b)), byte[].class);
    assertEquals(200, valid.getStatusCode().value());
    assertEquals("no-store", valid.getHeaders().getCacheControl());
    assertEquals("nosniff", valid.getHeaders().getFirst("X-Content-Type-Options"));
    assertEquals(pdf.length, valid.getHeaders().getContentLength());
    assertArrayEquals(pdf, valid.getBody());
    var verified = new JwtAuthenticationToken(decoder.decode(b.bearer()), List.of());
    var actor = DirectVerifiedPrincipal.from(verified);
    var admitted = media.admitDownload(actor, conversation, message, attachment);
    mediaPause.prepare(attachment);
    try (var client = java.net.http.HttpClient.newHttpClient();
         var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(http.getRootUri() + download))
          .header(HttpHeaders.AUTHORIZATION, "Bearer " + b.bearer()).GET().build();
      try {
        var transfer = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, transfer.statusCode());
        try (var input = transfer.body()) {
          assertTrue(mediaPause.flushed.await(8, TimeUnit.SECONDS));
          assertArrayEquals(java.util.Arrays.copyOf(pdf, DirectMediaR1.CHUNK_BYTES),
              workers.submit(() -> input.readNBytes(DirectMediaR1.CHUNK_BYTES)).get(8, TimeUnit.SECONDS));
          visibility.replace(pair, b.id(), conversation, List.of());
          mediaPause.resume.countDown();
          int next = workers.submit(() -> {
            try {
              return input.read();
            } catch (java.io.IOException revoked) {
              return -1;
            }
          }).get(8, TimeUnit.SECONDS);
          assertEquals(-1, next, "No byte may follow the first admitted chunk");
        }
      } finally {
        mediaPause.resume.countDown();
      }
    }
    var denied = assertThrows(DirectRestErrors.Failure.class, () -> media.downloadChunk(actor, admitted, 1));
    assertEquals(DirectRestErrors.NOT_FOUND, denied.error());
    assertEquals(404, http.exchange(download, HttpMethod.HEAD, new HttpEntity<>(headers(b)),
        Void.class).getStatusCode().value());
  }

  @Test
  void mediaHttpRejectsInvalidBodiesAndNeverDisclosesThroughRangeOrHead() throws Exception {
    var f = recipientFixture("+12025551701", "+12025551702", "+12025551703");
    String upload = "/api/v1/conversations/" + f.conversation() + "/attachments";
    byte[] pdf = "%PDF-1.7\nsecurity fixture\n%%EOF\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    var headers = mediaHeaders(f.a(), f.binding(), pdf);
    var anonymous = new HttpHeaders();
    anonymous.putAll(headers);
    anonymous.remove(HttpHeaders.AUTHORIZATION);
    assertEquals(401, http.postForEntity(upload, new HttpEntity<>(pdf, anonymous), JsonNode.class)
        .getStatusCode().value());
    headers.set("X-File-Name", "..%2Fprivate.pdf");
    body(400, http.postForEntity(upload, new HttpEntity<>(pdf, headers), JsonNode.class));
    headers.set("X-File-Name", "safe.pdf");
    headers.setContentType(org.springframework.http.MediaType.TEXT_PLAIN);
    body(415, http.postForEntity(upload, new HttpEntity<>(pdf, headers), JsonNode.class));
    byte[] invalid = "this is not a PDF".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    body(422, http.postForEntity(upload, new HttpEntity<>(invalid, mediaHeaders(f.a(), f.binding(), invalid)),
        JsonNode.class));
    byte[] oversized = new byte[16 * 1024 * 1024 + 1];
    System.arraycopy(pdf, 0, oversized, 0, pdf.length);
    body(413, http.postForEntity(upload,
        new HttpEntity<>(oversized, mediaHeaders(f.a(), f.binding(), oversized)), JsonNode.class));
    assertEquals(0, jdbc.queryForObject("select count(*) from media_candidate_uploads where conversation_id=?",
        Integer.class, f.conversation()));
    var attachment = uuid(body(201, http.postForEntity(upload,
        new HttpEntity<>(pdf, mediaHeaders(f.a(), f.binding(), pdf)), JsonNode.class)), "attachmentId");
    assertEquals(1, jdbc.update("update media_candidate_uploads set message_id=? where id=?", f.message(), attachment));
    String download = "/api/v1/conversations/" + f.conversation() + "/messages/" + f.message()
        + "/attachments/" + attachment;
    var ranged = headers(f.b());
    ranged.set(HttpHeaders.RANGE, "bytes=1-5");
    var response = http.exchange(download, HttpMethod.GET, new HttpEntity<>(ranged), byte[].class);
    assertEquals(200, response.getStatusCode().value());
    assertArrayEquals(pdf, response.getBody(), "R1 serves full bytes after the same authorization");
    for (var method : List.of(HttpMethod.GET, HttpMethod.HEAD)) {
      var outsider = headers(f.c());
      outsider.set(HttpHeaders.RANGE, "bytes=0-0");
      var denied = http.exchange(download, method, new HttpEntity<>(outsider), byte[].class);
      assertEquals(404, denied.getStatusCode().value());
      assertNull(denied.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
    }
    assertEquals(204, logout(f.b()));
    assertEquals(401, http.exchange(download, HttpMethod.HEAD, new HttpEntity<>(ranged), Void.class)
        .getStatusCode().value());
  }

  @Test
  void mediaActualHttpTransferStopsOnLogoutBlockRetirementAndAuthorityFailure() throws Exception {
    for (int reason = 0; reason < 4; reason++) {
      var f = recipientFixture("+120255517" + (10 + reason * 3), "+120255517" + (11 + reason * 3),
          "+120255517" + (12 + reason * 3));
      byte[] pdf = ("%PDF-1.7\n" + "x".repeat(140000) + "\n%%EOF\n")
          .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
      String base = "/api/v1/conversations/" + f.conversation();
      UUID attachment = uuid(body(201, http.postForEntity(base + "/attachments",
          new HttpEntity<>(pdf, mediaHeaders(f.a(), f.binding(), pdf)), JsonNode.class)), "attachmentId");
      assertEquals(1, jdbc.update("update media_candidate_uploads set message_id=? where id=?", f.message(), attachment));
      mediaPause.prepare(attachment);
      boolean outage = false;
      try (var client = java.net.http.HttpClient.newHttpClient();
           var workers = Executors.newVirtualThreadPerTaskExecutor()) {
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(http.getRootUri() + base
            + "/messages/" + f.message() + "/attachments/" + attachment))
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.b().bearer()).GET().build();
        var transfer = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, transfer.statusCode());
        try (var input = transfer.body()) {
          assertTrue(mediaPause.flushed.await(8, TimeUnit.SECONDS));
          assertArrayEquals(java.util.Arrays.copyOf(pdf, DirectMediaR1.CHUNK_BYTES),
              workers.submit(() -> input.readNBytes(DirectMediaR1.CHUNK_BYTES)).get(8, TimeUnit.SECONDS));
          switch (reason) {
            case 0 -> assertEquals(204, logout(f.b()));
            case 1 -> writer.block(f.pair(), f.b().id());
            case 2 -> writer.setDisclosure(f.pair(), f.b().id(),
                new PostgresRelationshipWriter.Disclosure(false, false, false, false));
            case 3 -> {
              jdbc.execute("alter table nexa_relationship_candidate.direct_history_intervals rename to media_transfer_outage");
              outage = true;
            }
            default -> fail("Unknown revocation case");
          }
          mediaPause.resume.countDown();
          assertEquals(-1, workers.submit(() -> {
            try { return input.read(); } catch (java.io.IOException stopped) { return -1; }
          }).get(8, TimeUnit.SECONDS), "No chunk after committed revocation, case " + reason);
        }
      } finally {
        mediaPause.resume.countDown();
        if (outage) jdbc.execute("alter table nexa_relationship_candidate.media_transfer_outage rename to direct_history_intervals");
      }
    }
  }

  @Test void userMediaBlockWhileStaging() throws Exception {
    var f = recipientFixture("+12025552201","+12025552202","+12025552203");
    var verified = new JwtAuthenticationToken(decoder.decode(f.a().bearer()),List.of());
    byte[] data = ("%PDF-1.7\n" + "a".repeat(8000) + "\n%%EOF\n")
        .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    UUID key = UUID.randomUUID();
    var request = new DirectMediaR1.Upload(f.conversation(),f.binding(),key,"application/pdf","safe.pdf",
        mediaHeaders(f.a(),f.binding(),data).getFirst("X-Content-SHA256"));
    var staging = new java.util.concurrent.CountDownLatch(1);
    var resume = new java.util.concurrent.CountDownLatch(1);
    var input = new java.io.ByteArrayInputStream(data) {
      @Override public synchronized int read(byte[] b,int off,int len) {
        staging.countDown();
        try { assertTrue(resume.await(8,TimeUnit.SECONDS)); }
        catch (InterruptedException e) { throw new AssertionError(e); }
        return super.read(b,off,len);
      }
    };
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var result = pool.submit(() -> media.upload(DirectVerifiedPrincipal.from(verified),request,input));
      try {
        assertTrue(staging.await(8,TimeUnit.SECONDS));
        var response = http.exchange("/api/v1/users/me/blocks/" + f.a().id(),org.springframework.http.HttpMethod.PUT,
            new HttpEntity<>(headers(f.b())),Void.class);
        assertEquals(204,response.getStatusCode().value());
      } finally { resume.countDown(); }
      var failure = assertThrows(java.util.concurrent.ExecutionException.class, () -> result.get(8,TimeUnit.SECONDS));
      assertEquals(DirectRestErrors.NOT_FOUND,((DirectRestErrors.Failure) failure.getCause()).error());
      assertEquals(0,jdbc.queryForObject("select count(*) from media_candidate_uploads where operation_id=?",
          Integer.class,key));
    }
  }

  @Test void userDirectoryOptOut() throws Exception {
    var f = recipientFixture("+12025552204","+12025552205","+12025552206");
    var lookup = Map.of("phoneE164", f.b().phone());
    String directory = GROUPS + "/people";
    body(200,post(directory+"/search",f.a(),lookup));
    var patch = java.net.http.HttpRequest.newBuilder(java.net.URI.create(http.getRootUri()+"/api/v1/users/me/privacy"))
        .header("Authorization","Bearer "+f.b().bearer()).header("Content-Type","application/json")
        .method("PATCH",java.net.http.HttpRequest.BodyPublishers.ofString("{\"expectedVersion\":0,\"discoverable\":false}")).build();
    try (var client = java.net.http.HttpClient.newHttpClient()) {
      assertEquals(200,client.send(patch,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
    }
    body(404,search(f.a(),f.b()));
    body(404,post(directory+"/search",f.a(),lookup));
    var page = body(200,get(directory+"/friends",f.a()));
    assertTrue(page.required("items").isEmpty());
    assertFalse(page.required("hasNext").asBoolean());
    assertFalse(page.has("total"));
    assertTrue(jdbc.queryForObject("""
        SELECT active FROM nexa_relationship_candidate.friendships f
        JOIN nexa_relationship_candidate.relationship_pairs p ON p.id=f.pair_id
        WHERE p.account_low=? AND p.account_high=?
        """,Boolean.class,f.pair().low(),f.pair().high()));
  }

  private HttpHeaders mediaHeaders(Actor actor, UUID binding, byte[] bytes) throws Exception {
    var headers = headers(actor);
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_PDF);
    headers.set("X-File-Name", "safe.pdf");
    headers.set("Idempotency-Key", UUID.randomUUID().toString());
    headers.set("X-Direct-Authority-Id", binding.toString());
    headers.set("X-Content-SHA256", java.util.HexFormat.of().formatHex(
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
    return headers;
  }

  @Test
  void groupMessageAdmissionWaitsForMembershipTransactionAndRejectsRevokedMember() throws Exception {
    Actor a = account("+12025551381"), b = account("+12025551382"), c = account("+12025551383");
    discoverable(b);
    friend(a, b, c);
    UUID group = createGroup(a, "Group message admission fence");
    var invitation = invitationId(invite(group, a, b));
    body(200, resolveGroup(invitation, "accept", b));
    var alice = caller(a);
    var bob = caller(b);
    var carol = caller(c);
    var transaction = new TransactionTemplate(manager);
    assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,
        () -> groupMessageFence.requireActive(alice, group));
    transaction.executeWithoutResult(status -> groupMessageFence.requireActive(alice, group));
    transaction.executeWithoutResult(status -> groupMessageFence.requireActive(bob, group));
    assertEquals(404, assertThrows(com.nexa.chat.backend.groups.GroupProblem.class, () ->
        transaction.executeWithoutResult(status -> groupMessageFence.requireActive(carol, group))).status);

    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var attempt = transaction.execute(status -> {
        jdbc.queryForObject("select id from conversations where id=? for update", UUID.class, group);
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var queued = workers.submit(() -> assertThrows(com.nexa.chat.backend.groups.GroupProblem.class,
            () -> transaction.executeWithoutResult(tx -> groupMessageFence.requireActive(bob, group))));
        int waiter = awaitBlocker(holder);
        assertEquals(1, jdbc.update("""
            update conversation_members set status='REMOVED' where conversation_id=? and user_id=?
            """, group, b.id()));
        System.out.printf("GROUP message membership fence holder=%d waiter=%d%n", holder, waiter);
        return queued;
      });
      assertEquals(404, attempt.get(12, TimeUnit.SECONDS).status);
    }
    assertEquals(404, get(GROUPS + "/" + group + "/members", b).getStatusCode().value());

    jdbc.execute("alter table nexa_relationship_candidate.account_eligibility rename to group_fence_test_outage");
    try {
      var error = assertThrows(com.nexa.chat.backend.groups.GroupProblem.class, () ->
          transaction.executeWithoutResult(status -> groupMessageFence.requireActive(alice, group)));
      assertEquals(503, error.status);
      assertEquals("AUTHORITY_UNAVAILABLE", error.code);
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.group_fence_test_outage rename to account_eligibility");
    }
    assertEquals(204, http.postForEntity("/api/v1/auth/logout",
        Map.of("refreshToken", a.refresh()), Void.class).getStatusCode().value());
    assertEquals(401, assertThrows(com.nexa.chat.backend.groups.GroupProblem.class, () ->
        transaction.executeWithoutResult(status -> groupMessageFence.requireActive(alice, group))).status);
  }

  @Test
  void groupPeopleDirectorySharesContactsAndCurrentInvitationPolicy() {
    String directory = GROUPS + "/people";
    Actor a = account("+12025551371"), b = account("+12025551372"), c = account("+12025551373");
    var lookup = Map.of("phoneE164", "+12025551372");
    discoverable(b);
    assertEquals(200, search(a, b).getStatusCode().value());
    body(404, post(directory + "/search", a, lookup));
    body(400, post(directory + "/search", a, Map.of("phoneE164", "+12025551372", "actorId", b.id())));
    body(400, post(directory + "/search", a, Map.of("phoneE164", "1202")));
    friend(a, b, c);
    var page = body(200, post(directory + "/search", a, lookup));
    var hit = page.required("items").get(0);
    assertEquals(b.id().toString(), hit.required("id").asText());
    assertTrue(hit.required("eligible").asBoolean());
    assertEquals(3, hit.size());
    assertFalse(page.toString().contains("+12025551372"));
    assertFalse(page.required("hasNext").asBoolean());
    assertEquals(hit, body(200, get(directory + "/friends", a)).required("items").get(0));
    assertTrue(body(200, get(directory + "/friends?page=1", a)).required("items").isEmpty());
    assertTrue(body(200, get(directory + "/friends", c)).required("items").isEmpty());
    body(404, post(directory + "/search", c, lookup));
    for (Actor blocker : List.of(a, b)) {
      writer.block(AccountPair.of(a.id(), b.id()), blocker.id());
      body(404, post(directory + "/search", a, lookup));
      assertTrue(body(200, get(directory + "/friends", a)).required("items").isEmpty());
      writer.unblock(AccountPair.of(a.id(), b.id()), blocker.id());
    }
    jdbc.execute("alter table nexa_relationship_candidate.user_discovery_settings rename to picker_settings_outage");
    try {
      var failure = post(directory + "/search", a, lookup);
      assertEquals("AUTHORITY_UNAVAILABLE", body(503, failure).required("code").asText());
      assertEquals("no-store", failure.getHeaders().getCacheControl());
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.picker_settings_outage rename to user_discovery_settings");
    }
    assertEquals(204, http.postForEntity("/api/v1/auth/logout",
        Map.of("refreshToken", a.refresh()), Void.class).getStatusCode().value());
    body(401, get(directory + "/friends", a));
    body(401, post(directory + "/search", a, lookup));
  }

  @Test
  void friendsJoinGroupExchangeDirectRestAndKeepOutsiderIsolated() throws Exception {
    Actor a = account("+12025551011"), b = account("+12025551012"), c = account("+12025551013");
    assertEquals(404, search(a, b).getStatusCode().value());
    discoverable(b);
    assertEquals(404, search(c, a).getStatusCode().value());
    assertEquals(404, search(b, a).getStatusCode().value());
    friend(a, b, c);
    var pair = AccountPair.of(a.id(), b.id());

    UUID group = createGroup(a, "Combined Day 7");
    String path = GROUPS + "/" + group;
    assertEquals(404, get(path, b).getStatusCode().value());
    assertEquals(404, invite(group, c, b).getStatusCode().value());
    discoverable(c);
    assertEquals(200, search(a, c).getStatusCode().value());
    assertEquals(404, invite(group, a, c).getStatusCode().value());
    UUID invitation = invitationId(invite(group, a, b));
    assertEquals(409, invite(group, a, b).getStatusCode().value());
    assertEquals(invitation.toString(),
        body(200, get("/api/v1/group-invitations", b)).required("items").get(0).required("id").asText());
    assertTrue(body(200, get("/api/v1/group-invitations", c)).required("items").isEmpty());
    assertEquals(404, resolveGroup(invitation, "accept", c).getStatusCode().value());

    for (Actor blocker : List.of(a, b)) {
      writer.block(pair, blocker.id());
      assertEquals(404, resolveGroup(invitation, "accept", b).getStatusCode().value());
      assertPending(invitation, group);
      writer.unblock(pair, blocker.id());
    }
    writer.setAccountEligibility(Map.of(b.id(), false));
    assertEquals(404, resolveGroup(invitation, "accept", b).getStatusCode().value());
    assertPending(invitation, group);
    writer.setAccountEligibility(Map.of(b.id(), true));

    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = requests.submit(() -> resolveGroup(invitation, "accept", b).getStatusCode().value());
      var second = requests.submit(() -> resolveGroup(invitation, "accept", b).getStatusCode().value());
      assertEquals(List.of(200, 409), List.of(
          first.get(12, TimeUnit.SECONDS), second.get(12, TimeUnit.SECONDS)).stream().sorted().toList());
    }
    assertEquals("ACCEPTED", status(invitation));
    assertEquals(2, members(group));
    assertEquals("OWNER", body(200, get(path, a)).required("myRole").asText());
    assertEquals("MEMBER", body(200, get(path, b)).required("myRole").asText());
    assertEquals(2, body(200, get(path + "/members", b)).required("items").size());
    assertEquals(403, invite(group, b, c).getStatusCode().value());
    assertEquals("NOT_FOUND", body(404, get(path + "/members", c)).required("code").asText());

    var facts = new PostgresRelationshipWriter.Disclosure(true, true, true, true);
    for (Actor actor : List.of(a, b)) {
      writer.setDisclosure(pair, actor.id(), facts);
      writer.setFreshOriginalPermission(pair, actor.id(), true);
    }
    var openedA = body(201, post("/api/v1/conversations/direct", a, Map.of("peerUserId", b.id())));
    var openedB = body(200, post("/api/v1/conversations/direct", b, Map.of("peerUserId", a.id())));
    UUID conversation = uuid(openedA, "id");
    assertEquals(conversation, uuid(openedB, "id"));
    assertEquals(conversation, uuid(body(200, get("/api/v1/conversations/" + conversation, a)), "id"));
    assertFalse(body(200, get("/api/v1/conversations?type=DIRECT", a)).required("items").isEmpty());
    assertFalse(body(200, get("/api/v1/conversations?type=DIRECT", b)).required("items").isEmpty());
    for (Actor actor : List.of(a, b)) {
      visibility.replace(pair, actor.id(), conversation, List.of(new Interval(1, Long.MAX_VALUE)));
    }
    String history = "/api/v1/conversations/" + conversation + "/messages";
    UUID key = UUID.randomUUID();
    body(201, send(history, a, uuid(openedA, "directAuthorityId"), key, "Day 7 message"));
    body(200, send(history, a, uuid(openedA, "directAuthorityId"), key, "Day 7 message"));
    body(201, send(history, b, uuid(openedB, "directAuthorityId"), UUID.randomUUID(), "Day 7 reply"));
    assertEquals(2, body(200, get(history, a)).required("items").size());
    assertEquals(2, body(200, get(history, b)).required("items").size());
    assertFalse(body(404, get(history, c)).has("items"));
    assertEquals(2, jdbc.queryForObject(
        "select count(*) from direct_text_messages where conversation_id=?", Integer.class, conversation));
    assertEquals(204, http.postForEntity("/api/v1/auth/logout",
        Map.of("refreshToken", a.refresh()), Void.class).getStatusCode().value());
    body(401, get(CONTACTS + "/friends", a));
    body(401, get(history, a));
    body(200, get(history, b));
    System.out.println("Day 7 A/B/C: Contacts friendship, Groups invite/accept, DIRECT bidirectional REST, logout isolation");
  }

  @Test
  void blockWriterSerializesWithAcceptAndOutageRollsBack() throws Exception {
    Actor a = account("+12025551021"), b = account("+12025551022"), c = account("+12025551023");
    discoverable(b);
    friend(a, b, c);
    UUID group = createGroup(a, "Blocked invitation race");
    UUID invitation = invitationId(invite(group, a, b));
    var pair = AccountPair.of(a.id(), b.id());
    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.block(pair, a.id());
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var result = requests.submit(() -> resolveGroup(invitation, "accept", b));
        System.out.printf("Groups C5 block writer pid=%d accept waiter=%d%n", holder, awaitBlocker(holder));
        return result;
      });
      assertEquals(404, pending.get(10, TimeUnit.SECONDS).getStatusCode().value());
    }
    assertPending(invitation, group);
    writer.unblock(pair, a.id());
    jdbc.execute("alter table nexa_relationship_candidate.user_discovery_settings rename to day7_unavailable_discovery");
    try {
      var outage = body(503, resolveGroup(invitation, "accept", b));
      assertEquals("DIRECTORY_UNAVAILABLE", outage.required("code").asText());
      assertPending(invitation, group);
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.day7_unavailable_discovery rename to user_discovery_settings");
    }
    assertEquals("REJECTED", body(200, resolveGroup(invitation, "reject", b)).required("status").asText());
    assertEquals("REJECTED", status(invitation));
    assertEquals(1, members(group));
  }

  @Test
  void logoutBeforeInvitationAdmissionRejectsPreviouslyVerifiedBearer() throws Exception {
    Actor a = account("+12025551031"), b = account("+12025551032"), c = account("+12025551033");
    discoverable(b);
    friend(a, b, c);
    var groupRequest = headers(a);
    groupRequest.set("Idempotency-Key", UUID.randomUUID().toString());
    var draft = Map.of("name", "Revoked invitee race", "inviteeUserIds", List.of(b.id()));
    var created = body(201, http.postForEntity(GROUPS, new HttpEntity<>(draft, groupRequest), JsonNode.class));
    UUID group = uuid(created.required("group").required("conversation"), "id");
    UUID invitation = uuid(created.required("invitations").get(0), "id");
    var replay = body(201, http.postForEntity(GROUPS, new HttpEntity<>(draft, groupRequest), JsonNode.class));
    assertEquals(invitation, uuid(replay.required("invitations").get(0), "id"));

    var pair = AccountPair.of(a.id(), b.id());
    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.setDisclosure(pair, a.id(), new PostgresRelationshipWriter.Disclosure(true, true, true, true));
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var accepted = requests.submit(() -> resolveGroup(invitation, "accept", b));
        int waiter = awaitBlocker(holder);
        assertEquals(204, http.postForEntity("/api/v1/auth/logout",
            Map.of("refreshToken", b.refresh()), Void.class).getStatusCode().value());
        System.out.printf("Groups C5 logout before admission: holder=%d accept waiter=%d%n", holder, waiter);
        return accepted;
      });
      assertEquals(401, pending.get(10, TimeUnit.SECONDS).getStatusCode().value());
    }
    assertPending(invitation, group);
    assertEquals(401, get("/api/v1/users/me", b).getStatusCode().value());
    assertEquals(200, get(GROUPS + "/" + group, a).getStatusCode().value());
  }

  @Test
  void recipientAdmissionUsesCurrentVisibilityAndLeavesGenerationToTheQueue() {
    var f = recipientFixture("+12025551041", "+12025551042", "+12025551043");
    var event = new java.util.ArrayList<DirectRealtimeRecipientAdmission.Delivery>();
    DirectRealtimeRecipientAdmission.RecipientQueue currentQueue = (user, session, generation, delivery) -> {
      if (!user.equals(f.b().id()) || !session.equals(f.recipient().sessionId()) || generation != 2) return false;
      if (!event.isEmpty()) return false;
      event.add(delivery);
      return true;
    };
    assertEquals(DENIED, recipientAdmission.enqueue(caller(f.c()), 2, f.conversation(), f.message(), currentQueue));
    assertEquals(NOT_ENQUEUED, recipientAdmission.enqueue(f.recipient(), 1, f.conversation(), f.message(), currentQueue));
    assertTrue(event.isEmpty());
    assertEquals(ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertEquals(f.message(), event.getFirst().messageId());
    assertEquals(f.a().id(), event.getFirst().senderId());
    assertEquals("Day 7 recipient fixture", event.getFirst().body());
    assertEquals(1L, event.getFirst().sequence());
    assertEquals(NOT_ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertEquals(1, event.size());
    long admittedRevision = event.removeFirst().historyRevision();
    visibility.replace(f.pair(), f.b().id(), f.conversation(), List.of(new Interval(2, 2)));
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    visibility.replace(f.pair(), f.b().id(), f.conversation(), List.of(new Interval(1, 1)));
    assertEquals(ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertTrue(event.removeFirst().historyRevision() > admittedRevision);
    writer.unfriend(f.pair());
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), currentQueue));
    assertTrue(event.isEmpty());
  }

  @Test
  void recipientAdmissionSerializesWithLogoutAndDoesNotDependOnSenderSession() throws Exception {
    var f = recipientFixture("+12025551051", "+12025551052", "+12025551053");
    var offered = new java.util.concurrent.atomic.AtomicInteger();
    DirectRealtimeRecipientAdmission.RecipientQueue queue = (user, session, generation, delivery) -> {
      offered.incrementAndGet();
      return true;
    };
    assertEquals(204, logout(f.a()));
    assertEquals(ENQUEUED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), queue));

    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.setDisclosure(f.pair(), f.b().id(), new PostgresRelationshipWriter.Disclosure(true, true, true, true));
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var result = requests.submit(() -> recipientAdmission.enqueue(
            f.recipient(), 2, f.conversation(), f.message(), queue));
        int waiter = awaitBlocker(holder);
        assertEquals(204, logout(f.b()));
        System.out.printf("Recipient C5 logout before enqueue: holder=%d waiter=%d%n", holder, waiter);
        return result;
      });
      assertEquals(DENIED, pending.get(10, TimeUnit.SECONDS));
    }
    assertEquals(1, offered.get());
    assertEquals(1, jdbc.queryForObject("select count(*) from direct_text_messages where id=?",
        Integer.class, f.message()));
  }

  @Test
  void recipientAdmissionFailsClosedOnBlockEligibilityOrUnavailableAuthority() throws Exception {
    var f = recipientFixture("+12025551061", "+12025551062", "+12025551063");
    DirectRealtimeRecipientAdmission.RecipientQueue prohibited = (user, session, generation, delivery) ->
        fail("No protected delivery should enter the queue");
    try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new TransactionTemplate(manager).execute(status -> {
        writer.block(f.pair(), f.a().id());
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var result = requests.submit(() -> recipientAdmission.enqueue(
            f.recipient(), 2, f.conversation(), f.message(), prohibited));
        System.out.printf("Recipient C5 block before enqueue: holder=%d waiter=%d%n", holder, awaitBlocker(holder));
        return result;
      });
      assertEquals(DENIED, pending.get(10, TimeUnit.SECONDS));
    }
    writer.unblock(f.pair(), f.a().id());
    for (Actor blocker : List.of(f.a(), f.b())) {
      writer.block(f.pair(), blocker.id());
      assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited));
      writer.unblock(f.pair(), blocker.id());
    }
    writer.setAccountEligibility(Map.of(f.b().id(), false));
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited));
    writer.setAccountEligibility(Map.of(f.b().id(), true));
    jdbc.execute("alter table nexa_relationship_candidate.direct_history_intervals rename to day7_history_unavailable");
    try {
      assertEquals(UNAVAILABLE,
          recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited));
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.day7_history_unavailable rename to direct_history_intervals");
    }
    assertEquals(DENIED, new TransactionTemplate(manager).execute(status ->
        recipientAdmission.enqueue(f.recipient(), 2, f.conversation(), f.message(), prohibited)));
  }

  @Test
  void day8RestCommitQueueFullAndReplayKeepDurableHistory() {
    var f = recipientFixture("+12025551111", "+12025551112", "+12025551113");
    var bQueue = new TestOutbound(f.recipient(), 1);
    assertEquals(ENQUEUED, offer(f, f.message(), bQueue));
    assertEquals(NOT_ENQUEUED, offer(f, f.message(), bQueue));
    var replay = body(200, send(f.historyPath(), f.a(), f.binding(), f.clientKey(), "Day 7 recipient fixture"));
    assertEquals(f.message(), uuid(replay.required("message"), "messageId"));
    assertEquals(1, bQueue.size());
    assertEquals(1L, new DirectMessageStore(jdbc).watermark(f.conversation()));

    var second = body(201, send(f.historyPath(), f.a(), f.binding(), UUID.randomUUID(), "Second fixture"));
    UUID secondId = uuid(second.required("message"), "messageId");
    assertEquals(NOT_ENQUEUED, offer(f, secondId, bQueue));
    assertEquals(1, bQueue.size());
    var delivered = bQueue.remove();
    assertEquals(f.message(), delivered.messageId());
    assertEquals(1L, delivered.watermark());
    assertEquals(DENIED, recipientAdmission.enqueueAtWatermark(f.recipient(), bQueue.generation(),
        f.conversation(), secondId, delivered.watermark(), bQueue));
    assertEquals(DENIED, recipientAdmission.enqueueAtWatermark(f.recipient(), bQueue.generation(),
        f.conversation(), f.message(), 3L, bQueue));
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), bQueue.generation(),
        f.conversation(), UUID.randomUUID(), bQueue));
    assertEquals(NOT_ENQUEUED, offer(f, f.message(), bQueue));

    var openedB = body(200, post("/api/v1/conversations/direct", f.b(), Map.of("peerUserId", f.a().id())));
    visibility.replace(f.pair(), f.a().id(), f.conversation(), List.of(new Interval(1, Long.MAX_VALUE)));
    assertEquals(ENQUEUED, offer(f, secondId, bQueue)); // B's queue is full again.
    UUID reply = uuid(body(201, send(f.historyPath(), f.b(), uuid(openedB, "directAuthorityId"),
        UUID.randomUUID(), "Reply fixture")).required("message"), "messageId");
    var aQueue = new TestOutbound(caller(f.a()), 1);
    assertEquals(ENQUEUED, recipientAdmission.enqueue(caller(f.a()), aQueue.generation(),
        f.conversation(), reply, aQueue));
    assertEquals(reply, aQueue.remove().messageId());
    assertEquals(1, bQueue.size());

    var history = body(200, get(f.historyPath(), f.b())).required("items");
    assertEquals(List.of(f.message(), secondId, reply),
        java.util.stream.StreamSupport.stream(history.spliterator(), false)
            .map(item -> uuid(item, "messageId")).toList());
    assertEquals(delivered.body(), history.get(0).required("body").asText());
    assertEquals(3, jdbc.queryForObject("select count(*) from direct_text_messages where conversation_id=?",
        Integer.class, f.conversation()));
    assertEquals(3L, new DirectMessageStore(jdbc).watermark(f.conversation()));
    System.out.println("Day 8 recipient: committed order, full queue isolation, replay persistence and REST recovery verified");
  }

  @Test
  void day8ReconnectDuringEnqueueAndRevocationBeforeDispatchFailClosed() throws Exception {
    var f = recipientFixture("+12025551121", "+12025551122", "+12025551123");
    var queue = new TestOutbound(f.recipient(), 1);
    assertEquals(ENQUEUED, offer(f, f.message(), queue));
    var queued = queue.remove();
    long oldGeneration = queue.generation();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var waiting = new TransactionTemplate(manager).execute(status -> {
        writer.setDisclosure(f.pair(), f.b().id(),
            new PostgresRelationshipWriter.Disclosure(true, true, true, true));
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var attempt = workers.submit(() -> recipientAdmission.enqueue(f.recipient(), oldGeneration,
            f.conversation(), f.message(), queue));
        int waiter = awaitBlocker(holder);
        queue.reconnect(f.recipient());
        System.out.printf("Day 8 C5 reconnect before enqueue: holder=%d waiter=%d%n", holder, waiter);
        return attempt;
      });
      assertEquals(NOT_ENQUEUED, waiting.get(10, TimeUnit.SECONDS));
    }
    assertEquals(0, queue.size());
    assertEquals(NOT_ENQUEUED, recipientAdmission.dispatch(f.recipient(), oldGeneration, queued, queue));
    assertEquals(DENIED, recipientAdmission.dispatch(f.recipient(), queue.generation(), queued, queue));
    assertEquals(ENQUEUED, offer(f, f.message(), queue));
    var current = queue.remove();
    DirectRealtimeRecipientAdmission.RecipientQueue prohibited = (account, session, generation, event) ->
        fail("No dispatch may reach the handoff");
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var waiting = new TransactionTemplate(manager).execute(status -> {
        writer.block(f.pair(), f.a().id());
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var attempt = workers.submit(() -> recipientAdmission.dispatch(f.recipient(),
            current.generation(), current, prohibited));
        System.out.printf("Day 8 C5 block before dispatch: holder=%d waiter=%d%n", holder, awaitBlocker(holder));
        return attempt;
      });
      assertEquals(DENIED, waiting.get(10, TimeUnit.SECONDS));
    }
    writer.unblock(f.pair(), f.a().id());
    queue.reconnect(f.recipient());
    assertEquals(ENQUEUED, offer(f, f.message(), queue));
    var ready = queue.remove();
    assertEquals(ENQUEUED, recipientAdmission.dispatch(f.recipient(), ready.generation(), ready,
        (account, session, generation, event) -> event.messageId().equals(f.message())));
    jdbc.execute("alter table nexa_relationship_candidate.direct_history_intervals rename to day8_history_unavailable");
    try {
      assertEquals(UNAVAILABLE, recipientAdmission.dispatch(f.recipient(), ready.generation(), ready, prohibited));
    } finally {
      jdbc.execute("alter table nexa_relationship_candidate.day8_history_unavailable rename to direct_history_intervals");
    }
    visibility.replace(f.pair(), f.b().id(), f.conversation(), List.of(new Interval(1, 1)));
    assertEquals(DENIED, recipientAdmission.dispatch(f.recipient(), ready.generation(), ready, prohibited));
    queue.reconnect(f.recipient());
    assertEquals(ENQUEUED, offer(f, f.message(), queue));
    var beforeReplacement = queue.remove();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var waiting = new TransactionTemplate(manager).execute(status -> {
        writer.setDisclosure(f.pair(), f.b().id(),
            new PostgresRelationshipWriter.Disclosure(true, true, true, true));
        int holder = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
        var attempt = workers.submit(() -> recipientAdmission.dispatch(f.recipient(),
            beforeReplacement.generation(), beforeReplacement, queue));
        int waiter = awaitBlocker(holder);
        queue.reconnect(f.recipient());
        System.out.printf("Day 8 C5 generation replacement before dispatch: holder=%d waiter=%d%n", holder, waiter);
        return attempt;
      });
      assertEquals(NOT_ENQUEUED, waiting.get(10, TimeUnit.SECONDS));
    }
    assertEquals(0, queue.size());
    var replacementSession = caller(replacementLogin(f.b()));
    assertNotEquals(f.recipient().sessionId(), replacementSession.sessionId());
    queue.reconnect(replacementSession);
    assertEquals(NOT_ENQUEUED, recipientAdmission.enqueue(f.recipient(), queue.generation(),
        f.conversation(), f.message(), queue));
    assertEquals(DENIED, recipientAdmission.dispatch(replacementSession, ready.generation(), ready, prohibited));
    queue.reconnect(caller(f.c()));
    assertEquals(NOT_ENQUEUED, recipientAdmission.enqueue(f.recipient(), queue.generation(),
        f.conversation(), f.message(), queue));
    assertEquals(DENIED, recipientAdmission.dispatch(caller(f.c()), ready.generation(), ready, prohibited));
    assertEquals(204, logout(f.b()));
    assertEquals(DENIED, recipientAdmission.dispatch(f.recipient(), ready.generation(), ready, prohibited));
  }

  @Test
  void day8SenderAdmissionDenialAfterCommitDoesNotGateRecipient() {
    var f = recipientFixture("+12025551131", "+12025551132", "+12025551133");
    long generation = jdbc.queryForObject("""
        select generation from nexa_relationship_candidate.direct_authority_grants where id=?
        """, Long.class, f.binding());
    var evidence = new com.nexa.chat.backend.privacy.PostgresDirectAdmission.Evidence(
        f.pair(), f.pair(), f.conversation(), f.conversation(), f.message(), f.clientKey(),
        f.binding(), new com.nexa.chat.backend.privacy.RelationshipAuthority.GrantKey(f.binding(), generation));
    var sender = caller(f.a());
    var created = com.nexa.chat.backend.privacy.PostgresDirectAdmission.Outcome.CREATED;
    assertEquals(com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict.ALLOWED,
        senderAdmission.admit(sender, created, evidence, "Day 7 recipient fixture"));
    assertEquals(204, logout(f.a()));
    assertEquals(com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict.DENIED,
        senderAdmission.admit(sender, created, evidence, "Day 7 recipient fixture"));
    var queue = new TestOutbound(f.recipient(), 1);
    assertEquals(ENQUEUED, offer(f, f.message(), queue));
    assertEquals(f.message(), queue.remove().messageId());
    assertEquals(1, body(200, get(f.historyPath(), f.b())).required("items").size());
  }

  @Test
  void day8HistoryDoesNotImplyOpenAndWrongConversationIsDenied() {
    var f = recipientFixture("+12025551141", "+12025551142", "+12025551143");
    var queue = new TestOutbound(f.recipient(), 1);
    assertEquals(ENQUEUED, offer(f, f.message(), queue));
    queue.remove();
    var otherPair = AccountPair.of(f.b().id(), f.c().id());
    writer.grantConsent(otherPair, f.b().id());
    writer.setDisclosure(otherPair, f.b().id(),
        new PostgresRelationshipWriter.Disclosure(true, true, true, true));
    assertTrue(writer.setFreshOriginalPermission(otherPair, f.b().id(), true));
    var created = body(201, post("/api/v1/conversations/direct", f.b(), Map.of("peerUserId", f.c().id())));
    UUID other = uuid(created, "id");
    body(201, send("/api/v1/conversations/" + other + "/messages", f.b(),
        uuid(created, "directAuthorityId"), UUID.randomUUID(), "Unrelated conversation fixture"));
    visibility.replace(AccountPair.of(f.b().id(), f.c().id()), f.b().id(), other,
        List.of(new Interval(1, Long.MAX_VALUE)));
    assertEquals(DENIED, recipientAdmission.enqueue(f.recipient(), queue.generation(), other, f.message(), queue));
    writer.setDisclosure(f.pair(), f.b().id(), new PostgresRelationshipWriter.Disclosure(false, true, true, true));
    assertEquals(1, body(200, get(f.historyPath(), f.b())).required("items").size());
    assertEquals(DENIED, offer(f, f.message(), queue));
    assertEquals(0, queue.size());
  }

  private DirectRealtimeRecipientAdmission.Result offer(RecipientFixture f, UUID message, TestOutbound queue) {
    return recipientAdmission.enqueue(f.recipient(), queue.generation(), f.conversation(), message, queue);
  }

  /** Test transport only. Each reconnect starts a new local delivery scope. */
  private static final class TestOutbound implements DirectRealtimeRecipientAdmission.RecipientQueue {
    private final java.util.concurrent.ArrayBlockingQueue<DirectRealtimeRecipientAdmission.Delivery> events;
    private final java.util.Set<UUID> seen = new java.util.HashSet<>();
    private VerifiedCaller actor;
    private long generation = 1;

    TestOutbound(VerifiedCaller actor, int capacity) {
      this.actor = actor;
      events = new java.util.concurrent.ArrayBlockingQueue<>(capacity);
    }

    synchronized long generation() { return generation; }
    int size() { return events.size(); }
    DirectRealtimeRecipientAdmission.Delivery remove() { return events.remove(); }

    synchronized void reconnect(VerifiedCaller replacement) {
      actor = replacement;
      generation++;
      events.clear();
      seen.clear();
    }

    @Override
    public synchronized boolean offerIfCurrent(UUID account, UUID session, long expected,
                                               DirectRealtimeRecipientAdmission.Delivery event) {
      if (expected != generation || !actor.userId().equals(account) || !actor.sessionId().equals(session)
          || seen.contains(event.messageId()) || !events.offer(event)) return false;
      seen.add(event.messageId());
      return true;
    }
  }


  private RecipientFixture recipientFixture(String phoneA, String phoneB, String phoneC) {
    Actor a = account(phoneA), b = account(phoneB), c = account(phoneC);
    discoverable(b);
    friend(a, b, c);
    var pair = AccountPair.of(a.id(), b.id());
    var facts = new PostgresRelationshipWriter.Disclosure(true, true, true, true);
    for (Actor actor : List.of(a, b)) {
      writer.setDisclosure(pair, actor.id(), facts);
      writer.setFreshOriginalPermission(pair, actor.id(), true);
    }
    var opened = body(201, post("/api/v1/conversations/direct", a, Map.of("peerUserId", b.id())));
    UUID conversation = uuid(opened, "id");
    visibility.replace(pair, b.id(), conversation, List.of(new Interval(1, Long.MAX_VALUE)));
    String history = "/api/v1/conversations/" + conversation + "/messages";
    UUID binding = uuid(opened, "directAuthorityId");
    UUID clientKey = UUID.randomUUID();
    var sent = body(201, send(history, a, binding, clientKey,
        "Day 7 recipient fixture"));
    return new RecipientFixture(a, b, c, caller(b), pair, conversation, uuid(sent.required("message"), "messageId"),
        binding, clientKey);
  }

  private VerifiedCaller caller(Actor actor) {
    var auth = new JwtAuthenticationToken(decoder.decode(actor.bearer()), List.of());
    return assertDoesNotThrow(() -> java.util.Objects.requireNonNull(VerifiedCaller.fromAuthentication(auth)));
  }

  private int logout(Actor actor) {
    return http.postForEntity("/api/v1/auth/logout", Map.of("refreshToken", actor.refresh()), Void.class)
        .getStatusCode().value();
  }

  private record RecipientFixture(Actor a, Actor b, Actor c, VerifiedCaller recipient,
                                  AccountPair pair, UUID conversation, UUID message, UUID binding, UUID clientKey) {
    String historyPath() { return "/api/v1/conversations/" + conversation + "/messages"; }
  }


  private int awaitBlocker(int holder) {
    long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
    do {
      jdbc.execute("select pg_stat_clear_snapshot()");
      var waiters = jdbc.queryForList("""
          select pid from pg_stat_activity where ?=any(pg_blocking_pids(pid))
          """, Integer.class, holder);
      if (!waiters.isEmpty()) return waiters.getFirst();
      LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
    } while (System.nanoTime() < deadline);
    return fail("Expected an HTTP backend waiting for the relationship lock");
  }


  private Actor replacementLogin(Actor prior) {
    String password = UUID.randomUUID().toString();
    jdbc.update("update nexa_auth_candidate.accounts set password_hash=? where user_id=?",
        PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password), prior.id());
    var response = body(200, http.postForEntity("/api/v1/auth/login",
        Map.of("phoneE164", prior.phone(), "password", password), JsonNode.class));
    return new Actor(prior.id(), prior.phone(), response.required("accessToken").asText(),
        response.required("refreshToken").asText());
  }

  private Actor account(String phone) {
    UUID user = UUID.randomUUID();
    String password = UUID.randomUUID().toString();
    jdbc.update("insert into users(id) values (?)", user);
    jdbc.update("""
        insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled)
        values (?,?,?,true)
        """, user, phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password));
    assertTrue(writer.registerAccountEligibility(user, true));
    var auth = body(200, http.postForEntity("/api/v1/auth/login",
        Map.of("phoneE164", phone, "password", password), JsonNode.class));
    var actor = new Actor(user, phone, auth.required("accessToken").asText(), auth.required("refreshToken").asText());
    assertEquals(user, uuid(body(200, get("/api/v1/users/me", actor)), "id"));
    return actor;
  }

  private void discoverable(Actor actor) {
    jdbc.update("insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable) values (?,true)",
        actor.id());
  }

  private ResponseEntity<JsonNode> search(Actor actor, Actor target) {
    return post(CONTACTS + "/search", actor, Map.of("phoneE164", target.phone()));
  }

  private void friend(Actor a, Actor b, Actor outsider) {
    assertEquals(b.id(), uuid(body(200, search(a, b)).required("person"), "id"));
    UUID key = UUID.randomUUID();
    String requests = CONTACTS + "/friend-requests";
    var input = Map.of("recipientId", b.id(), "operationId", key);
    assertEquals(key, uuid(body(200, post(requests, a, input)), "id"));
    assertEquals(key, uuid(body(200, post(requests, a, input)), "id"));
    assertEquals(key, uuid(body(200, get(requests + "/incoming", b)).get(0), "id"));
    assertTrue(body(200, get(requests + "/incoming", outsider)).isEmpty());
    body(404, post(requests + "/" + key + "/accept", outsider, null));
    assertEquals("ACCEPTED", body(200, post(requests + "/" + key + "/accept", b, null))
        .required("status").asText());
    assertEquals(b.id(), uuid(body(200, get(CONTACTS + "/friends", a)).get(0), "id"));
    assertEquals(a.id(), uuid(body(200, get(CONTACTS + "/friends", b)).get(0), "id"));
    assertTrue(body(200, get(CONTACTS + "/friends", outsider)).isEmpty());
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.friend_requests where id=? and status='ACCEPTED'
        """, Integer.class, key));
  }

  private UUID createGroup(Actor actor, String name) {
    HttpHeaders headers = headers(actor);
    headers.set("Idempotency-Key", UUID.randomUUID().toString());
    var result = http.postForEntity(GROUPS,
        new HttpEntity<>(Map.of("name", name, "inviteeUserIds", List.of()), headers), JsonNode.class);
    return uuid(body(201, result).required("group").required("conversation"), "id");
  }

  private ResponseEntity<JsonNode> invite(UUID group, Actor actor, Actor target) {
    return post(GROUPS + "/" + group + "/invitations", actor, Map.of("inviteeUserIds", List.of(target.id())));
  }

  private ResponseEntity<JsonNode> resolveGroup(UUID id, String action, Actor actor) {
    return post("/api/v1/group-invitations/" + id + "/" + action, actor, null);
  }

  private static UUID invitationId(ResponseEntity<JsonNode> response) {
    return uuid(body(200, response).get(0), "id");
  }

  private void assertPending(UUID invitation, UUID group) {
    assertEquals("PENDING", status(invitation));
    assertEquals(1, members(group));
    assertEquals(0, jdbc.queryForObject(
        "select count(*) from group_invitations where id=? and responded_at is not null", Integer.class, invitation));
  }

  private String status(UUID invitation) {
    return jdbc.queryForObject("select status from group_invitations where id=?", String.class, invitation);
  }

  private int members(UUID group) {
    return jdbc.queryForObject("""
        select count(*) from conversation_members where conversation_id=? and status='ACTIVE'
        """, Integer.class, group);
  }

  private ResponseEntity<JsonNode> send(String path, Actor actor, UUID grant, UUID key, String message) {
    var headers = headers(actor);
    headers.set(DirectRestContracts.AUTHORITY_HEADER, grant.toString());
    var request = new java.util.LinkedHashMap<String, Object>();
    request.put("type", "TEXT");
    request.put("body", message);
    request.put("clientMessageId", key);
    request.put("attachmentIds", List.of());
    request.put("replyToMessageId", null);
    return http.postForEntity(path, new HttpEntity<>(request, headers), JsonNode.class);
  }

  private ResponseEntity<JsonNode> get(String path, Actor actor) {
    return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(actor)), JsonNode.class);
  }

  private ResponseEntity<JsonNode> post(String path, Actor actor, Object payload) {
    return http.postForEntity(path, new HttpEntity<>(payload, headers(actor)), JsonNode.class);
  }

  private static HttpHeaders headers(Actor actor) {
    var headers = new HttpHeaders();
    headers.setBearerAuth(actor.bearer());
    return headers;
  }

  private static JsonNode body(int status, ResponseEntity<JsonNode> response) {
    assertEquals(status, response.getStatusCode().value());
    return assertNotNullBody(response.getBody());
  }

  private static JsonNode assertNotNullBody(JsonNode body) {
    assertNotNull(body);
    return body;
  }

  private static UUID uuid(JsonNode body, String field) {
    return UUID.fromString(body.required(field).asText());
  }

  private record Actor(UUID id, String phone, String bearer, String refresh) {}
}
