package com.nexa.chat.backend.auth;

import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.transaction.support.TransactionTemplate;

final class AccountChallenges {
  private static final SecureRandom RANDOM = new SecureRandom();
  private final JdbcTemplate db;
  private final PasswordRotation rotation;
  private final AccountVerificationProvider provider;
  private final int lifetime;

  AccountChallenges(JdbcTemplate db, TransactionTemplate tx, TransactionSessionFence fence,
                    AccountVerificationProvider provider, int lifetime) {
    if (lifetime < 1 || lifetime > 300) throw new IllegalArgumentException();
    this.db=db;
    this.rotation=new PasswordRotation(db,tx,fence);
    this.provider=Objects.requireNonNull(provider);
    this.lifetime=lifetime;
  }

  static boolean canonical(String phone) {
    return phone != null && phone.matches("[+][1-9][0-9]{1,14}");
  }

  private static byte[] digest(String value) {
    try { return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)); }
    catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }

  private record Account(UUID id,String hash,String phone) {
    @Override public String toString(){return "Account[redacted]";}
    byte[] bind(String target){return digest(hash+"|"+phone+"|"+target);}
  }

  private Account locked(UUID actor) {
    return db.query("""
        select user_id,password_hash,phone_e164 from nexa_auth_candidate.accounts
        where user_id=? and enabled for update
        """,(rs,n)->new Account(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3)),actor)
        .stream().findFirst().orElse(null);
  }

  private boolean current(VerifiedCaller user) {
    return rotation.sessions().lockCurrentSession(user.userId(),user.sessionId()) && user.withinTokenLifetime();
  }

  private boolean authorized(Account account,VerifiedCaller user,String password) {
    if(account==null || !current(user) || !PasswordProof.valid(password) || !rotation.allowed(account.id())) return false;
    var encoder=PasswordEncoderFactories.createDelegatingPasswordEncoder();
    return new PasswordVerification(encoder,account.hash()).verify(password,account.id(),true,account.hash()).isPresent()
        && current(user);
  }

  boolean request(VerifiedCaller user,String phone,String password) {
    if(!canonical(phone)) return false;
    boolean reset=user==null;
    String purpose=reset?"RESET":"PHONE";
    byte[] bytes=new byte[32];
    RANDOM.nextBytes(bytes);
    String secret=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    boolean issued=Boolean.TRUE.equals(rotation.tx().execute(status->{
      UUID actor=reset ? db.queryForList("select user_id from nexa_auth_candidate.accounts where phone_e164=? and enabled",
          UUID.class,phone).stream().findFirst().orElse(null) : user.userId();
      if(actor==null) return false;
      Account account=locked(actor);
      if(reset){
        if(account==null || !phone.equals(account.phone())) return false;
      } else if(!authorized(account,user,password) || phone.equals(account.phone())) return false;
      return db.update("""
        insert into p2_account_challenge as c(digest,actor,purpose,session_id,binding,expires_at)
        values(?,?,?,?,?,clock_timestamp()+?*interval '1 second')
        on conflict(actor,purpose) do update set digest=excluded.digest,session_id=excluded.session_id,
          created_at=excluded.created_at,binding=excluded.binding,expires_at=excluded.expires_at
        where c.expires_at<=clock_timestamp()
        """,digest(secret),actor,purpose,reset?null:user.sessionId(),account.bind(phone),lifetime)==1;
    }));
    if(issued) provider.enqueue(phone,purpose,secret);
    return issued;
  }

  boolean consume(VerifiedCaller user,String secret,String input) {
    boolean reset=user==null;
    if(secret==null || !secret.matches("[A-Za-z0-9_-]{43}")
        || !(reset?PasswordProof.valid(input):canonical(input))) return false;
    byte[] key=digest(secret);
    return Boolean.TRUE.equals(rotation.tx().execute(status->{
      UUID id=reset?db.queryForList("select actor from p2_account_challenge where digest=? and purpose='RESET'",
          UUID.class,key).stream().findFirst().orElse(null):user.userId();
      if(id==null) return false;
      var account=locked(id);
      if(account==null || (!reset && !current(user))) return false;
      var encoder=PasswordEncoderFactories.createDelegatingPasswordEncoder();
      if(reset && encoder.matches(input,account.hash())) return false;
      String replacement=reset?encoder.encode(input):input;
      int used=db.update("""
        delete from p2_account_challenge where digest=? and actor=? and purpose=?
        and session_id is not distinct from ? and binding=? and created_at<=clock_timestamp()
        and expires_at>greatest(transaction_timestamp(),statement_timestamp(),clock_timestamp())
        """,key,id,reset?"RESET":"PHONE",reset?null:user.sessionId(),account.bind(reset?account.phone():input));
      if(used!=1) return false;
      db.update(reset?"update nexa_auth_candidate.accounts set password_hash=? where user_id=?":
          "update nexa_auth_candidate.accounts set phone_e164=? where user_id=?",replacement,id);
      db.update("delete from p2_account_challenge where actor=?",id);
      db.update("delete from v4_reauth where actor=?",id);
      db.update("update nexa_auth_candidate.sessions set revoked_at=clock_timestamp() where user_id=? and revoked_at is null",id);
      return true;
    }));
  }

  // Intent only. No asynchronous deletion worker, no destructive effects.
  boolean recordIntent(VerifiedCaller user,String password,UUID operation,boolean confirmed) {
    if(!confirmed || operation==null) return false;
    return Boolean.TRUE.equals(rotation.tx().execute(status->{
      if(!authorized(locked(user.userId()),user,password)) return false;
      db.update("insert into p2_deletion_intent(actor,operation) values(?,?) on conflict(actor) do nothing",
          user.userId(),operation);
      return operation.equals(db.queryForObject("select operation from p2_deletion_intent where actor=?",
          UUID.class,user.userId()));
    }));
  }
}
