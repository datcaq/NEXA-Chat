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
