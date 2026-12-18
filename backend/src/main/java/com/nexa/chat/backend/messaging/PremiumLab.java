package com.nexa.chat.backend.messaging;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.nexa.chat.backend.groups.*;
import com.nexa.chat.backend.messaging.RecipientProgress.Target;
import com.nexa.chat.backend.security.TransactionSessionFence;
import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.util.*;
import java.time.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.bind.annotation.*;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

/** Explicit lab surface. Never advertised in the Android capability map. */
@RestController
@Profile("direct-disposable-test")
@ConditionalOnProperty(name="nexa.premium.lab.enabled",havingValue="true")
@RequestMapping("/api/lab/v3/{room}/{lineage}/{revision}")
final class PremiumLab {

  private final ReplyCandidate replies;
  private final Reactions reactions;
  private final InboxHost host;
  private final RecipientProgress progress;
  private final PremiumEvents events;
  private final NamedLookup lookup;
  private static final ObjectMapper JSON=new ObjectMapper()
      .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

  PremiumLab(InboxCandidateController inbox,GroupCandidateOperations groups,
      PlatformTransactionManager manager,TransactionSessionFence sessions,
      org.springframework.core.env.Environment env) throws IOException {
    if (!env.getProperty("nexa.premium.read-cursor.enabled",Boolean.class,false))
      throw new IllegalStateException("Lab requires read progress");
    host=Objects.requireNonNull(inbox.host());
    var migrations=org.flywaydb.core.Flyway.configure().dataSource(host.storage().getDataSource())
        .locations("classpath:premium-lab").table("premium_lab_history")
        .baselineVersion("0").baselineOnMigrate(true).load();
    if (Boolean.TRUE.equals(env.getProperty("nexa.premium.lab.migrate",Boolean.class,false))) {
      String db=host.storage().queryForObject("select current_database()",String.class);
      if (!"nexa_premium_v3_lab".equals(db)) throw new IllegalStateException("Dedicated database required");
      migrations.migrate();
    }
    migrations.validate();
    if (migrations.info().pending().length!=0) throw new IllegalStateException("Uninstalled lab schema");
    host.storage().queryForList("select * from premium_read_cursor where false");
    progress=new RecipientProgress(host);
    events=new PremiumEvents(host);
    lookup=new NamedLookup(host);
    reactions=new Reactions(host);
    replies=new ReplyCandidate(host,groups,manager,sessions);

  }

