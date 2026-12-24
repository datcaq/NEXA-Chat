package com.nexa.chat.backend.privacy;

import static com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose.*;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.auth.RelationshipTestAuth;
import com.nexa.chat.backend.messaging.DirectMessagingService;
import com.nexa.chat.backend.messaging.DirectMessagingService.*;
import com.nexa.chat.backend.messaging.DirectResponseAdmission;
import com.nexa.chat.backend.privacy.RelationshipAuthority.*;
import java.nio.charset.StandardCharsets;
import com.nexa.chat.backend.privacy.PostgresHistoryVisibility.Interval;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class PostgresRelationshipCandidateTest {
  @Container static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine");
  private static final String S = "nexa_relationship_candidate.";
  private static final PostgresRelationshipWriter.Disclosure ALL =
      new PostgresRelationshipWriter.Disclosure(true, true, true, true);
  private static JdbcTemplate jdbc;
  private static TransactionTemplate tx;
  private static RelationshipTestAuth auth;
  private static PostgresRelationshipWriter relationshipWriter;
  private static final OriginalTv1Fixture writer = new OriginalTv1Fixture();
  private static PostgresDirectAdmission finalAdmission;
  private boolean historicalTv1Replay;
  private static RelationshipPairFence pairFence;
  private static FencedRelationshipAuthority authority;
  private static DirectMessagingService storage;
  private static DirectResponseAdmission response;
  private static PostgresHistoryVisibility visibility;
  private static AtomicOriginalDisclosure atomic;
  private Actor a, b, c;
  private AccountPair pair;
  private UUID pairId;

  @BeforeAll
  static void schema() throws Exception {
    var source = new DriverManagerDataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
    var manager = new DataSourceTransactionManager(source);
    jdbc = new JdbcTemplate(source);
    tx = new TransactionTemplate(manager);
    Flyway.configure().dataSource(source).locations("classpath:db/migration", "classpath:db/direct-candidate")
        .load().migrate();
    String authDDL = sql("auth-schema/schema-candidate.sql");
    String consentDDL = sql("serving/friend-consent.sql").replace("BEGIN;","").replace("COMMIT;","");
    String relationshipDDL = sql("db/relationship-candidate/schema-candidate.sql");
    tx.executeWithoutResult(status -> {
      jdbc.execute(authDDL);
      jdbc.execute(relationshipDDL);
      jdbc.execute(consentDDL);
    });
    auth = new RelationshipTestAuth(source, manager);
    relationshipWriter = new PostgresRelationshipWriter(jdbc, manager, auth.fence());
    pairFence = new RelationshipPairFence(jdbc);
    authority = new FencedRelationshipAuthority(source, auth.fence(), new PostgresRelationshipReader(jdbc));
    visibility = new PostgresHistoryVisibility(jdbc, manager, auth.fence());
    atomic = new AtomicOriginalDisclosure(jdbc, manager, auth.fence());
    finalAdmission = new PostgresDirectAdmission(jdbc, manager, auth.fence());
    var adapter = new PersistentTestBridge();
    storage = new DirectMessagingService(jdbc, manager, adapter);
    response = new DirectResponseAdmission(jdbc, manager, adapter);
    System.out.println("Relationship candidate PostgreSQL " + jdbc.queryForObject("show server_version", String.class));
  }

  @Test
  void tv1A10ExactOperationRequiresActorPairGrantAndCurrentAcl() {
    writer.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    GrantKey original = issue(a);
    UUID key = UUID.randomUUID();
    Message msg = response.send(a, new Send(conversation, key, original.id(), "committed"));
    assertTrue(writer.setOriginalDisclosure(pair, a.user, msg.id(), original, true, true));
    writer.retireGrant(pair, a.user, original);
    GrantKey replacement = issue(a);
    assertEquals(ALLOWED, decide(a, RETIRED_REPLAY, original, msg.id()));
    assertEquals(DENIED, decide(b, ORIGINAL_OPERATION, original, msg.id()));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, replacement, msg.id()));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, new GrantKey(original.id(), original.generation() + 1), msg.id()));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, original, key));
    AccountPair other = pair(a.user, c.user);
    writer.setDisclosure(other, a.user, ALL);
    var wrongPair = tx.execute(status -> {
      pairFence.lock(List.of(other));
      return authority.decide(a.user, a.session, new Query(other, ORIGINAL_OPERATION, original, msg.id()));
    });
    assertEquals(DENIED, wrongPair.verdict());
    writer.setDisclosure(pair, a.user, new PostgresRelationshipWriter.Disclosure(true, true, true, false));
    assertEquals(DENIED, decide(a, RETIRED_REPLAY, original, msg.id()));
    assertEquals(ALLOWED, decide(a, ORIGINAL_OPERATION, original, msg.id()));
  }

  @Test
  void tv1A13ScopedEligibilityDoesNotCoverConcurrentNewPair() throws Exception {
    AccountPair other = pair(a.user, c.user);
    var oldPairWritten = new CountDownLatch(1);
    var allowCommit = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var disable = pool.submit(() -> tx.executeWithoutResult(status -> {
        writer.setPairEligibility(List.of(pair), a.user, false);
        oldPairWritten.countDown();
        await(allowCommit);
      }));
      try {
        await(oldPairWritten);
        var create = pool.submit(() -> {
          writer.setDisclosure(other, c.user, ALL);
          writer.grantConsent(other, c.user);
        });
        create.get(6, TimeUnit.SECONDS);
      } finally {
        allowCommit.countDown();
      }
      disable.get(6, TimeUnit.SECONDS);
    }
    assertEquals(DENIED, decide(a, OPEN, null, null));
    var decision = tx.execute(status -> {
      pairFence.lock(List.of(other));
      return authority.decide(c.user, c.session, new Query(other, OPEN, null, null));
    });
    assertEquals(DENIED, decision.verdict(), "A13 account-wide disable must cover concurrent new pair");
  }

  @Test
  void tv1A16PairRevisionCannotServeAsActorHistoryRevision() {
    var query = new Query(pair, HISTORY, null, null);
    long bBefore = tx.execute(status -> {
      pairFence.lock(List.of(pair));
      return authority.decide(b.user, b.session, query).policyRevision();
    });
    writer.setDisclosure(pair, a.user, new PostgresRelationshipWriter.Disclosure(true, true, false, true));
    long bAfter = tx.execute(status -> {
      pairFence.lock(List.of(pair));
      return authority.decide(b.user, b.session, query).policyRevision();
    });
    assertEquals(bBefore, bAfter, "A16 B history revision must not change for A-only ACL");
  }

  private static String sql(String path) throws Exception {
    return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
  }

  @BeforeEach
  void accounts(TestInfo test) {
    historicalTv1Replay = test.getTestMethod().orElseThrow().getName()
        .equals("tv1A10ExactOperationRequiresActorPairGrantAndCurrentAcl");
    a = seedAccount();
    b = seedAccount();
    c = seedAccount();
    pair = pair(a.user, b.user);
    relationshipWriter.setDisclosure(pair, a.user, ALL);
    relationshipWriter.setDisclosure(pair, b.user, ALL);
    pairId = jdbc.queryForObject("select id from " + S + "relationship_pairs where account_low=? and account_high=?",
        UUID.class, pair.low(), pair.high());
  }

  private void freshPair() {
    jdbc.update("delete from "+S+"direct_disclosure_policies where pair_id=?",pairId);
  }

  @Test void bilateralConsentAndFreshLineage() {
    freshPair();
    assertTrue(relationshipWriter.acceptFriendRequest(pair,b.user,pending()));
    assertEquals(2,jdbc.queryForObject("select count(*) from "+S+
        "direct_disclosure_policies where pair_id=? and friendship_request is not null and open_permit and metadata_visible",
        Integer.class,pairId).intValue());
    storage.open(a,b.user);
    GrantKey first=issue(a);
    GrantKey peer=issue(b);
    relationshipWriter.unfriend(pair);
    assertEquals("RETIRED",state(first));
    assertEquals("RETIRED",state(peer));
    assertEquals(DENIED,decide(a,RelationshipAuthority.Purpose.OPEN,null,null));
    assertTrue(relationshipWriter.acceptFriendRequest(pair,b.user,pending()));
    assertFalse(first.equals(issue(a)));
  }

  @Test void consentRollbackAndHistoricalRepair() {
    freshPair();
    UUID request=pending();
    tx.executeWithoutResult(status -> {
      assertTrue(relationshipWriter.acceptFriendRequest(pair,b.user,request));
      status.setRollbackOnly();
    });
    assertTrue(relationshipWriter.acceptFriendRequest(pair,b.user,request));
    freshPair();
    assertEquals("ELIGIBLE",relationshipWriter.reconcileFriendship(pair,true));
    assertEquals(DENIED,decide(a,RelationshipAuthority.Purpose.OPEN,null,null));
    assertEquals("APPLIED",relationshipWriter.reconcileFriendship(pair,false));
    assertEquals("RECORDED",relationshipWriter.reconcileFriendship(pair,false));
    assertEquals(ALLOWED,decide(a,RelationshipAuthority.Purpose.OPEN,null,null));
  }

  @Test void explicitDenialBeatsFriendshipRepair() {
    relationshipWriter.setDisclosure(pair,a.user,new PostgresRelationshipWriter.Disclosure(false,false,false,false));
    assertTrue(relationshipWriter.acceptFriendRequest(pair,b.user,pending()));
    assertEquals("EXPLICIT",relationshipWriter.reconcileFriendship(pair,false));
    assertEquals(DENIED,decide(a,RelationshipAuthority.Purpose.OPEN,null,null));
  }

  @Test
  void acceptanceRequiresRecipientAndUnfriendPreservesOnlyIndependentConsent() {
    UUID request = pending();
    assertFalse(relationshipWriter.acceptFriendRequest(pair, a.user, request));
    assertThrows(IllegalArgumentException.class, () -> relationshipWriter.acceptFriendRequest(pair, c.user, request));
    assertTrue(relationshipWriter.acceptFriendRequest(pair, b.user, request));
    assertFalse(relationshipWriter.acceptFriendRequest(pair, b.user, request));
    storage.open(a, b.user);
    GrantKey ga = issue(a);
    GrantKey gb = issue(b);
    relationshipWriter.grantConsent(pair, a.user);
    relationshipWriter.unfriend(pair);
    assertEquals(ALLOWED, decide(a, SEND_NEW, ga, null));
    assertEquals(DENIED, decide(b, SEND_NEW, gb, null));
    assertEquals("RETIRED", state(gb));
    relationshipWriter.revokeConsent(pair, a.user);
    assertEquals("RETIRED", state(ga));
  }

  @Test
  void openIssuesAndReusesPerActorGrantButUnblockRequiresNewAuthorizedOpen() {
    relationshipWriter.grantConsent(pair, a.user);
    assertEquals(ALLOWED, decide(a, OPEN, null, null));
    assertEquals(DENIED, decide(b, OPEN, null, null));
    assertTrue(relationshipWriter.issueForOpen(pair, a.user, a.session).isEmpty());
    storage.open(a, b.user);
    GrantKey first = issue(a);
    assertEquals(first, issue(a));
    relationshipWriter.grantConsent(pair, b.user);
    GrantKey peer = issue(b);
    for (Actor blocker : List.of(a, b)) {
      relationshipWriter.block(pair, blocker.user);
      assertEquals(DENIED, decide(a, OPEN, null, null));
      assertEquals(DENIED, decide(b, OPEN, null, null));
      relationshipWriter.unblock(pair, blocker.user);
    }
    assertEquals("RETIRED", state(first));
    assertEquals("RETIRED", state(peer));
    assertEquals(2, historyCount(first));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "update " + S + "direct_authority_history set policy_revision=0 where grant_id=?", first.id()));
    assertThrows(DataAccessException.class, () -> jdbc.update(
        "delete from " + S + "direct_authority_history where grant_id=?", first.id()));
    relationshipWriter.setDisclosure(pair, a.user, new PostgresRelationshipWriter.Disclosure(false, true, true, true));
    assertTrue(relationshipWriter.issueForOpen(pair, a.user, a.session).isEmpty());
    relationshipWriter.setDisclosure(pair, a.user, ALL);
    GrantKey next = issue(a);
    assertNotEquals(first.id(), next.id());
    assertEquals(first.generation() + 1, next.generation());
    relationshipWriter.retireGrant(pair, a.user, next);
    assertEquals("RETIRED", state(next));
  }

  @Test
  void readerSeparatesEveryPurposeAndBindsOriginalToStoredOperation() {
    jdbc.update("insert into " + S + "user_discovery_settings(user_id,discoverable) values (?,true)", b.user);
    assertEquals(ALLOWED, decide(a, DISCOVER, null, null));
    assertEquals(DENIED, decide(a, OPEN, null, null));
    assertEquals(DENIED, decide(c, DISCOVER, null, null));
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    GrantKey grant = issue(a);
    Message message = response.send(a, new Send(conversation, UUID.randomUUID(), grant.id(), "committed"));
    for (Purpose purpose : List.of(OPEN, METADATA, HISTORY, REQUESTED_SCOPE)) {
      assertEquals(ALLOWED, decide(a, purpose, null, null));
      assertEquals(DENIED, decide(c, purpose, null, null));
    }
    assertEquals(ALLOWED, decide(a, SEND_NEW, grant, null));
    assertEquals(DENIED, decide(b, SEND_NEW, grant, null));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, grant, message.id()));
    assertTrue(writer.setOriginalDisclosure(pair, a.user, message.id(), grant, true, true));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, grant, message.id()));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, grant, UUID.randomUUID()));
    relationshipWriter.retireGrant(pair, a.user, grant);
    assertEquals(DENIED, decide(a, SEND_NEW, grant, null));
    assertEquals(DENIED, decide(a, RETIRED_REPLAY, grant, message.id()));
    relationshipWriter.setDisclosure(pair, a.user, new PostgresRelationshipWriter.Disclosure(true, true, false, false));
    assertEquals(DENIED, decide(a, HISTORY, null, null));
    assertEquals(DENIED, decide(a, RETIRED_REPLAY, grant, message.id()));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, grant, message.id()));
    assertEquals(2L, jdbc.queryForObject(
        "select history_revision from " + S + "direct_disclosure_policies where pair_id=? and actor_is_low=?",
        Long.class, pairId, pair.low().equals(a.user)));
  }

  @Test
  void missingEvidenceAndDatabaseFailureAreDistinctAndFailClosed() {
    assertEquals(DENIED, decide(a, OPEN, null, null));
    var query = new Query(pair, HISTORY, null, null);
    assertEquals(UNAVAILABLE, authority.decide(a.user, a.session, query).verdict());
    jdbc.execute("ALTER TABLE " + S + "direct_disclosure_policies RENAME TO unavailable_policies");
    try {
      assertEquals(UNAVAILABLE, decide(a, HISTORY, null, null));
    } finally {
      jdbc.execute("ALTER TABLE " + S + "unavailable_policies RENAME TO direct_disclosure_policies");
    }
    assertTrue(auth.revoke(a.hash));
    assertEquals(DENIED, decide(a, HISTORY, null, null));
  }

  @Test
  void competingFriendAcceptanceAndGrantIssuanceUseOneRowPerTransition() throws Exception {
    UUID request = pending();
    assertFalse(blocked("friend acceptance", () -> assertTrue(relationshipWriter.acceptFriendRequest(pair, b.user, request)),
        () -> relationshipWriter.acceptFriendRequest(pair, b.user, request)));
    storage.open(a, b.user);
    var first = new CompletableFuture<GrantKey>();
    GrantKey second = blocked("grant issuance", () -> first.complete(issue(a)), () -> issue(a));
    assertEquals(first.join(), second);
    assertEquals(1, historyCount(second));
  }

  @Test
  void blockWriterWaitsWhenDirectSendOwnsPair() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    GrantKey grant = issue(a);
    var send = new Send(conversation, UUID.randomUUID(), grant.id(), "first");
    awaitSendThenBlock(conversation, send);
    assertEquals(1, rows(conversation));
    assertEquals("RETIRED", state(grant));
  }

  @Test
  void blockAndEligibilityWritersCanWinBeforeSend() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    GrantKey grant = issue(a);
    var send = new Send(conversation, UUID.randomUUID(), grant.id(), "blocked");
    assertEquals(DirectMessagingService.Failure.DENIED,
        blocked("new block before send", () -> relationshipWriter.block(pair, b.user),
            () -> assertThrows(Rejected.class, () -> response.send(a, send)).failure()));
    assertEquals(0, rows(conversation));
    relationshipWriter.unblock(pair, b.user);
    GrantKey next = issue(a);
    var second = new Send(conversation, UUID.randomUUID(), next.id(), "ineligible");
    assertEquals(DirectMessagingService.Failure.DENIED,
        blocked("pair eligibility before send", () -> relationshipWriter.setPairEligibility(
                List.of(pair(a.user, c.user), pair), a.user, false),
            () -> assertThrows(Rejected.class, () -> response.send(a, second)).failure()));
    assertEquals(0, rows(conversation));
    assertEquals("RETIRED", state(next));
    assertEquals(2, jdbc.queryForObject(
        "select count(*) from " + S + "relationship_pairs where "
            + "(account_low=? and not low_eligible) or (account_high=? and not high_eligible)",
        Integer.class, a.user, a.user));
  }

  @Test
  void authRevocationWinsBeforeSendWithPersistentRelationshipFacts() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    GrantKey grant = issue(a);
    var send = new Send(conversation, UUID.randomUUID(), grant.id(), "revoked");
    // Hold the exact session row used by the production Auth fence, then commit revoke.
    assertEquals(DirectMessagingService.Failure.DENIED,
        blocked("Auth row revocation before send", () -> {
          assertTrue(auth.fence().lockCurrentSession(a.user, a.session));
          jdbc.update("update nexa_auth_candidate.sessions set revoked_at=statement_timestamp() where id=?", a.session);
        }, () -> assertThrows(Rejected.class, () -> response.send(a, send)).failure()));
    assertEquals(0, rows(conversation));
    assertEquals("ACTIVE", state(grant));
  }

  @Test
  void rollbackRemovesGrantAndItsHistoryTogether() {
    relationshipWriter.grantConsent(pair, a.user);
    storage.open(a, b.user);
    var key = new CompletableFuture<GrantKey>();
    tx.executeWithoutResult(status -> {
      key.complete(issue(a));
      status.setRollbackOnly();
    });
    assertEquals(0, historyCount(key.join()));
    assertEquals(0, jdbc.queryForObject(
        "select count(*) from " + S + "direct_authority_grants where id=?", Integer.class, key.join().id()));
    assertEquals(1, issue(a).generation());
  }

  @Test
  void a13RevocationCommitsBeforeCanonicalOpenOnDifferentPair() throws Exception {
    var other = pair(a.user, c.user);
    relationshipWriter.setDisclosure(other, c.user, ALL);
    relationshipWriter.grantConsent(other, c.user);
    assertEquals(Failure.DENIED, blocked("account restriction before canonical open",
        () -> relationshipWriter.setAccountEligibility(Map.of(a.user, false)),
        () -> assertThrows(Rejected.class, () -> storage.open(c, a.user)).failure()));
    assertEquals(0, jdbc.queryForObject("""
        select count(*) from public.direct_pairs where account_low=? and account_high=?
        """, Integer.class, other.low(), other.high()));
  }

  @Test
  void a13OpenAndGrantCommitBeforeRevocationAndOldGrantCannotReturn() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    var originalGrant = new CompletableFuture<GrantKey>();
    blocked("canonical open before account restriction", () -> {
      pairFence.lock(List.of(pair));
      assertEquals(ALLOWED, authority.decide(a.user, a.session, new Query(pair, OPEN, null, null)).verdict());
      // DIRECT open owns its transaction. Stage its canonical rows in this outer transaction
      // to witness eligibility staying locked through both pair creation and grant issuance.
      insertCanonicalConversation(pair);
      originalGrant.complete(issue(a));
    }, () -> {
      relationshipWriter.setAccountEligibility(Map.of(a.user, false));
      return null;
    });
    assertEquals(DENIED, decide(a, OPEN, null, null));
    assertEquals(DENIED, decide(a, SEND_NEW, originalGrant.join(), null));
    relationshipWriter.setAccountEligibility(Map.of(a.user, true));
    assertEquals(DENIED, decide(a, SEND_NEW, originalGrant.join(), null));
    assertEquals(originalGrant.join().generation() + 1, issue(a).generation());
    assertEquals("RETIRED", state(originalGrant.join()));
  }

  @Test
  void a13MultiAccountOrderAndRollbackPreserveCurrentAuthority() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    var forward = new java.util.LinkedHashMap<UUID, Boolean>();
    forward.put(pair.low(), false);
    forward.put(pair.high(), false);
    var reverse = new java.util.LinkedHashMap<UUID, Boolean>();
    reverse.put(pair.high(), true);
    reverse.put(pair.low(), true);
    blocked("overlapping account writers", () -> relationshipWriter.setAccountEligibility(forward), () -> {
      relationshipWriter.setAccountEligibility(reverse);
      return null;
    });
    assertEquals(ALLOWED, decide(a, OPEN, null, null));
    tx.executeWithoutResult(status -> {
      relationshipWriter.setAccountEligibility(forward);
      status.setRollbackOnly();
    });
    assertEquals(ALLOWED, decide(a, OPEN, null, null));
    jdbc.update("delete from " + S + "account_eligibility where user_id=?", b.user);
    assertEquals(DENIED, decide(a, OPEN, null, null));
  }

  @Test
  void a16PersistsActorIntervalsAndClampsTheSameWatermarkAfterNewRows() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    var grant = issue(a);
    for (int i = 0; i < 4; i++) storage.send(a, new Send(conversation, UUID.randomUUID(), grant.id(), "start"));
    long bRevision = visible(b, conversation, 4).revision();
    visibility.replace(pair, a.user, conversation, List.of(new Interval(2, 3), new Interval(1, 1), new Interval(5, 9)));
    var initial = visible(a, conversation, 4);
    assertEquals(List.of(new Interval(1, 3)), initial.intervals());
    assertEquals(bRevision, visible(b, conversation, 4).revision());
    assertEquals(List.of(), visible(b, conversation, 4).intervals());
    storage.send(a, new Send(conversation, UUID.randomUUID(), grant.id(), "after watermark"));
    assertEquals(initial, visible(a, conversation, 4));
    assertEquals(List.of(new Interval(1, 3), new Interval(5, 5)), visible(a, conversation, 5).intervals());
    assertTrue(tx.execute(status ->
        visibility.read(a.user, a.session, pair, UUID.randomUUID(), 4)).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> visibility.replace(pair, a.user, conversation,
        List.of(new Interval(1, 3), new Interval(3, 4))));
    assertThrows(IllegalArgumentException.class, () -> new Interval(0, 1));
    visibility.replace(pair, b.user, conversation, List.of(new Interval(4, 4)));
    assertEquals(initial.revision(), visible(a, conversation, 4).revision());
    tx.executeWithoutResult(status -> {
      visibility.replace(pair, a.user, conversation, List.of());
      status.setRollbackOnly();
    });
    assertEquals(initial, visible(a, conversation, 4));
    visibility.replace(pair, a.user, conversation, List.of());
    assertEquals(List.of(), visible(a, conversation, 4).intervals());
    assertEquals(2, jdbc.queryForObject("select count(*) from " + S + """
        direct_history_intervals where pair_id=? and closed_revision is not null and closed_at is not null
        """, Integer.class, pairId));
  }

  @Test
  void a16ReadWaitsForAclCommitAndBothRevisionsInvalidateAcrossBlockTransitions() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    visibility.replace(pair, a.user, conversation, List.of(new Interval(2, 4)));
    assertEquals(List.of(new Interval(1, 2), new Interval(5, 5)), blocked("history replacement before read",
        () -> visibility.replace(pair, a.user, conversation, List.of(new Interval(1, 1), new Interval(2, 2), new Interval(5, 5))),
        () -> visible(a, conversation, 8).intervals()));
    var aBefore = visible(a, conversation, 8);
    var bBefore = visible(b, conversation, 8);
    relationshipWriter.block(pair, a.user);
    assertTrue(tx.execute(status -> visibility.read(a.user, a.session, pair, conversation, 8)).isEmpty());
    assertTrue(tx.execute(status -> visibility.read(b.user, b.session, pair, conversation, 8)).isEmpty());
    relationshipWriter.unblock(pair, a.user);
    assertTrue(visible(a, conversation, 8).revision() > aBefore.revision());
    assertTrue(visible(b, conversation, 8).revision() > bBefore.revision());
  }

  @Test
  void a10CommitsOneBoundDisclosureAndRevocationDeniesFreshAdmission() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    var grant = issue(a);
    UUID key = UUID.randomUUID();
    assertTrue(relationshipWriter.setFreshOriginalPermission(pair, a.user, true));
    Message result = tx.execute(status -> atomic.create(a.user, a.session, pair, conversation, grant, key,
        () -> insertAtomicMessage(conversation, key, grant.id(), a.user)));
    assertEquals(1, rows(conversation));
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_operation_disclosures
         where message_id=? and grant_id=? and original_visible and not retired_replay
           and authorized_revision is not null
        """, Integer.class, result.id(), grant.id()));
    assertEquals(ALLOWED, decide(a, ORIGINAL_OPERATION, grant, result.id()));
    assertEquals(DENIED, decide(b, ORIGINAL_OPERATION, grant, result.id()));
    assertEquals(DENIED, decide(a, RETIRED_REPLAY, grant, result.id()));
    var evidence = new PostgresDirectAdmission.Evidence(pair, pair, conversation, conversation,
        result.id(), key, grant.id(), grant);
    assertEquals(ALLOWED, admit(PostgresDirectAdmission.Outcome.CREATED, evidence, result.text()));
    assertTrue(auth.revoke(a.hash));
    assertEquals(DENIED, admit(PostgresDirectAdmission.Outcome.CREATED, evidence, result.text()));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, grant, result.id()));
    assertEquals(1, rows(conversation));
  }

  @Test
  void a10DenialWrongBindingAndFailedPersistenceRollBackTheMessage() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    var grant = issue(a);
    UUID key = UUID.randomUUID();
    assertThrows(AtomicOriginalDisclosure.Denied.class, () -> tx.execute(status ->
        atomic.create(a.user, a.session, pair, conversation, grant, key,
            () -> fail("Message insertion must be unreachable without affirmative policy"))));
    relationshipWriter.setFreshOriginalPermission(pair, a.user, true);
    assertThrows(AtomicOriginalDisclosure.Denied.class, () -> tx.execute(status ->
        atomic.create(a.user, a.session, pair, conversation, grant, key,
            () -> insertAtomicMessage(conversation, key, UUID.randomUUID(), a.user))));
    assertThrows(AtomicOriginalDisclosure.Denied.class, () -> tx.execute(status ->
        atomic.create(a.user, a.session, pair, conversation, new GrantKey(grant.id(), grant.generation()+1), key,
            () -> fail("Wrong generation must deny before insertion"))));
    assertThrows(DataAccessException.class, () -> tx.execute(status -> {
      jdbc.execute("alter table " + S + """
          direct_operation_disclosures add constraint simulate_failed_disclosure
            check (authorized_revision is null)
          """);
      return atomic.create(a.user, a.session, pair, conversation, grant, key,
          () -> insertAtomicMessage(conversation, key, grant.id(), a.user));
    }));
    assertEquals(0, rows(conversation));
    assertEquals(0L, jdbc.queryForObject("select last_sequence from direct_pairs where conversation_id=?",
        Long.class, conversation));
  }

  @Test
  void a10ConcurrentDuplicateAndPreexistingMessageCannotCreateAnotherDisclosure() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    var grant = issue(a);
    relationshipWriter.setFreshOriginalPermission(pair, a.user, true);
    UUID key = UUID.randomUUID();
    var saved = new CompletableFuture<Message>();
    blocked("fresh disclosure before duplicate", () -> saved.complete(atomic.create(a.user, a.session,
        pair, conversation, grant, key, () -> insertAtomicMessage(conversation, key, grant.id(), a.user))),
        () -> assertThrows(DataAccessException.class, () -> tx.execute(status ->
            atomic.create(a.user, a.session, pair, conversation, grant, key,
                () -> insertAtomicMessage(conversation, key, grant.id(), a.user)))));
    assertEquals(1, rows(conversation));
    assertEquals(1, jdbc.queryForObject("select count(*) from " + S
        + "direct_operation_disclosures where message_id=?", Integer.class, saved.join().id()));
    UUID oldKey = UUID.randomUUID();
    Message older = storage.send(a, new Send(conversation, oldKey, grant.id(), "older operation"));
    assertThrows(AtomicOriginalDisclosure.Denied.class, () -> tx.execute(status ->
        atomic.create(a.user, a.session, pair, conversation, grant, oldKey, () -> older)));
    assertEquals(DENIED, decide(a, ORIGINAL_OPERATION, grant, older.id()));
  }

  @Test
  void a13AuthStatusChangeParticipatesInBothOpenOrdersAndInvalidatesOldGrant() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    assertEquals(Failure.DENIED, blocked("Auth peer disable before OPEN",
        () -> setAuthStatus(b, false),
        () -> assertThrows(Rejected.class, () -> storage.open(a, b.user)).failure()));
    setAuthStatus(b, true);
    storage.open(a, b.user);
    var old = new CompletableFuture<GrantKey>();
    blocked("OPEN grant before Auth peer disable", () -> old.complete(issue(a)), () -> {
      setAuthStatus(b, false);
      return null;
    });
    assertEquals(DENIED, decide(a, SEND_NEW, old.join(), null));
    setAuthStatus(b, true);
    assertEquals(DENIED, decide(a, SEND_NEW, old.join(), null));
    assertEquals(old.join().generation() + 1, issue(a).generation());
    tx.executeWithoutResult(status -> {
      setAuthStatus(b, false);
      status.setRollbackOnly();
    });
    assertEquals(ALLOWED, decide(a, OPEN, null, null));
  }

  @Test
  void a10FinalAdmissionChecksCommittedBindingReplayAndConflict() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    var grant = issue(a);
    relationshipWriter.setFreshOriginalPermission(pair, a.user, true);
    UUID key = UUID.randomUUID();
    var message = tx.execute(status -> atomic.create(a.user, a.session, pair, conversation, grant, key,
        () -> insertAtomicMessage(conversation, key, grant.id(), a.user)));
    var evidence = new PostgresDirectAdmission.Evidence(pair, pair, conversation, conversation,
        message.id(), key, grant.id(), grant);
    assertEquals(ALLOWED, admit(PostgresDirectAdmission.Outcome.CREATED, evidence, message.text()));
    assertEquals(ALLOWED, admit(PostgresDirectAdmission.Outcome.REPLAYED, evidence, message.text()));
    assertEquals(DENIED, admit(PostgresDirectAdmission.Outcome.REPLAYED, evidence, "different payload"));
    assertEquals(ALLOWED, admit(PostgresDirectAdmission.Outcome.CONFLICT, evidence, "different payload"));
    assertEquals(DENIED, finalAdmission.admit(b.user, b.session, PostgresDirectAdmission.Outcome.CREATED,
        evidence, message.text()));
    var wrongKey = new PostgresDirectAdmission.Evidence(pair, pair, conversation, conversation,
        message.id(), UUID.randomUUID(), grant.id(), grant);
    assertEquals(DENIED, admit(PostgresDirectAdmission.Outcome.CONFLICT, wrongKey, "different payload"));
    var wrongConversation = new PostgresDirectAdmission.Evidence(pair, pair, conversation, UUID.randomUUID(),
        message.id(), key, grant.id(), grant);
    assertEquals(DENIED, admit(PostgresDirectAdmission.Outcome.CREATED, wrongConversation, message.text()));
    var wrongPair = new PostgresDirectAdmission.Evidence(pair, pair(a.user, c.user), conversation, conversation,
        message.id(), key, grant.id(), grant);
    assertEquals(DENIED, admit(PostgresDirectAdmission.Outcome.CREATED, wrongPair, message.text()));
    assertEquals(1, rows(conversation));
    tx.executeWithoutResult(status -> assertThrows(IllegalStateException.class,
        () -> admit(PostgresDirectAdmission.Outcome.CREATED, evidence, message.text())));
    relationshipWriter.retireGrant(pair, a.user, grant);
    jdbc.update("update " + S + "direct_operation_disclosures set retired_replay=true where message_id=?",
        message.id());
    for (var outcome : PostgresDirectAdmission.Outcome.values()) {
      assertEquals(DENIED, admit(outcome, evidence, "different payload"));
    }
    assertEquals(DENIED, admit(PostgresDirectAdmission.Outcome.REPLAYED, evidence, message.text()));
    assertEquals(DENIED, decide(a, RETIRED_REPLAY, grant, message.id()));
    assertEquals(1, rows(conversation));
  }

  @Test
  void a10BlockAndSessionRevocationWinBeforeAtomicCreation() throws Exception {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    GrantKey first = issue(a);
    relationshipWriter.setFreshOriginalPermission(pair, a.user, true);
    UUID clientKey = UUID.randomUUID();
    blocked("block before atomic DIRECT", () -> relationshipWriter.block(pair, b.user), () ->
        assertThrows(AtomicOriginalDisclosure.Denied.class, () -> tx.execute(status ->
            atomic.create(a.user, a.session, pair, conversation, first, clientKey,
                () -> fail("Blocked send reached storage")))));
    relationshipWriter.unblock(pair, b.user);
    GrantKey next = issue(a);
    blocked("session revoke before atomic DIRECT", () -> {
      assertTrue(auth.fence().lockCurrentSession(a.user, a.session));
      jdbc.update("update nexa_auth_candidate.sessions set revoked_at=statement_timestamp() where id=?", a.session);
    }, () -> assertThrows(AtomicOriginalDisclosure.Denied.class, () -> tx.execute(status ->
        atomic.create(a.user, a.session, pair, conversation, next, clientKey,
            () -> fail("Revoked session reached storage")))));
    assertEquals(0, rows(conversation));
    assertEquals(0, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_operation_disclosures
         where grant_id in (?,?)
        """, Integer.class, first.id(), next.id()));
  }

  @Test
  void a16BOnlyHistoryAclAndNoOpIntervalUpdateKeepARevision() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    visibility.replace(pair, a.user, conversation, List.of(new Interval(1, 4)));
    var aBefore = visible(a, conversation, 4);
    long bBefore = visible(b, conversation, 4).revision();
    relationshipWriter.setDisclosure(pair, b.user,
        new PostgresRelationshipWriter.Disclosure(true, true, false, true));
    assertEquals(aBefore, visible(a, conversation, 4));
    assertTrue(tx.execute(status -> visibility.read(b.user, b.session, pair, conversation, 4)).isEmpty());
    relationshipWriter.setDisclosure(pair, b.user, ALL);
    assertTrue(visible(b, conversation, 4).revision() > bBefore);
    visibility.replace(pair, a.user, conversation, List.of(new Interval(1, 2), new Interval(3, 4)));
    assertEquals(aBefore, visible(a, conversation, 4));
  }

  private Verdict admit(PostgresDirectAdmission.Outcome outcome, PostgresDirectAdmission.Evidence evidence,
                        String text) {
    return finalAdmission.admit(a.user, a.session, outcome, evidence, text);
  }

  @Test
  void lifecycleRetirementPreservesOrderWhenDatabaseClockIsBehind() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID conversation = storage.open(a, b.user);
    UUID grantId = UUID.randomUUID();
    boolean low = pair.low().equals(a.user);
    tx.executeWithoutResult(status -> {
      pairFence.lock(List.of(pair));
      jdbc.update("""
          insert into nexa_relationship_candidate.direct_authority_grants
            (id,pair_id,actor_is_low,conversation_id,generation,low_eligibility_revision,
             high_eligibility_revision,issued_at)
          values (?,?,?,?,1,0,0,statement_timestamp()+interval '5 minutes')
          """, grantId, pairId, low, conversation);
      jdbc.update("""
          insert into nexa_relationship_candidate.direct_history_intervals
            (pair_id,actor_is_low,conversation_id,first_sequence,last_sequence,opened_revision,opened_at)
          values (?,?,?,1,4,1,statement_timestamp()+interval '5 minutes')
          """, pairId, low, conversation);
    });
    relationshipWriter.block(pair, b.user);
    visibility.replace(pair, a.user, conversation, List.of());
    assertEquals("RETIRED", state(new GrantKey(grantId, 1)));
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_authority_grants
         where id=? and retired_at=issued_at
        """, Integer.class, grantId));
    assertEquals(1, jdbc.queryForObject("""
        select count(*) from nexa_relationship_candidate.direct_history_intervals
         where pair_id=? and closed_at=opened_at
        """, Integer.class, pairId));
  }

  @Test
  void tv1A10FinalConflictRequiresRequestedGrantStillActive() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID originalConversation = storage.open(a, b.user);
    GrantKey original = issue(a);
    relationshipWriter.setFreshOriginalPermission(pair, a.user, true);
    UUID key = UUID.randomUUID();
    var committed = tx.execute(status -> atomic.create(a.user, a.session, pair, originalConversation,
        original, key, () -> insertAtomicMessage(originalConversation, key, original.id(), a.user)));

    AccountPair requestedPair = pair(a.user, c.user);
    relationshipWriter.setDisclosure(requestedPair, a.user, ALL);
    relationshipWriter.grantConsent(requestedPair, a.user);
    UUID requestedConversation = storage.open(a, c.user);
    GrantKey requested = relationshipWriter.issueForOpen(requestedPair, a.user, a.session).orElseThrow();
    var evidence = new PostgresDirectAdmission.Evidence(requestedPair, pair, requestedConversation,
        originalConversation, committed.id(), key, requested.id(), original);
    assertEquals(ALLOWED, admit(PostgresDirectAdmission.Outcome.CONFLICT, evidence, committed.text()));
    relationshipWriter.retireGrant(requestedPair, a.user, requested);
    assertEquals(DENIED, admit(PostgresDirectAdmission.Outcome.CONFLICT, evidence, committed.text()),
        "R1 final CONFLICT must require the requested binding to be ACTIVE");
  }

  @Test
  void a10ConflictRequiresExactCurrentGrantForTheRequestedPairAndActor() {
    var conflict = crossPairConflict();
    var requested = conflict.requestedGrant();
    assertEquals(ALLOWED, admitConflict(conflict, requested.id(), requested));

    var unknown = new GrantKey(UUID.randomUUID(), requested.generation());
    assertEquals(DENIED, admitConflict(conflict, unknown.id(), unknown));
    assertEquals(DENIED, admitConflict(conflict, requested.id(), unknown));
    assertEquals(DENIED, admitConflict(conflict, requested.id(),
        new GrantKey(requested.id(), requested.generation() + 1)));
    assertEquals(DENIED, admitConflict(conflict, conflict.originalGrant().id(), conflict.originalGrant()));
    assertEquals(DENIED, admitConflict(conflict, null, null));

    relationshipWriter.setDisclosure(conflict.requestedPair(), c.user, ALL);
    relationshipWriter.grantConsent(conflict.requestedPair(), c.user);
    var peersGrant = relationshipWriter.issueForOpen(conflict.requestedPair(), c.user, c.session).orElseThrow();
    assertEquals(DENIED, admitConflict(conflict, peersGrant.id(), peersGrant));
    assertEquals(DENIED, finalAdmission.admit(c.user, c.session, PostgresDirectAdmission.Outcome.CONFLICT,
        conflict.evidence(requested.id(), requested), conflict.message().text()));

    relationshipWriter.retireGrant(conflict.requestedPair(), a.user, requested);
    assertEquals(DENIED, admitConflict(conflict, requested.id(), requested));
    var replacement = relationshipWriter.issueForOpen(conflict.requestedPair(), a.user, a.session).orElseThrow();
    assertEquals(requested.generation() + 1, replacement.generation());
    assertEquals(DENIED, admitConflict(conflict, requested.id(), requested));
    assertEquals(DENIED, admitConflict(conflict, requested.id(), null));
    assertEquals(ALLOWED, admitConflict(conflict, replacement.id(), replacement));
    assertEquals(1, rows(conflict.message().conversationId()));
    assertEquals(0, rows(conflict.requestedConversation()));
  }

  @Test
  void a10ConflictRequiresIndependentCurrentRequestedAndOriginalDisclosure() {
    var conflict = crossPairConflict();
    var grant = conflict.requestedGrant();
    relationshipWriter.setDisclosure(conflict.requestedPair(), a.user,
        new PostgresRelationshipWriter.Disclosure(true, true, true, false));
    assertEquals(DENIED, admitConflict(conflict, grant.id(), grant));

    relationshipWriter.setDisclosure(conflict.requestedPair(), a.user, ALL);
    assertEquals(ALLOWED, admitConflict(conflict, grant.id(), grant));
    assertTrue(relationshipWriter.revokeOriginalDisclosure(pair, a.user, conflict.message().id(),
        conflict.originalGrant()));
    assertEquals(DENIED, admitConflict(conflict, grant.id(), grant));
    assertEquals(1, rows(conflict.message().conversationId()));
  }

  @Test
  void a10ConflictWaitsForRequestedGrantRetirementToCommit() throws Exception {
    var conflict = crossPairConflict();
    var grant = conflict.requestedGrant();
    assertEquals(ALLOWED, admitConflict(conflict, grant.id(), grant));
    assertEquals(DENIED, blocked("requested grant retirement before final conflict",
        () -> relationshipWriter.retireGrant(conflict.requestedPair(), a.user, grant),
        () -> admitConflict(conflict, grant.id(), grant)));
    assertEquals("RETIRED", state(grant));
    assertEquals("ACTIVE", state(conflict.originalGrant()));
    assertEquals(1, rows(conflict.message().conversationId()));
    assertEquals(0, rows(conflict.requestedConversation()));
  }

  @Test
  void a10ConflictReturnsUnavailableWhenGrantTableCannotBeRead() {
    var conflict = crossPairConflict();
    var grant = conflict.requestedGrant();
    jdbc.execute("ALTER TABLE " + S + "direct_authority_grants RENAME TO unavailable_conflict_grants");
    try {
      assertEquals(UNAVAILABLE, admitConflict(conflict, grant.id(), grant));
      assertEquals(UNAVAILABLE, admitConflict(conflict, grant.id(), null));
    } finally {
      jdbc.execute("ALTER TABLE " + S + "unavailable_conflict_grants RENAME TO direct_authority_grants");
    }
    assertEquals(ALLOWED, admitConflict(conflict, grant.id(), grant));
  }

  @Test
  void a10ConflictReturnsUnavailableWhenDatabaseRejectsTheConnection() {
    var conflict = crossPairConflict();
    var grant = conflict.requestedGrant();
    var refusedSource = new DriverManagerDataSource(DB.getJdbcUrl(), "unprovisioned_" + UUID.randomUUID(),
        DB.getPassword());
    var unavailable = new PostgresDirectAdmission(new JdbcTemplate(refusedSource),
        new DataSourceTransactionManager(refusedSource), auth.fence());
    assertEquals(UNAVAILABLE, unavailable.admit(a.user, a.session, PostgresDirectAdmission.Outcome.CONFLICT,
        conflict.evidence(grant.id(), grant), conflict.message().text()));
    assertEquals(1, rows(conflict.message().conversationId()));
  }

  private CrossPairConflict crossPairConflict() {
    relationshipWriter.grantConsent(pair, a.user);
    UUID originalConversation = storage.open(a, b.user);
    GrantKey original = issue(a);
    relationshipWriter.setFreshOriginalPermission(pair, a.user, true);
    UUID key = UUID.randomUUID();
    var committed = tx.execute(status -> atomic.create(a.user, a.session, pair, originalConversation,
        original, key, () -> insertAtomicMessage(originalConversation, key, original.id(), a.user)));

    AccountPair requestedPair = pair(a.user, c.user);
    relationshipWriter.setDisclosure(requestedPair, a.user, ALL);
    relationshipWriter.grantConsent(requestedPair, a.user);
    UUID requestedConversation = storage.open(a, c.user);
    var requestedGrant = relationshipWriter.issueForOpen(requestedPair, a.user, a.session).orElseThrow();
    return new CrossPairConflict(requestedPair, pair, requestedConversation, committed, requestedGrant, original);
  }

  private Verdict admitConflict(CrossPairConflict conflict, UUID binding, GrantKey grant) {
    return admit(PostgresDirectAdmission.Outcome.CONFLICT, conflict.evidence(binding, grant),
        conflict.message().text());
  }

  private record CrossPairConflict(AccountPair requestedPair, AccountPair originalPair,
                                   UUID requestedConversation, Message message,
                                   GrantKey requestedGrant, GrantKey originalGrant) {
    PostgresDirectAdmission.Evidence evidence(UUID binding, GrantKey grant) {
      return new PostgresDirectAdmission.Evidence(requestedPair, originalPair, requestedConversation,
          message.conversationId(), message.id(), message.clientMessageId(), binding, originalGrant, grant);
    }
  }

  private void setAuthStatus(Actor actor, boolean enabled) {
    assertEquals(1, jdbc.update("update nexa_auth_candidate.accounts set enabled=? where user_id=?",
        enabled, actor.user));
  }

  private PostgresHistoryVisibility.VisibleHistory visible(Actor actor, UUID conversation, long watermark) {
    return tx.execute(status -> visibility.read(actor.user, actor.session, pair, conversation, watermark)).orElseThrow();
  }

  private void insertCanonicalConversation(AccountPair accounts) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        insert into public.conversations(id,type,title,created_at,updated_at)
        values (?,'DIRECT','',statement_timestamp(),statement_timestamp())
        """, id);
    jdbc.update("insert into public.direct_pairs(conversation_id,account_low,account_high) values (?,?,?)",
        id, accounts.low(), accounts.high());
    jdbc.update("""
        insert into public.conversation_members(id,conversation_id,user_id,role,status,joined_at)
        values (?,?,?,'MEMBER','ACTIVE',statement_timestamp()),
               (?,?,?,'MEMBER','ACTIVE',statement_timestamp())
        """, UUID.randomUUID(), id, accounts.low(), UUID.randomUUID(), id, accounts.high());
  }

  private Message insertAtomicMessage(UUID conversation, UUID key, UUID binding, UUID sender) {
    var sequence = jdbc.queryForObject("""
        update public.direct_pairs set last_sequence=last_sequence+1 where conversation_id=?
        returning last_sequence
        """, Long.class, conversation);
    UUID id = UUID.randomUUID();
    jdbc.update("""
        insert into public.direct_text_messages
          (id,conversation_id,sender_id,client_message_id,authority_binding,payload,server_sequence)
        values (?,?,?,?,?,'atomic fixture',?)
        """, id, conversation, sender, key, binding, sequence);
    return new Message(id, conversation, sender, key, "atomic fixture", Instant.now(), sequence);
  }

  private void awaitSendThenBlock(UUID conversation, Send send) throws Exception {
    var acquired = new CompletableFuture<Integer>();
    var release = new CountDownLatch(1);
    try (var workers = Executors.newFixedThreadPool(2)) {
      // Hold the reader transaction's resource via the real TV2 storage call. The test adapter
      // registers a before-commit barrier only for this sender to observe the writer waiting.
      var holder = workers.submit(() -> {
        BARRIER.set(() -> {
          acquired.complete(pid());
          await(release);
        });
        try { return storage.send(a, send); } finally { BARRIER.remove(); }
      });
      try {
        int pid = acquired.get(8, TimeUnit.SECONDS);
        var blocker = workers.submit(() -> relationshipWriter.block(pair, b.user));
        witness(pid, "block writer after send");
        release.countDown();
        assertEquals(conversation, holder.get(8, TimeUnit.SECONDS).conversationId());
        blocker.get(8, TimeUnit.SECONDS);
      } finally {
        release.countDown();
      }
    }
  }

  private static <T> T blocked(String schedule, Runnable holding, Supplier<T> waiting) throws Exception {
    var acquired = new CompletableFuture<Integer>();
    var release = new CountDownLatch(1);
    try (var workers = Executors.newFixedThreadPool(2)) {
      var holder = workers.submit(() -> tx.executeWithoutResult(status -> {
        try {
          holding.run();
        } catch (RuntimeException | AssertionError failure) {
          acquired.completeExceptionally(failure);
          throw failure;
        }
        System.out.printf("Relationship C5 %s holder xid=%s%n", schedule,
            jdbc.queryForObject("select pg_current_xact_id()::text", String.class));
        acquired.complete(pid());
        await(release);
      }));
      try {
        int blocker = acquired.get(8, TimeUnit.SECONDS);
        var waiter = workers.submit(waiting::get);
        witness(blocker, schedule);
        release.countDown();
        holder.get(8, TimeUnit.SECONDS);
        T outcome = waiter.get(8, TimeUnit.SECONDS);
        System.out.printf("Relationship C5 %s holder committed; waiter returned%n", schedule);
        return outcome;
      } finally {
        release.countDown();
      }
    }
  }

  private static int pid() { return jdbc.queryForObject("select pg_backend_pid()", Integer.class); }

  private static void witness(int blocker, String schedule) throws InterruptedException {
    long end = System.nanoTime() + Duration.ofSeconds(4).toNanos();
    do {
      var pids = jdbc.queryForList("""
          select pid from pg_stat_activity where ?=any(pg_blocking_pids(pid)) and wait_event_type='Lock'
          """, Integer.class, blocker);
      if (!pids.isEmpty()) {
        System.out.printf("Relationship C5 %s waiter=%d blocker=%d%n", schedule, pids.getFirst(), blocker);
        return;
      }
      Thread.sleep(20);
    } while (System.nanoTime() < end);
    fail("No PostgreSQL lock witness for " + schedule);
  }

  private static void await(CountDownLatch release) {
    try { assertTrue(release.await(8, TimeUnit.SECONDS)); }
    catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private GrantKey issue(Actor who) {
    return relationshipWriter.issueForOpen(pair, who.user, who.session).orElseThrow();
  }

  private Verdict decide(Actor actor, Purpose purpose, GrantKey grant, UUID operation) {
    return tx.execute(status -> {
      pairFence.lock(List.of(pair));
      var query = new Query(pair, purpose, grant, operation);
      if (historicalTv1Replay && (purpose == ORIGINAL_OPERATION || purpose == RETIRED_REPLAY)) {
        return writer.evaluateHistoricalReplay(actor, query);
      }
      return authority.decide(actor.user, actor.session, query).verdict();
    });
  }

  /** The pinned A10 test asserts an old positive R08 example. Only this fixture may project it. */
  private static final class OriginalTv1Fixture {
    void grantConsent(AccountPair pair, UUID actor) { relationshipWriter.grantConsent(pair, actor); }
    void retireGrant(AccountPair pair, UUID actor, GrantKey grant) { relationshipWriter.retireGrant(pair, actor, grant); }
    void setDisclosure(AccountPair pair, UUID actor, PostgresRelationshipWriter.Disclosure disclosure) {
      relationshipWriter.setDisclosure(pair, actor, disclosure);
    }
    void setPairEligibility(List<AccountPair> pairs, UUID actor, boolean eligible) {
      relationshipWriter.setPairEligibility(pairs, actor, eligible);
    }
    boolean setOriginalDisclosure(AccountPair pair, UUID actor, UUID message, GrantKey grant,
                                  boolean visible, boolean retiredReplay) {
      return tx.execute(status -> {
        pairFence.lock(List.of(pair));
        return jdbc.update("""
            INSERT INTO nexa_relationship_candidate.direct_operation_disclosures
                (message_id,grant_id,original_visible,retired_replay)
            SELECT m.id,g.id,?,?
              FROM nexa_relationship_candidate.relationship_pairs p
              JOIN nexa_relationship_candidate.direct_authority_grants g ON g.pair_id=p.id
              JOIN public.direct_text_messages m ON m.conversation_id=g.conversation_id AND m.authority_binding=g.id
             WHERE p.account_low=? AND p.account_high=? AND g.actor_is_low=?
               AND g.id=? AND g.generation=? AND m.id=? AND m.sender_id=?
            """, visible, retiredReplay, pair.low(), pair.high(), pair.low().equals(actor),
            grant.id(), grant.generation(), message, actor) == 1;
      });
    }

    Verdict evaluateHistoricalReplay(Actor actor, Query query) {
      if (!auth.fence().lockCurrentSession(actor.user, actor.session)) return DENIED;
      var facts = new PostgresRelationshipReader(jdbc)
          .read(actor.user, new Query(query.pair(), ORIGINAL_OPERATION, query.grant(), query.committedOperationId()));
      return facts.map(f -> {
        var old = jdbc.query("""
            SELECT o.original_visible,o.retired_replay
              FROM nexa_relationship_candidate.direct_operation_disclosures o
              JOIN public.direct_text_messages m ON m.id=o.message_id
             WHERE m.id=? AND m.sender_id=? AND o.grant_id=?
            """, (row, index) -> new boolean[]{row.getBoolean(1), row.getBoolean(2)},
            query.committedOperationId(), actor.user, query.grant().id()).stream().findFirst()
            .orElseGet(() -> new boolean[2]);
        return FencedRelationshipAuthority.evaluate(query, new FencedRelationshipAuthority.Facts(
            f.pair(), f.discoverable(), f.activeFriendship(), f.directionalConsent(), f.grant(), f.lifecycle(),
            f.openPermit(), f.metadataVisible(), f.historyVisible(), f.requestedScopeVisible(),
            old[0], old[1], f.policyRevision())).verdict();
      }).orElse(DENIED);
    }
  }

  private UUID pending() {
    return tx.execute(status -> {
      pairFence.lock(List.of(pair));
      return jdbc.queryForObject("insert into " + S
          + "friend_requests(pair_id,requester_is_low) values (?,?) returning id", UUID.class,
          pairId, pair.low().equals(a.user));
    });
  }

  private int rows(UUID id) {
    return jdbc.queryForObject("select count(*) from public.direct_text_messages where conversation_id=?",
        Integer.class, id);
  }

  private int historyCount(GrantKey key) {
    return jdbc.queryForObject("select count(*) from " + S + "direct_authority_history where grant_id=?",
        Integer.class, key.id());
  }

  private String state(GrantKey key) {
    return jdbc.queryForObject("select lifecycle from " + S + "direct_authority_grants where id=?",
        String.class, key.id());
  }

  private static Actor seedAccount() {
    UUID user = UUID.randomUUID();
    UUID session = UUID.randomUUID();
    String hash = UUID.randomUUID().toString().replace("-", "").repeat(2);
    jdbc.update("insert into public.users(id) values (?)", user);
    jdbc.update("insert into nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled) values (?,?,?,true)",
        user, "+84" + String.format("%010d", Integer.toUnsignedLong(user.hashCode())), "{noop}unused-in-db-test");
    assertTrue(relationshipWriter.registerAccountEligibility(user, true));
    jdbc.update("insert into nexa_auth_candidate.sessions(id,user_id,created_at,absolute_expires_at) "
        + "values (?,?,now(),now()+interval '1 day')", session, user);
    jdbc.update("insert into nexa_auth_candidate.refresh_credentials(token_hash,session_id,generation) values (?,?,0)",
        hash, session);
    return new Actor(user, session, hash);
  }

  private static AccountPair pair(UUID a, UUID b) {
    return a.toString().compareTo(b.toString()) < 0 ? new AccountPair(a,b) : new AccountPair(b,a);
  }

  private static final ThreadLocal<Runnable> BARRIER = new ThreadLocal<>();
  private record Actor(UUID user, UUID session, String hash) implements Caller {}

  /** Bridge for exercising the existing service while the production R1 Operations remain gated. */
  private static final class PersistentTestBridge implements Authority {
    @Override public UUID authenticate(Caller caller) { return ((Actor) caller).user; }
    @Override public boolean mayOpen(Caller caller, UUID account, AccountPair pair) {
      return allowed(caller, pair, OPEN, null);
    }
    @Override public boolean mayDisclose(Caller caller, UUID account, AccountPair pair) {
      return allowed(caller, pair, REQUESTED_SCOPE, null);
    }
    @Override public Admission admission(Caller caller, UUID account, AccountPair pair, UUID binding) {
      var grant = jdbc.query("select id,generation from " + S + "direct_authority_grants where id=?",
          (row, index) -> new GrantKey(row.getObject(1, UUID.class), row.getLong(2)), binding).stream().findFirst();
      if (grant.isEmpty() || !allowed(caller, pair, SEND_NEW, grant.get())) return Admission.DENIED;
      Runnable barrier = BARRIER.get();
      if (barrier != null) barrier.run();
      return Admission.ACTIVE;
    }
    private boolean allowed(Caller caller, AccountPair pair, Purpose purpose, GrantKey grant) {
      var actor = (Actor) caller;
      return authority.decide(actor.user, actor.session, new Query(pair, purpose, grant, null)).verdict() == ALLOWED;
    }
  }
}
