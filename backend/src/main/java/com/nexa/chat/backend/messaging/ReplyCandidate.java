package com.nexa.chat.backend.messaging;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import com.nexa.chat.backend.groups.*;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;

/** No public wire. Identity-only target projection is recomputed per viewer. */
final class ReplyCandidate {
  private final InboxHost host;
  private final JdbcTemplate jdbc;
  private final PersistentDirectRestPolicy policy;
  private final DirectMessagingService direct;
  private final GroupCandidateOperations groups;

  ReplyCandidate(InboxHost host, GroupCandidateOperations groups,
      org.springframework.transaction.PlatformTransactionManager manager,
      com.nexa.chat.backend.security.TransactionSessionFence fence) {
    this.host=host;
    jdbc=host.storage();
    this.groups=groups;
    policy=new PersistentDirectRestPolicy(jdbc,manager,fence);
    direct=new DirectMessagingService(jdbc,manager,policy);
  }

  record Link(UUID replyToMessageId) {}
  static final class Changed extends RuntimeException {}

  UUID direct(Authentication auth,Target scope,UUID key,String body,UUID replyTo) {
    var actor=DirectVerifiedPrincipal.from(auth);
    var store=new DirectMessageStore(jdbc);
    var operation=new DirectMessagingService.Send(scope.conversation(),key,scope.lineage(),body);
    boolean[] changed={false};
    var result=direct.sendAtomic(actor,operation,
        proof -> {
          var message=proof.original().message();
          var pair=store.findPair(scope.conversation()).orElseThrow();
          var history=policy.history(actor,pair,scope.conversation(),store.watermark(scope.conversation()))
              .orElseThrow(NOT_FOUND::failure);
          if (history.revision()!=scope.visibility()) throw MEMBERSHIP_CHANGED.failure();
          var sequence=jdbc.queryForList("select server_sequence from direct_text_messages where conversation_id=? and id=?",
              Long.class,scope.conversation(),replyTo);
          if (sequence.size()!=1 || sequence.getFirst()>=message.serverSequence() ||
              history.intervals().stream().noneMatch(i -> i.first()<=sequence.getFirst() && i.last()>=sequence.getFirst()))
            throw NOT_FOUND.failure();
          try { link("direct",scope,message.id(),replyTo,proof.kind()==DirectMessagingService.SendKind.CREATED); }
          catch (Changed mismatch) { changed[0]=true; }
        });
    if(changed[0]) result=new DirectMessagingService.SendProof(DirectMessagingService.SendKind.CONFLICT,
        result.original(),result.evidence());
    switch(changed[0] ? policy.admitChangedReply(actor,result,operation.text(),replyTo) : policy.admit(actor,operation,result)) {
      case DENIED -> throw NOT_FOUND.failure();
      case UNAUTHENTICATED -> throw UNAUTHENTICATED.failure();
      case UNAVAILABLE -> throw AUTHORITY_UNAVAILABLE.failure();
      case ALLOWED -> {}
    }
    if(result.kind()==DirectMessagingService.SendKind.CONFLICT) throw new Changed();
    return result.original().message().id();
  }

  UUID group(Authentication auth,Target scope,UUID key,String body,UUID replyTo) {
    return CandidateGroupSend.apply(groups,DirectVerifiedPrincipal.from(auth).ownerCaller(),scope.conversation(),
        scope.lineage(),key,body,result -> {
          var membership=result.membership();
          if (membership.visibilityRevision()!=scope.visibility()) throw MEMBERSHIP_CHANGED.failure();
          var sequence=jdbc.queryForList("""
              select server_sequence from group_candidate_text_messages
              where conversation_id=? and id=? and server_sequence>=? and server_sequence<?
              """,Long.class,scope.conversation(),replyTo,membership.firstVisibleSequence(),
              Long.parseLong(result.message().serverSequence()));
          if (sequence.size()!=1) throw NOT_FOUND.failure();
          link("group",scope,result.message().messageId(),replyTo,result.created());
        }).message().messageId();
  }

  private void link(String type,Target scope,UUID child,UUID parent,boolean created) {
    String table="candidate_"+type+"_reply";
    if (created) jdbc.update("insert into "+table+"(conversation_id,child,parent) values(?,?,?)",
        scope.conversation(),child,parent);
    else if (!jdbc.queryForList("select parent from "+table+" where conversation_id=? and child=?",
        UUID.class,scope.conversation(),child).equals(List.of(parent))) throw new Changed();
  }

  Optional<Link> project(Authentication auth, Target scope,UUID child) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      String table=row.type().equals("GROUP")?"candidate_group_reply":"candidate_direct_reply";
      return new NamedParameterJdbcTemplate(jdbc).queryForList("with visible as ("+RecipientProgress.visible(row)
          +") select p.id from "+table+" r join visible c on c.id=r.child join visible p on p.id=r.parent"
          +" where r.conversation_id=:conversation and r.child=:child",
          RecipientProgress.params(actor,row).addValue("child",child),UUID.class).stream().map(Link::new).findFirst();
    });
  }
  interface LinkWriter {void accept(UUID id,long sequence,boolean created);}
  UUID canonical(Authentication auth,Target scope,UUID key,String kind,
      LinkWriter persist) {
    var principal=DirectVerifiedPrincipal.from(auth);
    String fallback="["+kind+"]";
    String type=host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->row.type());
    if ("GROUP".equals(type)) {
      return CandidateGroupSend.apply(groups,principal.ownerCaller(),scope.conversation(),scope.lineage(),key,fallback,r->{
        if(r.membership().visibilityRevision()!=scope.visibility()) throw MEMBERSHIP_CHANGED.failure();
        persist.accept(r.message().messageId(),Long.parseLong(r.message().serverSequence()),r.created());
      }).message().messageId();
    }
    if(!"DIRECT".equals(type)) throw NOT_FOUND.failure();
    var store=new DirectMessageStore(jdbc);
    var op=new DirectMessagingService.Send(scope.conversation(),key,scope.lineage(),fallback);
    var result=direct.sendAtomic(principal,op,proof->{
      var pair=store.findPair(scope.conversation()).orElseThrow(NOT_FOUND::failure);
      policy.requireActiveGrant(principal,pair,scope.lineage());
      var view=policy.history(principal,pair,scope.conversation(),store.watermark(scope.conversation()))
          .orElseThrow(NOT_FOUND::failure);
      if(view.revision()!=scope.visibility()) throw MEMBERSHIP_CHANGED.failure();
      var msg=proof.original().message();
      persist.accept(msg.id(),msg.serverSequence(),proof.kind()==DirectMessagingService.SendKind.CREATED);
    });
    switch(policy.admit(principal,op,result)){
      case DENIED -> throw NOT_FOUND.failure();
      case UNAUTHENTICATED -> throw UNAUTHENTICATED.failure();
      case UNAVAILABLE -> throw AUTHORITY_UNAVAILABLE.failure();
      case ALLOWED -> {}
    }
    if(result.kind()==DirectMessagingService.SendKind.CONFLICT) throw new Changed();
    return result.original().message().id();
  }
}
