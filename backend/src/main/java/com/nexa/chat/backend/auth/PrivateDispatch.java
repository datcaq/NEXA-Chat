package com.nexa.chat.backend.auth;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicit isolated provider. No network client, automatic poller or public registration. */
final class PrivateDispatch implements AccountVerificationProvider {
  private final SecretKeySpec key;
  private final SecureRandom random=new SecureRandom();
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  PrivateDispatch(JdbcTemplate db,TransactionTemplate tx,byte[] key){
    if(key.length!=32)throw new IllegalArgumentException();
    this.db=db;this.tx=tx;this.key=new SecretKeySpec(key,"AES");
  }
  private byte[] crypt(byte[] digest,byte[] data,boolean seal){
    try{
      byte[] nonce=seal?new byte[12]:Arrays.copyOf(data,12);
      if(seal)random.nextBytes(nonce);
      var aes=Cipher.getInstance("AES/GCM/NoPadding");
      aes.init(seal?Cipher.ENCRYPT_MODE:Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,nonce));
      aes.updateAAD(digest);
      if(!seal)return aes.doFinal(data,12,data.length-12);
      byte[] body=aes.doFinal(data);
      return java.nio.ByteBuffer.allocate(12+body.length).put(nonce).put(body).array();
    }catch(Exception error){throw new IllegalStateException("Verification unavailable");}
  }
  private byte[] target(String phone){
    try{
      var mac=Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key.getEncoded(),"HmacSHA256"));
      return mac.doFinal(("recovery-intake-v1:"+phone).getBytes(StandardCharsets.US_ASCII));
    }catch(java.security.GeneralSecurityException impossible){throw new IllegalStateException();}
  }

  // Distinct associated data from the existing 32-byte proof digest.
  private static byte[] intakeContext(byte[] tag){return Arrays.copyOf(tag,33);}

  boolean submit(String phone){
    if(!AccountChallenges.canonical(phone))throw new IllegalArgumentException();
    byte[] tag=target(phone);
    byte[] encrypted=crypt(intakeContext(tag),phone.getBytes(StandardCharsets.US_ASCII),true);
    return Boolean.TRUE.equals(tx.execute(status->{
      // Serialize capacity checks, not account lookups. Identical admission for unknown numbers.
      db.execute("select pg_advisory_xact_lock(1314411073,516)");
      cleanup();
      if(db.queryForObject("select count(*) from p2_recovery_intake",Integer.class)>=64)return false;
      db.update("insert into p2_recovery_intake(target,sealed) values(?,?) on conflict do nothing",tag,encrypted);
      return true;
    }));
  }

  private void cleanup(){
    db.update("""
        delete from p2_recovery_intake where target in (
          select target from p2_recovery_intake
          where received<=clock_timestamp()-case when sealed is null then interval '10 seconds'
              else interval '180 seconds' end for update skip locked)
        """);
  }

  boolean admitOne(AccountChallenges challenges){
    return Boolean.TRUE.equals(tx.execute(status->{
      cleanup();
      var rows=db.queryForList("""
          select target,sealed from p2_recovery_intake
          where sealed is not null and received between clock_timestamp()-interval '180 seconds' and clock_timestamp()
          order by received limit 1 for update skip locked
          """);
      if(rows.isEmpty())return false;
      var row=rows.getFirst();
      var tag=(byte[])row.get("target");
      String phone=new String(crypt(intakeContext(tag),(byte[])row.get("sealed"),false),StandardCharsets.US_ASCII);
      if(!java.security.MessageDigest.isEqual(tag,target(phone)))throw new IllegalStateException();
      challenges.request(null,phone,null);
      // Same transaction as the challenge and the encrypted private mailbox.
      db.update("update p2_recovery_intake set sealed=null where target=?",tag);
      return true;
    }));
  }

  public void enqueue(String phone,String purpose,String secret){
    if(!TransactionSynchronizationManager.isActualTransactionActive()||!AccountChallenges.canonical(phone)
        || !Set.of("RESET","PHONE").contains(purpose)||!secret.matches("[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException();
    var digest=AccountChallenges.digest(secret);
    byte[] sealed=crypt(digest,(phone+" "+purpose+" "+secret).getBytes(StandardCharsets.US_ASCII),true);
    db.update("""
      insert into p2_private_dispatch(digest,sealed) values (?,?)
      on conflict(digest) do update set sealed=excluded.sealed,attempts=0,available_at=clock_timestamp()
      """,digest,sealed);
  }
  boolean dispatchOne(AccountVerificationProvider mailbox){
    return Boolean.TRUE.equals(tx.execute(status->{
      var rows=db.queryForList("""
        select d.digest,d.sealed from p2_private_dispatch d join p2_account_challenge c using(digest)
        where available_at<=clock_timestamp() and attempts<5 and expires_at>clock_timestamp()
        order by available_at limit 1 for update of c,d skip locked
        """);
      if(rows.isEmpty())return false;
      var row=rows.getFirst();
      byte[] digest=(byte[])row.get("digest");
      String[] fields=new String(crypt(digest,(byte[])row.get("sealed"),false),StandardCharsets.US_ASCII).split(" ");
      try{mailbox.enqueue(fields[0],fields[1],fields[2]);}
      catch(RuntimeException outage){
        db.update("update p2_private_dispatch set attempts=attempts+1,available_at=clock_timestamp()+interval '10 seconds' where digest=?",digest);
        return false;
      }
      db.update("delete from p2_private_dispatch where digest=?",digest);
      return true;
    }));
  }
}
