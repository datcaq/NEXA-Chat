package com.nexa.chat.backend.privacy;

import static com.nexa.chat.backend.privacy.RelationshipAuthority.Lifecycle.*;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Purpose.*;
import static com.nexa.chat.backend.privacy.RelationshipAuthority.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.privacy.FencedRelationshipAuthority.Facts;
import com.nexa.chat.backend.privacy.RelationshipAuthority.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "NEXA_DISPOSABLE_AUTH_TEST_URL",
    matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/nexa_auth_combined_disposable")
class RelationshipAuthorityPostgresTest {
  private final UUID actor = UUID.randomUUID();
  private final UUID peer = UUID.randomUUID();
  private final UUID session = UUID.randomUUID();
  private final GrantKey grant = new GrantKey(UUID.randomUUID(), 1);
  private final UUID operation = UUID.randomUUID();
  private final AccountPair pair = actor.toString().compareTo(peer.toString()) < 0
      ? new AccountPair(actor, peer) : new AccountPair(peer, actor);
  private final DriverManagerDataSource source = new DriverManagerDataSource(
      System.getenv("NEXA_DISPOSABLE_AUTH_TEST_URL"),
      System.getenv("NEXA_DISPOSABLE_AUTH_TEST_USER"),
      System.getenv("NEXA_DISPOSABLE_AUTH_TEST_PASSWORD"));
  private final JdbcTemplate jdbc = new JdbcTemplate(source);
  private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(source));
  private final FencedRelationshipAuthority authority = new FencedRelationshipAuthority(
      source, (user, sid) -> Boolean.TRUE.equals(jdbc.queryForObject("""
          select current_session from authority_fixture where actor = ? and sid = ? for update
          """, Boolean.class, user, sid)), this::read);

  @Test
  void currentPolicyReadsAreIndependentAndFailClosed() {
    assertEquals(UNAVAILABLE, decide(SEND_NEW));
    tx.executeWithoutResult(status -> {
      jdbc.execute("""
          create temp table authority_fixture (
            actor uuid, sid uuid, binding uuid, original_operation uuid,
            current_session boolean default true, discoverable boolean default true,
            friendship boolean default false, consent boolean default false,
            block_actor boolean default false, block_peer boolean default false,
            open_permit boolean default false,
            state varchar default 'ACTIVE', metadata boolean default false,
            history boolean default false, requested_scope boolean default false,
            original_visible boolean default false, replay boolean default false,
            revision bigint default 1
          ) on commit drop
          """);
      jdbc.update("insert into authority_fixture(actor, sid, binding, original_operation) values (?, ?, ?, ?)",
          actor, session, grant.id(), operation);
      lockPair();

      assertEquals(ALLOWED, decide(DISCOVER));
      assertEquals(DENIED, decide(SEND_NEW)); // Search and PENDING create no eligibility.
      jdbc.update("update authority_fixture set friendship = true");
      assertEquals(DENIED, decide(OPEN));
      jdbc.update("update authority_fixture set open_permit = true");
      assertEquals(DENIED, decide(OPEN));
      jdbc.update("update authority_fixture set open_permit = false, metadata = true");
      assertEquals(DENIED, decide(OPEN));
      jdbc.update("update authority_fixture set open_permit = true, binding = null");
      assertEquals(ALLOWED, decide(OPEN));
      assertEquals(DENIED, decide(SEND_NEW));
      jdbc.update("update authority_fixture set binding = ?", grant.id());
      assertEquals(ALLOWED, decide(OPEN));
      assertEquals(ALLOWED, decide(SEND_NEW));
      assertEquals(DENIED, decide(HISTORY));
      jdbc.update("update authority_fixture set friendship = false, consent = true");
      assertEquals(ALLOWED, decide(SEND_NEW));
      jdbc.update("update authority_fixture set friendship = true, consent = false");
      assertEquals(ALLOWED, decide(SEND_NEW));
      for (String direction : List.of("block_actor", "block_peer")) {
        jdbc.update("update authority_fixture set " + direction + " = true");
        assertEquals(DENIED, decide(SEND_NEW));
        assertEquals(DENIED, decide(DISCOVER));
        jdbc.update("update authority_fixture set " + direction + " = false");
      }
      jdbc.update("update authority_fixture set binding = null");
      assertEquals(DENIED, decide(SEND_NEW));
      jdbc.update("""
          update authority_fixture set binding = ?, state = 'RETIRED', history = true,
            metadata = true, requested_scope = true, revision = 2
          """, grant.id());
      jdbc.update("update authority_fixture set block_peer = true");
      assertEquals(DENIED, decide(OPEN));
      jdbc.update("update authority_fixture set block_peer = false");
      assertEquals(ALLOWED, decide(OPEN));
      assertEquals(DENIED, decide(SEND_NEW));
      assertEquals(ALLOWED, decide(HISTORY));
      assertEquals(ALLOWED, decide(METADATA));
      assertEquals(DENIED, decide(ORIGINAL_OPERATION));
      assertEquals(DENIED, decide(RETIRED_REPLAY));
      jdbc.update("update authority_fixture set original_visible = true, replay = true");
      assertEquals(ALLOWED, decide(ORIGINAL_OPERATION));
      assertEquals(ALLOWED, decide(RETIRED_REPLAY));
      assertEquals(DENIED, authority.decide(actor, session,
          new Query(pair, ORIGINAL_OPERATION, grant, UUID.randomUUID())).verdict());
      assertEquals(DENIED, authority.decide(actor, session,
          new Query(pair, RETIRED_REPLAY, new GrantKey(grant.id(), 2), operation)).verdict());
      assertEquals(2L, authority.decide(actor, session, query(HISTORY)).policyRevision());
      assertEquals(DENIED, authority.decide(UUID.randomUUID(), session, query(HISTORY)).verdict());
      jdbc.update("update authority_fixture set current_session = false");
      assertEquals(DENIED, decide(HISTORY));
      jdbc.update("update authority_fixture set current_session = true");
      jdbc.execute("alter table authority_fixture rename column history to unavailable_history");
      assertEquals(UNAVAILABLE, decide(HISTORY));
      status.setRollbackOnly();
    });
  }

  private Query query(Purpose purpose) {
    return new Query(pair, purpose, purpose == OPEN ? null : grant, operation);
  }

  private Verdict decide(Purpose purpose) {
    return authority.decide(actor, session, query(purpose)).verdict();
  }

  private void lockPair() {
    // Fixture uses the current DIRECT advisory key, not a new production writer protocol.
    jdbc.query("select pg_advisory_xact_lock(?, hashtext(?))", rows -> {},
        0x4e584441, pair.low() + ":" + pair.high());
  }

  private Optional<Facts> read(UUID currentActor, Query query) {
    return jdbc.query("select * from authority_fixture where actor = ?", (row, index) -> {
      UUID binding = row.getObject("binding", UUID.class);
      boolean original = query.committedOperationId().equals(row.getObject("original_operation", UUID.class))
          && row.getBoolean("original_visible");
      return new Facts(new RelationshipPrivacy.CurrentPair(true, true,
          row.getBoolean("block_actor"), row.getBoolean("block_peer")),
          row.getBoolean("discoverable"), row.getBoolean("friendship"), row.getBoolean("consent"),
          binding == null ? null : new GrantKey(binding, 1),
          binding == null ? null : Lifecycle.valueOf(row.getString("state")),
          row.getBoolean("open_permit"), row.getBoolean("metadata"), row.getBoolean("history"),
          row.getBoolean("requested_scope"), original, row.getBoolean("replay"),
          row.getLong("revision"));
    }, currentActor).stream().findFirst();
  }
}
