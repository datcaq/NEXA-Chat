package com.nexa.chat.backend.messaging;

import java.io.*;
import java.util.*;
import java.time.Duration;
import java.security.MessageDigest;
import org.springframework.security.core.Authentication;
import com.nexa.chat.backend.media.LocalMediaStaging;
import com.nexa.chat.backend.groups.*;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;

/** Internal captioned GROUP messages only. No public download or attachment capability. */
final class GroupMediaCandidate {
  private final InboxHost host;
  private final LocalMediaStaging staging;
  private final GroupCandidateOperations groups;

  GroupMediaCandidate(InboxHost host,LocalMediaStaging staging,GroupCandidateOperations groups) {
    this.host=host;
    this.staging=staging;
    this.groups=groups;
  }

  private <T> T authorized(Authentication auth,Target target,java.util.function.BiFunction<UUID,InboxProjection.Row,T> work) {
    return host.withScope(auth,target.conversation(),target.lineage(),target.visibility(),(actor,row)->{
      if (!row.type().equals("GROUP")) throw NOT_FOUND.failure();
      return work.apply(actor,row);
    });
  }

  UUID upload(Authentication auth,Target target,String mime,String sha,InputStream stream,Duration ttl) throws IOException {
    return upload(auth,target,UUID.randomUUID(),mime,sha,stream,ttl);
  }

  void cancel(Authentication auth,Target target,UUID op) {
    authorized(auth,target,(actor,row)->{
      var db=host.storage();
      Object[] key={actor,op,target.conversation(),target.lineage(),target.visibility()};
      String where=" where actor=? and operation=? and conversation_id=? and period=? and visibility=?";
      if(!db.queryForList("select actor from premium_cancelled_upload"+where,UUID.class,key).isEmpty()) return true;
      var linked=db.queryForList("select message_id is not null from candidate_group_upload"+where+" for update",Boolean.class,key);
      if(linked.isEmpty()) throw NOT_FOUND.failure();
      if(linked.getFirst()) throw new ReplyCandidate.Changed();
      db.update("insert into premium_cancelled_upload values(?,?,?,?,?)",key);
      if(db.update("delete from candidate_group_upload"+where+" and message_id is null",key)!=1) throw NOT_FOUND.failure();
      return true;
    });
  }

  UUID upload(Authentication auth,Target target,UUID op,String mime,String sha,InputStream stream,Duration ttl) throws IOException {
    if (ttl.isNegative() || ttl.isZero()) throw INVALID_REQUEST.failure();
    authorized(auth,target,(actor,row)->true);
    try (var staged=staging.stageVerified(mime,sha,stream); var in=staged.open()) {
      var metadata=staged.metadata();
      var content=in.readAllBytes();
      return authorized(auth,target,(actor,row)->{
        if(!host.storage().queryForList("select actor from premium_cancelled_upload where actor=? and operation=?",UUID.class,actor,op).isEmpty())
          throw new ReplyCandidate.Changed();
        host.storage().update("""
            insert into candidate_group_upload(operation,id,conversation_id,actor,period,visibility,media_type,checksum,content,expires_at)
            values(?,?,?,?,?,?,?,?,?,clock_timestamp()+? * interval '1 millisecond')
            on conflict(actor,operation) do nothing
            """,op,metadata.id(),target.conversation(),actor,target.lineage(),target.visibility(),
            metadata.contentType(),metadata.sha256(),content,ttl.toMillis());
        return host.storage().queryForList("select id from candidate_group_upload where actor=? and operation=? and conversation_id=? and period=? and visibility=? and checksum=? and media_type=? and (message_id is not null or expires_at>clock_timestamp()) for share",
            UUID.class,actor,op,target.conversation(),target.lineage(),target.visibility(),metadata.sha256(),metadata.contentType())
            .stream().findFirst().orElseThrow(ReplyCandidate.Changed::new);
      });
    }
  }

