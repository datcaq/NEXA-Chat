package com.nexa.chat.backend.messaging;

import java.io.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.support.TransactionTemplate;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

final class TransferBudget {
  private final InboxHost host;
  private final TransactionTemplate tx;

  TransferBudget(InboxHost host,TransactionTemplate tx,String limits) {
    this.host=host;
    this.tx=tx;
    var n=Arrays.stream(limits.split(",")).map(Long::valueOf).toList();
    if(n.size()!=7) throw new IllegalArgumentException("Storage limits");
    tx.executeWithoutResult(status->{
      host.storage().update("insert into premium_storage_policy values(true,?,?,?,?,?,?,?) on conflict do nothing",n.toArray());
      if(!Boolean.TRUE.equals(host.storage().queryForObject("""
          select (staged,stored,max_file,active,pending,capacity,reserve)=(?,?,?,?,?,?,?)
          from premium_storage_policy where singleton
          """,Boolean.class,n.toArray()))) throw new IllegalStateException("Inconsistent storage policy");
    });
  }

  interface Upload<T> { T process(InputStream in) throws IOException; }

  <T> T transfer(Authentication auth,RecipientProgress.Target scope,long length,InputStream in,Upload<T> upload)
      throws IOException {
    if(length<=0) throw INVALID_REQUEST.failure();
    UUID lease=UUID.randomUUID();
    host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      var db=host.storage();
      db.queryForObject("select singleton from premium_storage_policy for update",Boolean.class);
      int inserted=db.update("""
          with live as (select * from premium_upload_lease where deadline>clock_timestamp()),
          usage as (select actor,bytes,pending from premium_object_usage union all select actor,bytes,true from live)
          insert into premium_upload_lease
          select ?,?,?,clock_timestamp()+interval '120 seconds' from premium_storage_policy
          where ?<=max_file and (select count(*) from live where actor=?)<active
          and (select coalesce(sum(bytes),0) from usage where actor=? and pending)+?<=staged
          and (select count(*) from usage where actor=? and pending)<pending
          and (select coalesce(sum(bytes),0) from usage)+?<=capacity-reserve
          """,lease,actor,length,length,actor,actor,length,actor,length);
      if(inserted!=1) throw new Exhausted();
      return true;
    });
    try {
      return upload.process(new FilterInputStream(in) {
        int remaining;
        private void check(){
          if(remaining>0) return;
          host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
            if(host.storage().update("update premium_upload_lease set deadline=clock_timestamp()+interval '120 seconds' where id=? and actor=? and deadline>clock_timestamp()",lease,actor)!=1)
              throw new Exhausted();
            return true;
          });
          remaining=65536;
        }
        public int read() throws IOException {check(); remaining--;return in.read();}
        public int read(byte[] b,int off,int len) throws IOException {
          check();
          int n=in.read(b,off,Math.min(remaining,len));
          if(n>0) remaining-=n;
          return n;
        }
      });
    } finally {
      host.storage().update("delete from premium_upload_lease where id=?",lease);
    }
  }

  static final class Exhausted extends RuntimeException {}

  void sweep(){
    tx.executeWithoutResult(status->{
      var db=host.storage();
      if(!Boolean.TRUE.equals(db.queryForObject("select pg_try_advisory_xact_lock(742912301)",Boolean.class))) return;
      for(String target:List.of("premium_upload_lease where deadline<clock_timestamp()",
          "candidate_group_upload where message_id is null and expires_at<=clock_timestamp()",
          "candidate_typed_operation where kind='VOICE' and expires_at<=clock_timestamp()")) {
        var table=target.split(" ")[0];
        db.update("delete from "+table+" where ctid in (select ctid from "+target+" limit 100 for update skip locked)");
      }
    });
  }
}
