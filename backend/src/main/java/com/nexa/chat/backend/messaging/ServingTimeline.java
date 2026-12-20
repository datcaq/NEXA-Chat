package com.nexa.chat.backend.messaging;

import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import static com.nexa.chat.backend.messaging.PremiumRuntime.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nexa.chat.backend.groups.*;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("serving-candidate & !direct-disposable-test & !prod & !production")
@ConditionalOnProperty(name="nexa.premium.serving.enabled",havingValue="true")
@RequestMapping("/api/v1/{lane:conversations|groups}/{room}")
final class ServingResources extends PremiumRoutes {
  ServingResources(ServingRuntime runtime) { super(runtime); }
}

@RestController
@Profile("serving-candidate & !direct-disposable-test & !prod & !production")
@ConditionalOnProperty(name="nexa.premium.serving.enabled",havingValue="true")
final class ServingTimeline {
  private final ServingRuntime runtime;
  private final GroupCandidateOperations groups;
  private final DirectMessagingController direct;
  private final ObjectReader reader;
  @org.springframework.beans.factory.annotation.Value("${nexa.package2.accounts.enabled:false}")
  private boolean accountProjection;
  ServingTimeline(ServingRuntime runtime, GroupCandidateOperations groups, DirectMessagingController direct,ObjectMapper mapper) {
    this.runtime=runtime;
    this.groups=groups;
    this.direct=direct;
    reader=mapper.readerFor(JsonNode.class).with(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  }

  private static final String D="/api/v1/conversations/{directId}/messages";
  private static final String G="/api/v1/groups/{groupId}/messages";
  private Target check(Authentication auth,Map<String,String> vars,HttpServletRequest req) {
    boolean group=vars.containsKey("groupId");
    if(req.getHeader(group?"X-Direct-Authority":"X-Membership-Period")!=null) throw INVALID_REQUEST.failure();
    var scope=target(vars.get(group?"groupId":"directId"),PremiumRoutes.header(req,group?"X-Membership-Period":"X-Direct-Authority"),
        PremiumRoutes.header(req,"X-Visibility-Revision"));
    runtime.requireType(auth,scope,group?"GROUP":"DIRECT");
    return scope;
  }

  @PostMapping(path={D,G},headers="X-Visibility-Revision",consumes="application/json")
  ResponseEntity<?> send(Authentication auth,@PathVariable Map<String,String> vars,HttpServletRequest req) throws IOException {
    var scope=check(auth,vars,req);
    boolean group=vars.containsKey("groupId");
    if(req.getQueryString()!=null || req.getHeader("Content-Encoding")!=null) throw INVALID_REQUEST.failure();
    byte[] bytes=req.getInputStream().readNBytes(65537);
    if(bytes.length>65536) throw INVALID_REQUEST.failure();
    JsonNode tree=reader.readValue(bytes);
    if(!(tree instanceof ObjectNode input)) throw INVALID_REQUEST.failure();
    String field=group?"messageType":"type";
    String kind=input.path(field).textValue();
    input.remove(field);
    if(group && input.has("membershipPeriodId") && !scope.lineage().equals(id(input.remove("membershipPeriodId").textValue())))
      throw NOT_FOUND.failure();
    UUID key=id(input.path("clientMessageId").textValue());
    if(input.path("replyToMessageId").isNull()) input.remove("replyToMessageId");
    if(input.path("attachmentIds").isArray() && input.path("attachmentIds").isEmpty()) input.remove("attachmentIds");
    UUID mid;
    if("TEXT".equals(kind) && input.has("replyToMessageId") && input.size()==3) {
      mid=((Sent)runtime.sendReply(auth,scope,input).getBody()).messageId();
    } else if(group && "MEDIA".equals(kind) && input.has("attachmentIds")) {
      if(!input.has("body")) input.put("body","");
      if(!input.has("body") || input.size()!=3) throw INVALID_REQUEST.failure();
      mid=(UUID)((Map<?,?>)runtime.sendMedia(auth,scope,input).getBody()).get("messageId");
    } else if("LOCATION".equals(kind) && input.size()==3 && input.path("consent").isBoolean()
        && input.path("consent").booleanValue() && input.path("point").isObject()
        || "VOICE".equals(kind) && input.size()==1) {
      var value=runtime.sendTyped(auth,scope,key,kind,input.has("point")?input.get("point").toString():null);
      mid=id(((Map<?,?>)value.getBody()).get("id").toString());
    } else if(group && "TEXT".equals(kind) && input.size()==2 && input.path("body").isTextual()) {
      mid=groups.send(DirectVerifiedPrincipal.from(auth).ownerCaller(),scope.conversation(),scope.lineage(),key,
          input.get("body").textValue()).message().messageId();
    } else if(!group && ("TEXT".equals(kind)||"MEDIA".equals(kind))) {
      return direct.send(auth,scope.conversation().toString(),new org.springframework.util.LinkedMultiValueMap<>(),req,bytes);
    } else throw INVALID_REQUEST.failure();
    var items=page(auth,scope,group,0,mid,1);
    if(items.isEmpty()) throw NOT_FOUND.failure();
    var message=items.getFirst();
    var ack=new LinkedHashMap<>(message);
    ack.remove("body");
    ack.put("persisted",true);
    return ok(Map.of("message",message,"acknowledgement",ack));
  }

  @GetMapping(path={D,G},headers="X-Visibility-Revision")
  ResponseEntity<?> history(Authentication auth,@PathVariable Map<String,String> vars,HttpServletRequest req) {
    var scope=check(auth,vars,req);
    req.getParameterMap().forEach((k,v)->{
      if(!Set.of("beforeSequence","limit").contains(k)||v.length!=1) throw INVALID_REQUEST.failure();
    });
    long before=decimal(Objects.toString(req.getParameter("beforeSequence"),"0"));
    long limit=decimal(Objects.toString(req.getParameter("limit"),"50"));
    if(limit<1 || limit>100) throw INVALID_REQUEST.failure();
    var items=page(auth,scope,vars.containsKey("groupId"),before,null,(int)limit+1);
    var result=new LinkedHashMap<String,Object>();
    result.put("items",items.stream().limit(limit).toList());
    result.put("nextBeforeSequence",items.size()>limit?items.get((int)limit-1).get("serverSequence"):null);
    if(accountProjection && "1".equals(req.getHeader("X-Deleted-Author-Projection"))){
      var authors=items.stream().limit(limit).map(item->(UUID)item.get("senderId")).distinct().toList();
      if(!authors.isEmpty()){
        var retired=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(runtime.host.storage())
            .queryForList("select actor from p2_account_grace where state='FINALIZED' and actor in (:ids)",
              Map.of("ids",authors),UUID.class);
        // Only signal tombstones for already-authorized messages. Never return private attributes.
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
            .header("X-Deleted-Author-Messages",items.stream().limit(limit)
              .filter(item->retired.contains(item.get("senderId"))).map(item->item.get("messageId").toString())
              .collect(java.util.stream.Collectors.joining(","))).body(result);
      }
    }
    return ok(result);
  }

  private List<Map<String,Object>> page(Authentication auth,Target scope,boolean group,long before,UUID mid,int limit) {
    return runtime.host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      String table=group?"group_candidate_text_messages":"direct_text_messages";
      String links=group?"candidate_group_reply":"candidate_direct_reply";
      var params=RecipientProgress.params(actor,row).addValue("before",before).addValue("limit",limit).addValue("mid",mid);
      var sql=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(runtime.host.storage());
      String kind=group?"'TEXT'":"case when jsonb_array_length(coalesce(nullif(to_jsonb(m)->'media_items','null'::jsonb),'[]'))>0 then 'MEDIA' else 'TEXT' end";
      return sql.query("with visible as ("+RecipientProgress.visible(row)+") "+
          "select m.id,m.server_sequence,m.created_at,m.sender_id,m.client_message_id,m.payload,coalesce(k.kind,"+kind+"),parent.id "+
          "from visible v join "+table+" m on m.id=v.id left join premium_kinds k on k.mid=m.id left join "+links+
          " l on l.child=m.id left join visible parent on parent.id=l.parent "+
          "where (:before=0 or m.server_sequence<:before) "+(mid==null?"":"and m.id=:mid ")+
          "order by m.server_sequence desc limit :limit",params,(rs,n)->{
            Map<String,Object> item=new LinkedHashMap<>();
            UUID id=rs.getObject(1,UUID.class);
            UUID sender=rs.getObject(4,UUID.class);
            String type=canonicalKind(rs.getString(7));
            item.put("messageId",id);
            item.put("conversationId",scope.conversation());
            item.put("serverSequence",Long.toString(rs.getLong(2)));
            item.put("createdAt",rs.getTimestamp(3).toInstant());
            item.put("senderId",sender);
            if(sender.equals(actor)) item.put("clientMessageId",rs.getObject(5,UUID.class));
            item.put(group?"messageType":"type",type);
            item.put("replyToMessageId",rs.getObject(8,UUID.class));
            if("TEXT".equals(type)) item.put("body",rs.getString(6));
            if(group && "MEDIA".equals(type)) {
              var files=runtime.host.storage().query("""
                  select id,media_type,octet_length(content),checksum,caption_present,ordinal
                  from candidate_group_upload where conversation_id=? and message_id=? order by ordinal
                  """,(file,index)->{
                    if(file.getInt(6)!=index) throw NOT_FOUND.failure();
                    if(index==0 && file.getBoolean(5)) item.put("body",rs.getString(6));
                    return new GroupMediaCandidate.FileInfo(file.getObject(1,UUID.class),
                        file.getString(2),file.getLong(3),file.getString(4));
                  },scope.conversation(),id);
              if(files.isEmpty() || files.size()>8) throw NOT_FOUND.failure();
              item.put("attachments",files.stream().map(GroupMediaCandidate.FileInfo::projection).toList());
            }
            if(!group && mid==null && sender.equals(actor))
              item.put("receipt",new PremiumEvents(runtime.host).current(actor,row,id));
            return item;
          });
    });
  }

  static String canonicalKind(String kind) {
    return switch(kind) {
      case "MEDIA","FILE","IMAGE","VIDEO","AUDIO" -> "MEDIA";
      case "VOICE","LOCATION","TEXT" -> kind;
      default -> throw NOT_FOUND.failure();
    };
  }

  @ExceptionHandler(Failure.class)
  ResponseEntity<?> denied(Failure failure){return failure.error().response();}
  @ExceptionHandler({IllegalArgumentException.class,IOException.class})
  ResponseEntity<?> bad(){return runtime.bad();}
  @ExceptionHandler(GroupProblem.class)
  ResponseEntity<?> problem(GroupProblem e){return runtime.group(e);}
  @ExceptionHandler(ReplyCandidate.Changed.class)
  ResponseEntity<?> conflict(){return runtime.conflict();}
  @ExceptionHandler(DirectMessagingService.Rejected.class)
  ResponseEntity<?> rejected(DirectMessagingService.Rejected e){return runtime.reject(e);}
  @ExceptionHandler(TransferBudget.Exhausted.class)
  ResponseEntity<?> exhausted(){return runtime.exhausted();}
}