  UUID settle(Authentication auth,Target target,UUID key,String caption,List<UUID> uploads) {
    var ordered=List.copyOf(uploads);
    if (ordered.isEmpty() || ordered.size()>8 || new HashSet<>(ordered).size()!=ordered.size()) throw INVALID_REQUEST.failure();
    var caller=DirectVerifiedPrincipal.from(auth).ownerCaller();
    var db=host.storage();
    boolean hasCaption=caption!=null && !caption.isEmpty();
    return CandidateGroupSend.apply(groups,caller,target.conversation(),target.lineage(),key,hasCaption?caption:"[Attachment]",result->{
      if (result.membership().visibilityRevision()!=target.visibility()) throw MEMBERSHIP_CHANGED.failure();
      UUID id=result.message().messageId();
      if (!result.created()) {
        var linked=db.queryForList("select id from candidate_group_upload where message_id=? order by ordinal",UUID.class,id);
        if (!linked.equals(ordered) || !Boolean.valueOf(hasCaption).equals(db.queryForObject(
            "select caption_present from candidate_group_upload where message_id=? and ordinal=0",
            Boolean.class,id))) throw new ReplyCandidate.Changed();
        return;
      }
      for (int i=0;i<ordered.size();i++) {
        int changed;
        try {
          changed=db.update("""
            update candidate_group_upload set message_id=?,ordinal=?,caption_present=? where id=? and actor=? and conversation_id=?
            and period=? and visibility=? and message_id is null and expires_at>clock_timestamp()
            and encode(sha256(content),'hex')=checksum
            """,id,i,hasCaption,ordered.get(i),caller.userId(),target.conversation(),target.lineage(),target.visibility());
        } catch(org.springframework.dao.DataAccessException failure) {
          if (failure.getMostSpecificCause() instanceof java.sql.SQLException sql && "P4201".equals(sql.getSQLState()))
            throw new TransferBudget.Exhausted();
          throw failure;
        }
        if (changed!=1) throw NOT_FOUND.failure();
      }
    }).message().messageId();
  }

  record FileInfo(UUID id,String mime,long length,String sha) {
    Map<String,Object> projection() {
      return Map.of("attachmentId",id,"mimeType",mime,"sizeBytes",length,"checksum",sha);
    }
  }

  List<FileInfo> projection(Authentication auth,Target target,UUID message) {
    return authorized(auth,target,(actor,row)->new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(host.storage())
        .query("with visible as ("+RecipientProgress.visible(row)+") "+"""
            select u.id,u.media_type,octet_length(u.content),u.checksum from candidate_group_upload u
            join visible v on v.id=u.message_id where v.id=:message and u.conversation_id=:conversation
            order by u.ordinal
            """,RecipientProgress.params(actor,row).addValue("message",message),
            (rs,n)->new FileInfo(rs.getObject(1,UUID.class),rs.getString(2),rs.getLong(3),rs.getString(4))));
  }

  // Re-admit every bounded chunk, never return an unguarded stream.
  byte[] chunk(Authentication auth,Target target,UUID message,UUID upload,int offset) {
    if (offset<0 || offset==Integer.MAX_VALUE) throw INVALID_REQUEST.failure();
    return authorized(auth,target,(actor,row)->new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(host.storage())
        .queryForList("with visible as ("+RecipientProgress.visible(row)+") "+"""
            select substring(u.content from :pos for 65536) from candidate_group_upload u
            join visible v on v.id=u.message_id where v.id=:message and u.id=:upload and u.conversation_id=:conversation
            and encode(sha256(u.content),'hex')=u.checksum
            """,RecipientProgress.params(actor,row).addValue("message",message).addValue("upload",upload)
                .addValue("pos",offset+1),byte[].class).stream().findFirst().orElseThrow(NOT_FOUND::failure));
  }

  int cleanup() {
    return host.storage().update("delete from candidate_group_upload where message_id is null and expires_at<=clock_timestamp()");
  }
}
