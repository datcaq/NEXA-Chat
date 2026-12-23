package com.nexa.chat.backend.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** PostgreSQL adapter for the isolated Auth schema candidate. */
final class PostgresAuthStore implements AuthRestService.Store, AccountPasswordCheck.AccountLookup,
    SessionLifecycle.Persistence {
  private static final String SESSION_STATE = """
      SELECT s.id, s.user_id, s.absolute_expires_at, s.revoked_at, a.enabled
      FROM nexa_auth_candidate.sessions s
      JOIN nexa_auth_candidate.accounts a ON a.user_id = s.user_id WHERE s.id = ?
      """;
  private static final RowMapper<SessionLifecycle.SessionState> SESSION = (rs, row) ->
      new SessionLifecycle.SessionState(rs.getObject("user_id", UUID.class),
          rs.getObject("id", UUID.class),
          rs.getObject("absolute_expires_at", OffsetDateTime.class).toInstant(),
          rs.getBoolean("enabled"), rs.getObject("revoked_at") != null);
  @org.springframework.beans.factory.annotation.Value("${nexa.user-api.enabled:false}")
  private boolean userApi;
  private final DataSource dataSource;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate writes;
  private final SessionLifecycle lifecycle;

  PostgresAuthStore(DataSource dataSource, PlatformTransactionManager transactionManager, Clock clock) {
    this.dataSource = dataSource;
    jdbc = new JdbcTemplate(dataSource);
    writes = new TransactionTemplate(transactionManager);
    writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    lifecycle = new SessionLifecycle(this, clock);
  }

  SessionLifecycle authority() { return lifecycle; }

  boolean lockCurrentSession(UUID user, UUID session) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || !TransactionSynchronizationManager.hasResource(dataSource)
        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
      throw new IllegalStateException("Session fence requires a writable transaction on the shared DataSource");
    }
    // Same account/session row locks as refresh and logout, held until the caller commits.
    // Validate ownership before locking so mismatched claims cannot lock another account's rows.
    // Match refresh and password rotation. A joined FOR UPDATE alone may lock the session
    // first while rotation owns the account and is revoking all of its sessions.
    return first("""
        with owner_lock as materialized (
          select user_id from nexa_auth_candidate.accounts
          where user_id=? and user_id=(select user_id from nexa_auth_candidate.sessions where id=?)
          for update
        )
        """ + SESSION_STATE + " AND s.user_id=(select user_id from owner_lock) FOR UPDATE OF s, a",
        SESSION, user, session, session)
        .isPresent() && lifecycle.isCurrent(user, session);
  }


  @Override
  public Optional<AccountPasswordCheck.Account> findByCanonicalPhone(String phone) {
    return first("""
        SELECT user_id, enabled, password_hash FROM nexa_auth_candidate.accounts WHERE phone_e164 = ?
        """, (rs, row) -> new AccountPasswordCheck.Account(rs.getObject("user_id", UUID.class),
        rs.getBoolean("enabled"), rs.getString("password_hash")), phone);
  }

  @Override
  public Optional<AuthRestController.Profile> profile(UUID user) {
    if (userApi) {
      return first("""
          SELECT a.user_id, a.display_name, a.bio, a.profile_complete, a.profile_version,
                 v.avatar_id,v.content_type,v.width,v.height,v.revision,v.updated_at
          FROM nexa_auth_candidate.accounts a LEFT JOIN nexa_auth_candidate.private_avatars v USING(user_id)
          WHERE a.user_id=? AND a.enabled
          """, (rs, row) -> {
        UUID avatar = rs.getObject("avatar_id", UUID.class);
        return new AuthRestController.Profile(user, rs.getString("display_name"), rs.getString("bio"),
            avatar == null ? null : "/api/v1/users/me/avatar", rs.getBoolean("profile_complete"),
            rs.getLong("profile_version"), avatar == null ? null : new AuthRestController.Avatar(avatar,
            rs.getString("content_type"), rs.getInt("width"), rs.getInt("height"),
            rs.getLong("revision"), rs.getTimestamp("updated_at").toInstant()));
      }, user);
    }
    return first("""
        SELECT * FROM nexa_auth_candidate.accounts WHERE user_id = ? AND enabled
        """, (rs, row) -> new AuthRestController.Profile(rs.getObject("user_id", UUID.class),
        rs.getString("display_name"), rs.getString("bio"), rs.getString("avatar_url"),
        rs.getBoolean("profile_complete"), rs.getLong("profile_version")), user);
  }

  @Override
  public Optional<AuthRestService.Opened> open(UUID user, String hash, Instant now, Instant expiry) {
    return openVerified(user,hash,now,expiry,() -> true);
  }

  Optional<AuthRestService.Opened> openVerified(UUID user, String hash, Instant now, Instant expiry,
      java.util.function.BooleanSupplier stillValid) {
    return writes.execute(status -> {
      Optional<Boolean> complete = first("""
          SELECT profile_complete FROM nexa_auth_candidate.accounts
          WHERE user_id = ? AND enabled FOR UPDATE
          """, (rs, row) -> rs.getBoolean(1), user);
      if (complete.isEmpty() || !stillValid.getAsBoolean()) return Optional.empty();
      UUID session = UUID.randomUUID();
      jdbc.update("""
          INSERT INTO nexa_auth_candidate.sessions(id, user_id, created_at, absolute_expires_at)
          VALUES (?, ?, ?, ?)
          """, session, user, timestamp(now), timestamp(expiry));
      insertHash(hash, session, 0);
      return Optional.of(new AuthRestService.Opened(session, complete.get(), timestamp(expiry).toInstant()));
    });
  }

  @Override
  public Optional<AuthRestService.Rotated> rotate(String previous, String replacement, Instant now) {
    return lifecycle.rotate(previous, replacement, now);
  }

  @Override
  public boolean revoke(String hash, Instant now) {
    return lifecycle.revoke(hash, now);
  }

  @Override
  public Optional<SessionLifecycle.SessionState> findSession(UUID session) {
    return first(SESSION_STATE, SESSION, session);
  }

  @Override
  public <T> Optional<T> withLockedCredential(String hash, SessionLifecycle.LockedWork<T> work) {
    return writes.execute(status -> {
      Optional<UUID> found = first("""
          SELECT session_id FROM nexa_auth_candidate.refresh_credentials WHERE token_hash = ?
          """, (rs, row) -> rs.getObject(1, UUID.class), hash);
      if (found.isEmpty()) return Optional.empty();
      UUID session = found.get();
      // Every generation locks the same session and account. Re-read the token after that lock.
      Optional<SessionLifecycle.SessionState> state =
          first("""
              with owner_lock as materialized (
                select user_id from nexa_auth_candidate.accounts
                where user_id=(select user_id from nexa_auth_candidate.sessions where id=?) for update
              )
              """ + SESSION_STATE + " AND s.user_id=(select user_id from owner_lock) FOR UPDATE OF s, a",
              SESSION, session, session);
      if (state.isEmpty()) return Optional.empty();
      return first("""
          SELECT generation, consumed_at FROM nexa_auth_candidate.refresh_credentials
          WHERE token_hash = ? AND session_id = ?
          """, (rs, row) -> new SessionLifecycle.Credential(
          state.get(), rs.getLong(1), rs.getObject(2) != null), hash, session)
          .map(credential -> work.apply(credential, mutation(session, hash)));
    });
  }

  private SessionLifecycle.Mutation mutation(UUID session, String previous) {
    return new SessionLifecycle.Mutation() {
      @Override
      public void consumeAndReplace(String replacement, long generation, Instant now) {
        int updated = jdbc.update("""
            UPDATE nexa_auth_candidate.refresh_credentials SET consumed_at = ?
            WHERE token_hash = ? AND session_id = ? AND consumed_at IS NULL
            """, timestamp(now), previous, session);
        if (updated != 1) throw new IllegalStateException("Refresh generation changed under lock");
        insertHash(replacement, session, generation);
      }

      @Override
      public void revokeFamilyAndSession(Instant now) {
        jdbc.update("UPDATE nexa_auth_candidate.sessions SET revoked_at = ? WHERE id = ?",
            timestamp(now), session);
      }
    };
  }

  private void insertHash(String hash, UUID session, long generation) {
    jdbc.update("""
        INSERT INTO nexa_auth_candidate.refresh_credentials(token_hash, session_id, generation)
        VALUES (?, ?, ?)
        """, hash, session, generation);
  }

  private <T> Optional<T> first(String sql, RowMapper<T> mapper, Object... args) {
    return jdbc.query(sql, mapper, args).stream().findFirst();
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
  }
}
