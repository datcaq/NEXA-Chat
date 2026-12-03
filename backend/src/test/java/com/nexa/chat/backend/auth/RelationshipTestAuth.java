package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.security.TransactionSessionFence;
import java.time.Clock;
import java.time.Instant;
import javax.sql.DataSource;
import org.springframework.transaction.PlatformTransactionManager;

/** Exercises the production Auth row fence and revocation against disposable candidate tables. */
public final class RelationshipTestAuth {
  private final PostgresAuthStore store;

  public RelationshipTestAuth(DataSource source, PlatformTransactionManager manager) {
    store = new PostgresAuthStore(source, manager, Clock.systemUTC());
  }

  public TransactionSessionFence fence() {
    return store::lockCurrentSession;
  }

  public boolean revoke(String hash) {
    return store.revoke(hash, Instant.now());
  }
}
