package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.transaction.support.TransactionTemplate;

/** Caller holds the account lock through proof consumption and retirement. */
record PasswordRotation(JdbcTemplate db, TransactionTemplate tx, TransactionSessionFence sessions) {
  enum Result { DENIED, LIMITED, CHANGED }

  Result change(UUID user, UUID session, String current, String replacement) {
    return tx.execute(status -> {
      var hashes = db.queryForList("""
          select password_hash from nexa_auth_candidate.accounts
          where user_id=? and enabled for update
          """, String.class, user);
      if (hashes.isEmpty() || !sessions.lockCurrentSession(user,session)) return Result.DENIED;
      if (!allowed(user)) return Result.LIMITED;
      var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
      if (replacement == null || replacement.isBlank() || replacement.equals(current)
          || replacement.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
          || new PasswordVerification(encoder, hashes.getFirst())
              .verify(current,user,true,hashes.getFirst()).isEmpty()) return Result.DENIED;
      return rotate(user, session, encoder.encode(replacement));
    });
  }

  boolean allowed(UUID user) {
      int count = db.update("""
          insert into v4_password_attempts as t (actor) values (?)
          on conflict(actor) do update set
            attempts=case when t.until_at<=clock_timestamp() then 1 else t.attempts+1 end,
            until_at=case when t.until_at<=clock_timestamp() then excluded.until_at else t.until_at end
          where t.attempts<5 or t.until_at<=clock_timestamp()
          """,user);
      return count != 0;
  }

  Result rotate(UUID user, UUID session, String hash) {
      if (!sessions.lockCurrentSession(user,session)) return Result.DENIED;
      db.update("update nexa_auth_candidate.accounts set password_hash=? where user_id=?",hash,user);
      db.update("""
          update nexa_auth_candidate.sessions set revoked_at=clock_timestamp()
          where user_id=? and revoked_at is null
          """,user);
      return Result.CHANGED;
  }
}