  private record NamedLookup(InboxHost host) {
    void visible(Authentication auth,Target target,UUID message,boolean own) {
      host.withScope(auth,target.conversation(),target.lineage(),target.visibility(),(actor,row)->{
        var sql=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(host.storage());
        if (sql.queryForList("select id from ("+RecipientProgress.visible(row)+") v where v.id=:message"
            +(own?" and sender_id=:actor":""),RecipientProgress.params(actor,row).addValue("message",message),
            UUID.class).isEmpty()) throw NOT_FOUND.failure();
        return true;
      });
    }
  }
  static UUID id(String raw) {
    try { var value=UUID.fromString(raw); if(value.toString().equals(raw)) return value; }
    catch (RuntimeException malformed) { throw INVALID_REQUEST.failure(); }
    throw INVALID_REQUEST.failure();
  }
  static long decimal(String raw) {
    if (raw==null || !raw.matches("0|[1-9][0-9]{0,18}")) throw INVALID_REQUEST.failure();
    try { return Long.parseLong(raw); } catch(NumberFormatException bad){throw INVALID_REQUEST.failure();}
  }
  static Target target(String room,String lineage,String revision) {
    return new Target(id(room),id(lineage),decimal(revision));
  }
  private static JsonNode body(HttpServletRequest request,String... keys) {
    if (request.getHeader("Content-Encoding")!=null || request.getQueryString()!=null) throw INVALID_REQUEST.failure();
    try {
      byte[] bytes=request.getInputStream().readNBytes(65537);
      if (bytes.length>65536) throw INVALID_REQUEST.failure();
      JsonNode node=JSON.readTree(bytes);
      if (node==null || !node.isObject() || node.size()!=keys.length) throw INVALID_REQUEST.failure();
      for(var key:keys) if(!node.has(key)) throw INVALID_REQUEST.failure();
      return node;
    } catch(IOException e){throw INVALID_REQUEST.failure();}
  }
  private static ResponseEntity<?> ok(Object value) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
  }
  private void direct(Authentication auth,Target scope) {
    host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      if(!"DIRECT".equals(row.type())) throw NOT_FOUND.failure();
      return true;
    });
  }
  @PutMapping("/delivery/{message}")
  ResponseEntity<?> delivery(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message,HttpServletRequest request) throws IOException {
    if(request.getInputStream().read()!=-1 || request.getQueryString()!=null) throw INVALID_REQUEST.failure();
    var scope=target(room,lineage,revision);
    direct(auth,scope);
    var mid=id(message);
    progress.acknowledgeDelivery(auth,scope,mid);
    if (!progress.reconcile(auth,scope,List.of(mid)).contains(new RecipientProgress.Receipt(mid,"DELIVERED")))
      throw NOT_FOUND.failure();
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }
  record Evidence(UUID messageId,Instant deliveredAt,Instant readAt) {}
  @GetMapping("/history/{message}/receipt")
  ResponseEntity<?> history(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message) {
    var scope=target(room,lineage,revision);
    var mid=id(message);
    lookup.visible(auth,scope,mid,true);
    Instant delivered=null,read=null;
    for(var fact:events.facts(auth,scope,mid)){
      if("READ".equals(fact.kind())) read=fact.at();
      if("DELIVERED".equals(fact.kind())) delivered=fact.at();
    }
    return ok(new Evidence(mid,delivered,read));
  }

  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<?> error(DirectRestErrors.Failure failure){ return failure.error().response(); }
  @ExceptionHandler(DirectMessagingService.Rejected.class)
  ResponseEntity<?> reject(DirectMessagingService.Rejected failure){
    return switch(failure.failure()){
      case UNAUTHENTICATED -> UNAUTHENTICATED.response();
      case DENIED -> NOT_FOUND.response();
      case IDEMPOTENCY_CONFLICT -> IDEMPOTENCY_CONFLICT.response();
      case INVALID_TEXT -> INVALID_REQUEST.response();
      default -> AUTHORITY_UNAVAILABLE.response();
    };
  }
  @ExceptionHandler(GroupProblem.class)
  ResponseEntity<?> group(GroupProblem failure){
    return switch(failure.status){
      case 401 -> UNAUTHENTICATED.response();
      case 400,422 -> INVALID_REQUEST.response();
      case 403,404 -> NOT_FOUND.response();
      case 409 -> IDEMPOTENCY_CONFLICT.response();
      default -> AUTHORITY_UNAVAILABLE.response();
    };
  }
  @ExceptionHandler({IllegalArgumentException.class,IOException.class})
  ResponseEntity<?> bad(){return INVALID_REQUEST.response();}
  @ExceptionHandler({org.springframework.dao.DataAccessException.class,org.springframework.transaction.TransactionException.class})
  ResponseEntity<?> unavailable(){return AUTHORITY_UNAVAILABLE.response();}
  static final String PROTOCOL="nexa.premium.lab.v1";
  record Frame(UUID eventId,String kind,String conversationType,UUID conversationId,UUID lineage,
               String visibilityRevision,String revision,Map<String,Object> payload) {}
  record Pending(Target scope,UUID subscription,UUID eventId,String kind,long revision,UUID message) {}

  void enqueue(Authentication auth,Target scope,UUID subscription,long afterRead,long afterDelivery,
      java.util.function.Consumer<Pending> queue) {
    var current=progress.current(auth,scope);
    if (current!=null && current.revision()>afterRead) {
      for(var e:progress.changes(auth,scope,current.revision()-1))
        if (e.revision()==current.revision())
          queue.accept(new Pending(scope,subscription,e.eventId(),e.kind(),e.revision(),current.throughMessageId()));
    }
    for(var event:events.pending(auth,scope,afterDelivery).stream().limit(8).toList())
      queue.accept(new Pending(scope,subscription,event.eventId(),"DELIVERY_CONFIRMED",event.revision(),event.message()));
  }

  void dispatch(Authentication auth,Pending e,java.util.function.Consumer<Frame> sink) {
    var scope=e.scope();
    host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      var sql=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(host.storage());
      var args=RecipientProgress.params(actor,row).addValue("event",e.eventId()).addValue("rev",e.revision())
          .addValue("message",e.message()).addValue("kind",e.kind());
      Map<String,Object> payload;
      String visible="with visible as ("+RecipientProgress.visible(row)+") ";
      if(e.kind().equals("DELIVERY_CONFIRMED")){
        var dates=sql.query(visible+"""
            select r.recorded_at from candidate_delivery e join visible v on v.id=e.message_id
            join premium_recipient_receipt r on r.message_id=v.id and r.kind='DELIVERED'
              and r.actor_id=e.actor_id and r.conversation_id=e.conversation_id
              and r.authority_lineage_id=e.lineage and r.visibility_revision=e.visibility
            where e.event_id=:event and e.actor_id=:actor and e.conversation_id=:conversation
              and e.lineage=:lineage and e.visibility=:visibility and e.revision=:rev
              and v.id=:message and v.sender_id<>:actor
            """,args,(rs,n)->rs.getTimestamp(1).toInstant().toString());
        if(dates.size()!=1) return false;
        payload=Map.of("messageId",e.message(),"deliveredAt",dates.getFirst());
      } else {
        var sequences=sql.queryForList(visible+"""
            select v.server_sequence from premium_invalidation e join premium_read_cursor c
            using(actor_id,conversation_type,conversation_id,authority_lineage_id,visibility_revision,revision)
            join visible v on v.id=c.through_message_id where e.event_id=:event and e.kind=:kind
            and e.actor_id=:actor and e.conversation_id=:conversation and e.authority_lineage_id=:lineage
            and e.visibility_revision=:visibility and e.revision=:rev and v.id=:message
            """,args,Long.class);
        if(sequences.size()!=1) return false;
        payload=e.kind().equals("SUMMARY_CHANGED")?Map.of():Map.of("throughMessageId",e.message(),
            "serverSequence",sequences.getFirst().toString());
      }
      sink.accept(new Frame(e.eventId(),e.kind(),row.type(),scope.conversation(),scope.lineage(),
          Long.toString(scope.visibility()),Long.toString(e.revision()),payload));
      return true;
    });
  }
  record Sent(UUID messageId,UUID clientMessageId,UUID replyToMessageId) {}
  @PostMapping(value="/reply",consumes="application/json")
  ResponseEntity<?> reply(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,HttpServletRequest request) {
    var scope=target(room,lineage,revision);
    var input=body(request,"clientMessageId","body","replyToMessageId");
    UUID op=id(input.path("clientMessageId").textValue()),parent=id(input.path("replyToMessageId").textValue());
    String text=input.path("body").textValue();
    if(text==null || text.isBlank()) throw INVALID_REQUEST.failure();
    var type=host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->row.type());
    UUID mid=type.equals("GROUP") ? replies.group(auth,scope,op,text,parent) : replies.direct(auth,scope,op,text,parent);
    lookup.visible(auth,scope,mid,true);
    var link=replies.project(auth,scope,mid);
    return ok(new Sent(mid,op,link.map(ReplyCandidate.Link::replyToMessageId).orElse(null)));
  }
  @GetMapping("/history/{message}/reply")
  ResponseEntity<?> quote(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message) {
    var scope=target(room,lineage,revision);
    var mid=id(message);
    lookup.visible(auth,scope,mid,false);
    return ok(replies.project(auth,scope,mid).orElse(new ReplyCandidate.Link(null)));
  }
  @ExceptionHandler({ReplyCandidate.Changed.class,Reactions.Conflict.class})
  ResponseEntity<?> conflict(){return IDEMPOTENCY_CONFLICT.response();}
  record Aggregate(UUID messageId,String revision,String mine,Map<String,String> counts,String scope) {}
  @PutMapping(value="/reactions/{message}",consumes="application/json")
  ResponseEntity<?> change(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message,HttpServletRequest request) {
    var input=body(request,"operationId","expectedRevision","emoji");
    var emoji=input.path("emoji");
    if (!emoji.isNull() && !emoji.isTextual()) throw INVALID_REQUEST.failure();
    var scope=target(room,lineage,revision);
    reactions.change(auth,scope,id(message),id(input.path("operationId").textValue()),
        decimal(input.path("expectedRevision").textValue()),emoji.textValue());
    return reaction(auth,room,lineage,revision,message);
  }

  @GetMapping("/reactions/{message}")
  ResponseEntity<?> reaction(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message) {
    var scope=target(room,lineage,revision);
    var mid=id(message);
    return ok(reactions.aggregate(auth,scope,mid));
  }
}
