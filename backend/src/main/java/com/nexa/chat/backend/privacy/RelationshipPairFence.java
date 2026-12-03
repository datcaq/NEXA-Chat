package com.nexa.chat.backend.privacy;

import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import java.util.Collection;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Participates in the existing DIRECT pair advisory lock from DirectMessageStore. */
final class RelationshipPairFence {
  private static final int DIRECT_AUTHORITY_LOCK = 0x4e584441;
  private static final int DIRECT_CLIENT_KEY_LOCK = 0x4e58444b;
  private final JdbcTemplate jdbc;
  private final DataSource source;

  RelationshipPairFence(JdbcTemplate jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc);
    this.source = Objects.requireNonNull(jdbc.getDataSource());
  }

  void lock(Collection<AccountPair> pairs) {
    requireTransaction(source);
    var keys = new TreeSet<Integer>();
    for (AccountPair pair : pairs) {
      keys.add(jdbc.queryForObject(
          "select hashtext(?)", Integer.class, pair.low() + ":" + pair.high()));
    }
    for (int key : keys) {
      jdbc.query("select pg_advisory_xact_lock(?, ?)", rows -> {}, DIRECT_AUTHORITY_LOCK, key);
    }
  }

  void lockClientKey(UUID sender, UUID clientKey) {
    requireTransaction(source);
    jdbc.query("select pg_advisory_xact_lock(?, hashtext(?))", rows -> {},
        DIRECT_CLIENT_KEY_LOCK, sender + ":" + clientKey);
  }

  static void requireTransaction(DataSource source) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
        || !TransactionSynchronizationManager.hasResource(source)) {
      throw new IllegalStateException("Relationship candidate requires the shared writable transaction");
    }
  }
}
