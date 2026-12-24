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
  private final java.time.Clock clock;

  AccountChallenges(JdbcTemplate db, TransactionTemplate tx, TransactionSessionFence fence,
                    AccountVerificationProvider provider, int lifetime) {
    this(db,tx,fence,provider,lifetime,java.time.Clock.systemUTC());
  }

  AccountChallenges(JdbcTemplate db, TransactionTemplate tx, TransactionSessionFence fence,
                    AccountVerificationProvider provider, int lifetime, java.time.Clock clock) {
    this.clock=clock;
    if (lifetime < 1 || lifetime > 300) throw new IllegalArgumentException();
    this.db=db;
    this.rotation=new PasswordRotation(db,tx,fence);
    this.provider=Objects.requireNonNull(provider);
    this.lifetime=lifetime;
  }

  static boolean canonical(String phone) {
    return phone != null && phone.matches("[+][1-9][0-9]{1,14}");
  }

  static byte[] digest(String value) {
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
      boolean stored=db.update("""
        insert into p2_account_challenge as c(digest,actor,purpose,session_id,binding,expires_at)
        values(?,?,?,?,?,clock_timestamp()+?*interval '1 second')
        on conflict(actor,purpose) do update set digest=excluded.digest,session_id=excluded.session_id,
          created_at=excluded.created_at,binding=excluded.binding,expires_at=excluded.expires_at
        where c.expires_at<=clock_timestamp()
        """,digest(secret),actor,purpose,reset?null:user.sessionId(),account.bind(phone),lifetime)==1;
      if(stored && provider instanceof PrivateDispatch)provider.enqueue(phone,purpose,secret);
      return stored;
    }));
    if(issued && !(provider instanceof PrivateDispatch)) {
      try { provider.enqueue(phone,purpose,secret); }
      catch(RuntimeException unavailable) {
        // Invalidate only this dispatch, never a later challenge.
        db.update("delete from p2_account_challenge where digest=?",digest(secret));
        throw new IllegalStateException("Verification unavailable");
      }
    }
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
      db.update("update p2_identity_codes set retired_at=clock_timestamp() where issuer=? and retired_at is null",id);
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

  boolean beginGrace(VerifiedCaller user,String password,UUID operation,boolean confirmed) {
    if(!confirmed || operation==null) return false;
    UUID id=user.userId();
    return Boolean.TRUE.equals(rotation.tx().execute(status->{
      if(!authorized(locked(id),user,password)) return false;
      if(Boolean.TRUE.equals(db.queryForObject("""
          select exists(select from conversation_members where user_id=? and role='OWNER' and status='ACTIVE')
          """,Boolean.class,id))) return false;
      if(!current(user)) return false;
      if(db.update("""
          insert into p2_account_grace(actor,operation,state,started_at,due_at)
          select ?,?,'PENDING',t,t+interval '720 hours' from (select ?::timestamptz t) q
          on conflict(actor) do nothing
          """,id,operation,java.sql.Timestamp.from(clock.instant()))!=1) return false;
      db.update("update nexa_auth_candidate.accounts set enabled=false where user_id=?",id);
      db.update("update nexa_auth_candidate.sessions set revoked_at=clock_timestamp() where user_id=? and revoked_at is null",id);
      db.update("update nexa_relationship_candidate.account_eligibility set eligible=false, revision=revision+1 where user_id=?",id);
      db.update("update p2_identity_codes set retired_at=clock_timestamp() where issuer=? and retired_at is null",id);
      db.update("delete from p2_account_challenge where actor=?",id);
      db.update("delete from v4_reauth where actor=?",id);
      db.update("update p2_message_requests set retired=true where (sender=? or recipient=?) and not retired",id,id);
      db.update("""
          update group_invitations set status='CANCELLED',responded_at=clock_timestamp()
          where status='PENDING' and (inviter_user_id=? or invitee_user_id=?)
          """,id,id);
      return true;
    }));
  }

  // Private reauthentication only. Re-provisioning authority is a separate operation.
  boolean cancelByPhone(String phone,UUID operation,String password) {
    if(!canonical(phone)||operation==null||!PasswordProof.valid(password))return false;
    return Boolean.TRUE.equals(rotation.tx().execute(status->{
      var owner=db.queryForList("""
          select a.user_id from nexa_auth_candidate.accounts a join p2_account_grace g on g.actor=a.user_id
          where not a.enabled and a.phone_e164=? and g.operation=? and g.state='PENDING'
          for update of a
          """,UUID.class,phone,operation);
      return owner.size()==1 && cancelGrace(owner.getFirst(),operation,password);
    }));
  }

  boolean cancelGrace(UUID actor,UUID operation,String password) {
    if(!PasswordProof.valid(password)) return false;
    return Boolean.TRUE.equals(rotation.tx().execute(status->{
      var hash=db.queryForList("""
          select password_hash from nexa_auth_candidate.accounts where user_id=? and not enabled for update
          """,String.class,actor);
      if(hash.isEmpty() || !rotation.allowed(actor) ||
          !PasswordEncoderFactories.createDelegatingPasswordEncoder().matches(password,hash.getFirst())) return false;
      return db.update("""
          update p2_account_grace set state='CANCELLED' where actor=? and operation=? and state='PENDING'
          and started_at<=? and due_at>?
          """,actor,operation,java.sql.Timestamp.from(clock.instant()),java.sql.Timestamp.from(clock.instant()))==1;
    }));
  }

  // One bounded worker batch. Only terminal status changes. No PII or history erasure.
  int finalizeDue() {
    return db.update("""
        update p2_account_grace set state='FINALIZED' where state='PENDING' and actor in
        (select actor from p2_account_grace where state='PENDING' and due_at<=?
          order by due_at,actor limit 100 for update skip locked)
        """,java.sql.Timestamp.from(clock.instant()));
  }
}
