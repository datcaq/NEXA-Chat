package com.nexa.chat.backend.messaging;

import java.util.*;
import java.time.Duration;
import org.springframework.security.core.Authentication;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

/** Private typed drafts only. Never allocate TEXT sequences or expose them to other actors. */
final class TypedDrafts {
  private final InboxHost host;
  TypedDrafts(InboxHost host) { this.host=host; }

  void location(Authentication auth,Target scope,UUID operation,String source) {
    LocationCandidate data=LocationCandidate.parse(source);
    save(auth,scope,operation,"LOCATION",data.fingerprint(),data,null,null);
  }

  VoiceCandidate.Metadata stage(Authentication auth,Target scope,UUID operation,String mime,byte[] data,
      String sha,VoiceCandidate.Policy policy,Duration ttl) {
    if(ttl.isNegative() || ttl.toMillis()<1 || data.length>policy.maxBytes()) throw INVALID_REQUEST.failure();
    var copy=data.clone();
    var facts=VoiceCandidate.verify(mime,copy,sha,policy);
    save(auth,scope,operation,"VOICE",facts.sha256(),null,copy,ttl);
    return facts;
  }

  private void save(Authentication auth,Target scope,UUID op,String kind,String digest,
                    LocationCandidate point,byte[] audio,Duration ttl) {
    host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      insert(actor,scope,op,kind,digest,point,audio,ttl);
      return true;
    });
  }

  void savePoint(UUID actor,Target scope,UUID op,String source) {
    var point=LocationCandidate.parse(source);
    insert(actor,scope,op,"LOCATION",point.fingerprint(),point,null,null);
  }

  private void insert(UUID actor,Target scope,UUID op,String kind,String digest,
      LocationCandidate point,byte[] audio,Duration ttl) {
      var db=host.storage();
      int count=db.update("""
          insert into candidate_typed_operation(actor,operation,conversation_id,lineage,visibility,kind,
            fingerprint,latitude,longitude,accuracy,content,expires_at)
          values(?,?,?,?,?,?,?,?,?,?,?,clock_timestamp()+cast(? as bigint)*interval '1 millisecond')
          on conflict(actor,operation) do nothing
          """,actor,op,scope.conversation(),scope.lineage(),scope.visibility(),kind,digest,
          point==null?null:point.latitude(),point==null?null:point.longitude(),
          point==null?null:point.accuracyMeters(),audio,ttl==null?null:ttl.toMillis());
      if(count==0 && db.queryForList("""
          select operation from candidate_typed_operation where actor=? and operation=? and conversation_id=?
          and lineage=? and visibility=? and kind=? and fingerprint=? and (expires_at is null or expires_at>clock_timestamp())
          for update
          """,UUID.class,actor,op,scope.conversation(),scope.lineage(),scope.visibility(),kind,digest).isEmpty())
        throw new ReplyCandidate.Changed();
  }

  byte[] playback(Authentication auth,Target scope,UUID op) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->
        host.storage().queryForList("""
            select content from candidate_typed_operation where actor=? and operation=? and conversation_id=?
            and lineage=? and visibility=? and kind='VOICE' and expires_at>clock_timestamp()
            and encode(sha256(content),'hex')=fingerprint for share
            """,byte[].class,actor,op,scope.conversation(),scope.lineage(),scope.visibility())
            .stream().findFirst().orElseThrow(NOT_FOUND::failure));
  }

  boolean cancel(Authentication auth,Target scope,UUID op) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->
        host.storage().update("""
            delete from candidate_typed_operation where actor=? and operation=? and conversation_id=?
            and lineage=? and visibility=? and expires_at is distinct from 'infinity'::timestamptz
            """,actor,op,scope.conversation(),scope.lineage(),scope.visibility())==1);
  }

  int expire() {
    return host.storage().update("delete from candidate_typed_operation where expires_at<=clock_timestamp()");
  }
}
