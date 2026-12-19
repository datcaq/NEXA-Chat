package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.security.TransactionSessionFence;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.transaction.support.TransactionTemplate;

/** The existing account/session lock serializes issuance and consumption across nodes. */
public final class PasswordProof {
  private static final SecureRandom RANDOM = new SecureRandom();
  private final PasswordRotation rotation;

  public PasswordProof(JdbcTemplate db, TransactionTemplate tx, TransactionSessionFence fence) {
    rotation = new PasswordRotation(db, tx, fence);
  }

  public enum Status { INVALID, REJECTED, RETIRED, LIMITED, ISSUED, CHANGED }
  public record Outcome(Status status, String proof, Instant expiresAt) {
    Outcome(Status status) { this(status, null, null); }
    @Override public String toString() { return status.name(); }
  }

  static boolean valid(String value) {
    return value != null && !value.isBlank() && value.length() <= 72
        && StandardCharsets.UTF_8.newEncoder().canEncode(value)
        && value.getBytes(StandardCharsets.UTF_8).length <= 72;
  }

  private static byte[] digest(String input) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  public Outcome execute(UUID user, UUID session, BooleanSupplier live, boolean issue,
                         String password, String argument) {
    var db = rotation.db();
    return rotation.tx().execute(tx -> {
      var hashes = db.queryForList("""
          select password_hash from nexa_auth_candidate.accounts
          where user_id=? and enabled for update
          """, String.class, user);
      if (hashes.isEmpty() || !rotation.sessions().lockCurrentSession(user,session) || !live.getAsBoolean())
        return new Outcome(Status.RETIRED);
      if (!valid(password) || (issue ? !"PASSWORD_CHANGE".equals(argument)
          : argument == null || !argument.matches("pc1_[A-Za-z0-9_-]{43}"))) return new Outcome(Status.INVALID);
      if (!rotation.allowed(user)) return new Outcome(Status.LIMITED);
      String hash = hashes.getFirst();
      var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
      var verifier = new PasswordVerification(encoder, hash);
      if (issue) {
        if (verifier.verify(password,user,true,hash).isEmpty()) return new Outcome(Status.REJECTED);
        if (!live.getAsBoolean() || !rotation.sessions().lockCurrentSession(user, session))
          return new Outcome(Status.RETIRED);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = "pc1_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.update("delete from v4_reauth where actor=? and expires_at<=clock_timestamp()",user);
        var until = db.queryForObject("""
            insert into v4_reauth(digest,actor,session_id,purpose,credential,expires_at)
            values (?,?,?,'PASSWORD_CHANGE',?,clock_timestamp()+interval '300 seconds') returning expires_at
            """,java.sql.Timestamp.class,digest(token),user,session,digest(hash));
        return new Outcome(Status.ISSUED, token, until.toInstant());
      }
      byte[] key = digest(argument);
      String predicate = """
          digest=? and actor=? and session_id=? and purpose='PASSWORD_CHANGE'
          and credential=? and expires_at>clock_timestamp()
          """;
      if (db.queryForList("select 1 from v4_reauth where "+predicate+" for update",
          Integer.class,key,user,session,digest(hash)).isEmpty()) return new Outcome(Status.REJECTED);
      if (verifier.verify(password,user,true,hash).isPresent()) return new Outcome(Status.INVALID);
      String replacement = encoder.encode(password);
      if (!live.getAsBoolean()) return new Outcome(Status.RETIRED);
      if (db.update("delete from v4_reauth where "+predicate,key,user,session,digest(hash)) != 1)
        return new Outcome(Status.REJECTED);
      if (rotation.rotate(user,session,replacement) != PasswordRotation.Result.CHANGED) {
        tx.setRollbackOnly();
        return new Outcome(Status.RETIRED);
      }
      db.update("delete from v4_reauth where actor=?",user);
      return new Outcome(Status.CHANGED);
    });
  }
}
