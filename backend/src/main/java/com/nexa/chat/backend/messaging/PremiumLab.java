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
@Profile("direct-disposable-test & !serving-candidate & !production & !prod")
@ConditionalOnProperty(name="nexa.premium.lab.enabled",havingValue="true")
@RequestMapping("/api/lab/v3/{room}/{lineage}/{revision}")
final class PremiumLab extends PremiumRuntime {
  PremiumLab(InboxCandidateController inbox,GroupCandidateOperations groups,
      PlatformTransactionManager manager,TransactionSessionFence sessions,
      org.springframework.core.env.Environment env) throws IOException {
    super(inbox,groups,manager,sessions,env,false);
  }
}

@org.springframework.stereotype.Service
@Profile("serving-candidate & !direct-disposable-test & !prod & !production")
@ConditionalOnProperty(name="nexa.premium.serving.enabled",havingValue="true")
@org.springframework.scheduling.annotation.EnableScheduling
final class ServingRuntime extends PremiumRuntime {
  ServingRuntime(InboxCandidateController inbox,GroupCandidateOperations groups,
      PlatformTransactionManager manager,TransactionSessionFence sessions,
      org.springframework.core.env.Environment env) throws IOException {
    super(inbox,groups,manager,sessions,env,true);
  }
}

// No controller annotation. Only the profile-specific HTTP adapters are routable.
abstract class PremiumRuntime {
  final boolean serving;


  private final boolean unified;
  final boolean wireTrial;
  static final String TRIAL = "nexa.premium.v1";

  record Start(Target scope,long watermark,Reactions.Witness reactions) {
    Start(Target scope,long watermark) { this(scope,watermark,null); }
  }

  private final boolean peerAvatars;
  private final PackageCalls.Ledger groupCalls;

  private Reactions.Witness witness(UUID actor, UUID session, InboxProjection.Row row) {
    var base = reactions.witness(actor, row);
    if (peerAvatars && "DIRECT".equals(row.type())) {
      var ref=com.nexa.chat.backend.privacy.PeerAvatar.reference(host.storage(),actor,row.lineage());
      return new Reactions.Witness(base.own(),base.peer(),base.summary(),base.admittedTitle(),null,0,ref);
    }
    if (groupCalls == null || !"GROUP".equals(row.type())) return base;
    var binding = new PackageCalls.Binding(row.conversation(), row.lineage(), row.visibilityRevision());
    try {
      var call = groupCalls.visibleGroupCall(new PackageCalls.Actor(actor, session, binding, true));
      // Call identity and revision stay server-side. The client must refetch under current authority.
      return new Reactions.Witness(base.own(), base.peer(), base.summary(), base.admittedTitle(),
          call.id(), call.revision());
    } catch (DirectRestErrors.Failure denied) {
      if (denied.error() != NOT_FOUND) throw denied;
      return base;
    }
  }

  record Refresh(Reactions.Witness next,Frame frame) {}
  Refresh refresh(Authentication auth, Target scope, Reactions.Witness previous) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      var next=witness(actor,DirectVerifiedPrincipal.from(auth).sessionId(),row);
      if (!next.changedFrom(previous)) return new Refresh(next,null);
      // Invalidate only. Same read revision can represent a new aggregate. Reconnect uses REST.
      return new Refresh(next,new Frame(UUID.randomUUID(),"SUMMARY_CHANGED",row.type(),scope.conversation(),
          scope.lineage(),Long.toString(scope.visibility()),Long.toString(next.summary()),Map.of()));
    });
  }
  Start start(Authentication auth, UUID conversation) {
    if (!wireTrial) throw NOT_FOUND.failure();
    return host.admitted(auth,InboxPages.Filter.ALL,(actor,scopes)->{
      var candidates=scopes.stream().filter(x->x.conversation().equals(conversation)).toList();
      if (candidates.size()!=1) throw NOT_FOUND.failure();
      var rows=new InboxProjection(host.storage(),true).load(actor,candidates);
      if (rows.size()!=1) throw NOT_FOUND.failure();
      var row=rows.getFirst();
      return new Start(new Target(conversation,row.lineage(),row.visibilityRevision()),candidates.getFirst().watermark(),
          serving ? witness(actor.userId(),actor.sessionId(),row) : null);
    });
  }

  record Replay(Target scope, UUID subscription, long after) {
    Replay {
      if (scope==null || subscription==null || after<0) throw INVALID_REQUEST.failure();
    }
  }
  record TimelinePage(String type, UUID connectionGeneration, UUID subscriptionId, UUID conversationId,
      UUID lineage, String visibilityRevision, List<Map<String,Object>> items) {}

  private final ReplyCandidate replies;
  private final Reactions reactions;
  private final GroupMediaCandidate media;
  private final Duration ttl;
  private final PersistentDirectRestPolicy policy;
  private final TypedDrafts drafts;
  private final VoiceCandidate.Policy codec;
  private final TransferBudget budget;
  final InboxHost host;
  private final RecipientProgress progress;
  private final PremiumEvents events;
  private final NamedLookup lookup;
  private static final ObjectMapper JSON=new ObjectMapper()
      .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

  PremiumRuntime(InboxCandidateController inbox,GroupCandidateOperations groups,
      PlatformTransactionManager manager,TransactionSessionFence sessions,
      org.springframework.core.env.Environment env,boolean serving) throws IOException {
    this.serving=serving;
    if (!env.getProperty("nexa.premium.read-cursor.enabled",Boolean.class,false))
      throw new IllegalStateException("Lab requires read progress");
    unified=serving || env.getProperty("nexa.premium.lab.canonical",Boolean.class,false);
    host=Objects.requireNonNull(inbox.host());
    wireTrial = serving || env.getProperty("nexa.premium.lab.wire-trial",Boolean.class,false);
    if (!serving && wireTrial && (!unified || env.matchesProfiles("serving-candidate", "production", "prod")
        || !"nexa_day7_android_disposable".equals(host.storage().queryForObject("select current_database()",String.class))
        || !Boolean.TRUE.equals(host.storage().queryForObject(
            "select to_regclass('public.premium_lab_opt_in') is not null",Boolean.class))))
      throw new IllegalStateException("Wire trial requires an isolated canonical lab");
    if (serving && (!env.getProperty("nexa.premium.read-receipt.enabled",Boolean.class,false)
        || !"nexa_day7_android_disposable".equals(host.storage().queryForObject("select current_database()",String.class))
        || !Boolean.TRUE.equals(host.storage().queryForObject(
            "select to_regclass('public.premium_serving_opt_in') is not null and to_regclass('public.premium_lab_opt_in') is null",Boolean.class))))
      throw new IllegalStateException("Dedicated serving database required");
    var migrations=org.flywaydb.core.Flyway.configure().dataSource(host.storage().getDataSource())
        .locations(unified?new String[]{"classpath:premium-lab","classpath:premium-unified"}:new String[]{"classpath:premium-lab"}).table("premium_lab_history")
        .baselineVersion("0").baselineOnMigrate(true).load();
    if (serving) migrations.migrate();
    else if (Boolean.TRUE.equals(env.getProperty("nexa.premium.lab.migrate",Boolean.class,false))) {
      String db=host.storage().queryForObject("select current_database()",String.class);
      if (!"nexa_day7_android_disposable".equals(db) || !Boolean.TRUE.equals(host.storage().queryForObject("select to_regclass('public.premium_lab_opt_in') is not null",Boolean.class))) throw new IllegalStateException("Dedicated database required");
      migrations.migrate();
    }
    if(serving && env.getProperty("nexa.package2.isolated",Boolean.class,false)) {
      var package2=org.flywaydb.core.Flyway.configure().dataSource(host.storage().getDataSource())
          .locations("classpath:package2").table("package2_history")
          .baselineVersion("0").baselineOnMigrate(true).load();
      package2.migrate();
      package2.validate();
      if(package2.info().pending().length!=0) throw new IllegalStateException("Incomplete Package 2 schema");
    }
    migrations.validate();
    if (migrations.info().pending().length!=0) throw new IllegalStateException("Uninstalled lab schema");
    host.storage().queryForList("select * from premium_read_cursor where false");
    budget=new TransferBudget(host,new org.springframework.transaction.support.TransactionTemplate(manager),
        env.getRequiredProperty((serving?"nexa.premium.serving.":"nexa.premium.lab.")+"budget"));
    progress=new RecipientProgress(host);
    events=new PremiumEvents(host);
    lookup=new NamedLookup(host);
    policy=new PersistentDirectRestPolicy(host.storage(),manager,sessions);
    drafts=new TypedDrafts(host);
    codec=new VoiceCandidate.Policy(env.getRequiredProperty((serving?"nexa.premium.serving.":"nexa.premium.lab.")+"maxBytes",Integer.class),
        env.getRequiredProperty((serving?"nexa.premium.serving.":"nexa.premium.lab.")+"maxMillis",Long.class),Set.of(16000));
    ttl=Duration.ofSeconds(env.getRequiredProperty((serving?"nexa.premium.serving.":"nexa.premium.lab.")+"ttl",Long.class));
    var stage=new com.nexa.chat.backend.media.LocalMediaStaging(java.nio.file.Files.createTempDirectory("lab-"),
        com.nexa.chat.backend.media.LocalMediaStaging.Limits.defaults());
    media=new GroupMediaCandidate(host,stage,groups);
    reactions=new Reactions(host);
    peerAvatars = serving && env.getProperty("nexa.package2.isolated",Boolean.class,false)
        && env.getProperty("nexa.package2.avatars.enabled",Boolean.class,false);
    groupCalls = serving && env.getProperty("nexa.package2.isolated",Boolean.class,false)
        && env.getProperty("nexa.package2.calls.enabled",Boolean.class,false)
        && env.getProperty("nexa.package2.sfu.enabled",Boolean.class,false)
        ? new PackageCalls.Ledger(host.storage()) : null;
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
      if(node!=null && node.isObject() && keys.length==3 && keys[2].equals("attachmentIds") && !node.has("body"))
        ((com.fasterxml.jackson.databind.node.ObjectNode)node).put("body","");
      if (node==null || !node.isObject() || node.size()!=keys.length) throw INVALID_REQUEST.failure();
      for(var key:keys) if(!node.has(key)) throw INVALID_REQUEST.failure();
      return node;
    } catch(IOException e){throw INVALID_REQUEST.failure();}
  }
  static ResponseEntity<?> ok(Object value) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
  }
  @PutMapping("/delivery/{message}")
  ResponseEntity<?> delivery(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message,HttpServletRequest request) throws IOException {
    if(request.getInputStream().read()!=-1 || request.getQueryString()!=null) throw INVALID_REQUEST.failure();
    var scope=target(room,lineage,revision);
    var mid=id(message);
    progress.acknowledgeDirectDelivery(auth,scope,mid);
    if (!progress.reconcile(auth,scope,List.of(mid)).contains(new RecipientProgress.Receipt(mid,"DELIVERED")))
      throw NOT_FOUND.failure();
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }
  @GetMapping("/history/{message}/receipt")
  ResponseEntity<?> history(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message) {
    var scope=target(room,lineage,revision);
    var mid=id(message);
    return ok(events.evidence(auth,scope,mid));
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
  ResponseEntity<?> unavailable(RuntimeException e){
    for(Throwable x=e;x!=null;x=x.getCause())
      if(x instanceof java.sql.SQLException sql && "P4201".equals(sql.getSQLState())) return exhausted();
    return AUTHORITY_UNAVAILABLE.response();
  }
  @ExceptionHandler(TransferBudget.Exhausted.class)
  ResponseEntity<?> exhausted(){
    return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).body(Map.of("code","STORAGE_BUDGET"));
  }
  @org.springframework.scheduling.annotation.Scheduled(fixedDelay=30000)
  void expire(){budget.sweep();}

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
    return sendReply(auth,scope,body(request,"clientMessageId","body","replyToMessageId"));
  }
  ResponseEntity<?> sendReply(Authentication auth,Target scope,JsonNode input) {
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

  @PutMapping("/uploads/{op}")
  ResponseEntity<?> upload(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String op,HttpServletRequest req,
      @RequestHeader("X-Content-SHA256") String sha) throws IOException {
    try {
      var scope=target(room,lineage,revision);
      return ok(Map.of("attachmentId",budget.transfer(auth,scope,req.getContentLengthLong(),req.getInputStream(),
          in->media.upload(auth,scope,id(op),
          req.getContentType(),sha,in,ttl))));
    } catch (com.nexa.chat.backend.media.LocalMediaStaging.Rejected invalid) { throw INVALID_REQUEST.failure(); }
  }

  @DeleteMapping("/uploads/{upload}")
  ResponseEntity<?> cancelUpload(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String upload) {
    media.cancel(auth,target(room,lineage,revision),id(upload));
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/media")
  ResponseEntity<?> settle(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,HttpServletRequest req) {
    return sendMedia(auth,target(room,lineage,revision),body(req,"clientMessageId","body","attachmentIds"));
  }
  ResponseEntity<?> sendMedia(Authentication auth,Target scope,JsonNode input) {
    var ids=input.path("attachmentIds");
    if (!ids.isArray() || ids.size()>8 || (!input.path("body").isTextual() && !input.path("body").isNull())) throw INVALID_REQUEST.failure();
    var list=new ArrayList<UUID>();
    ids.forEach(x->list.add(id(x.textValue())));
    var message=media.settle(auth,scope,id(input.path("clientMessageId").textValue()),input.path("body").textValue(),list);
    lookup.visible(auth,scope,message,true);
    return ok(Map.of("messageId",message));
  }

  @GetMapping("/history/{message}/media")
  ResponseEntity<?> files(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message) {
    var scope=target(room,lineage,revision);
    lookup.visible(auth,scope,id(message),false);
    return ok(media.projection(auth,scope,id(message)));
  }

  @GetMapping("/history/{message}/media/{upload}")
  ResponseEntity<?> download(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message,@PathVariable String upload,
      @RequestParam(defaultValue="0") int offset) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
        .body(media.chunk(auth,target(room,lineage,revision),id(message),id(upload),offset));
  }

  private void requireSend(Authentication auth,Target scope,InboxProjection.Row row) {
    if ("DIRECT".equals(row.type())) {
      var pair=new DirectMessageStore(host.storage()).findPair(scope.conversation()).orElseThrow(NOT_FOUND::failure);
      policy.requireActiveGrant(DirectVerifiedPrincipal.from(auth),pair,scope.lineage());
    } else if (!"GROUP".equals(row.type())) throw NOT_FOUND.failure();
  }

  @PutMapping("/voice/{operation}")
  ResponseEntity<?> stage(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String operation,HttpServletRequest req,
      @RequestHeader("X-Content-SHA256") String sha) throws IOException {
    var scope=target(room,lineage,revision);
    host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      requireSend(auth,scope,row);
      return true;
    });
    return ok(budget.transfer(auth,scope,req.getContentLengthLong(),req.getInputStream(),
        in->drafts.stage(auth,scope,id(operation),req.getContentType(),
        in.readNBytes(codec.maxBytes()+1),sha,codec,ttl)));
  }

  @DeleteMapping("/voice/{operation}")
  ResponseEntity<?> cancel(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String operation) {
    if (!drafts.cancel(auth,target(room,lineage,revision),id(operation))) throw NOT_FOUND.failure();
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PostMapping("/typed/{operation}/{kind}")
  ResponseEntity<?> publish(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String operation,@PathVariable String kind,
      HttpServletRequest request) throws IOException {
    var scope=target(room,lineage,revision);
    UUID op=id(operation);
    String point=null;
    if ("LOCATION".equals(kind)) {
      var input=body(request,"consent","point");
      if (!input.path("consent").isBoolean() || !input.path("consent").booleanValue()) throw INVALID_REQUEST.failure();
      point=input.path("point").toString();
    } else if (!"VOICE".equals(kind) || request.getInputStream().read()!=-1) throw INVALID_REQUEST.failure();
    return sendTyped(auth,scope,op,kind,point);
  }
  ResponseEntity<?> sendTyped(Authentication auth,Target scope,UUID op,String kind,String point) throws IOException {
    final String source=point;
    var db=host.storage();
    if(unified){
      UUID actor=DirectVerifiedPrincipal.from(auth).ownerCaller().userId();
      boolean group=host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),
          (user,row)->"GROUP".equals(row.type()));
      UUID result=replies.canonical(auth,scope,op,kind,(mid,seq,created)->{
      if(source!=null) drafts.savePoint(actor,scope,op,source);
      if(db.queryForList("""
          select operation from candidate_typed_operation o where actor=? and operation=? and conversation_id=?
            and lineage=? and visibility=? and kind=? and (kind='LOCATION' or expires_at>clock_timestamp())
            for update
          """,UUID.class,actor,op,scope.conversation(),scope.lineage(),scope.visibility(),kind).isEmpty())
        throw NOT_FOUND.failure();
      var prior=db.queryForList("select id from lab_typed where actor=? and operation=?",UUID.class,actor,op);
      if(!created){
        if(!prior.equals(List.of(mid))) throw new ReplyCandidate.Changed();
        return;
      }
      if(!prior.isEmpty()) throw new ReplyCandidate.Changed();
      db.update("insert into lab_typed(id,actor,operation,conversation_id,seq) values(?,?,?,?,?)",
          mid,actor,op,scope.conversation(),seq);
      db.update("insert into premium_canonical(message,conversation,direct_id,group_id) values(?,?,?,?)",
          mid,scope.conversation(),group?null:mid,group?mid:null);
      if("VOICE".equals(kind))
        db.update("update candidate_typed_operation set expires_at='infinity' where actor=? and operation=?",actor,op);
      if(group) {
        db.update("""
            insert into lab_audience select ?,p.user_id,p.id,p.visibility_revision
            from group_candidate_membership_periods p join conversation_members cm
              on cm.user_id=p.user_id and cm.conversation_id=p.conversation_id
            where p.conversation_id=? and p.ended_at is null and cm.status='ACTIVE'
            """,mid,scope.conversation());
      } else {
        db.update("""
            insert into lab_audience select ?,case when g.actor_is_low then p.account_low else p.account_high end,
              g.id,d.history_revision from nexa_relationship_candidate.direct_authority_grants g
            join nexa_relationship_candidate.relationship_pairs p on p.id=g.pair_id
            join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=p.id
              and d.actor_is_low=g.actor_is_low and d.history_visible and d.metadata_visible
            where g.conversation_id=? and g.lifecycle='ACTIVE'
            """,mid,scope.conversation());
      }
      });
      return ok(read(auth,scope,result,false));
    }
    UUID message=host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      requireSend(auth,scope,row);
      if(source!=null) drafts.savePoint(actor,scope,op,source);
      if(db.queryForList("""
          select operation from candidate_typed_operation o where actor=? and operation=? and conversation_id=?
            and lineage=? and visibility=? and kind=? and (kind='LOCATION' or expires_at>clock_timestamp())
            for update
          """,UUID.class,actor,op,scope.conversation(),scope.lineage(),scope.visibility(),kind).isEmpty())
        throw NOT_FOUND.failure();
      var prior=db.queryForList("select id from lab_typed where actor=? and operation=?",UUID.class,actor,op);
      if(!prior.isEmpty()) return prior.getFirst();
      UUID mid=UUID.randomUUID();
      db.update("""
          with n as (insert into lab_stream values(?,1) on conflict(conversation_id)
            do update set seq=lab_stream.seq+1 returning seq)
          insert into lab_typed(id,actor,operation,conversation_id,seq) select ?,?,?,?,seq from n
          """,scope.conversation(),mid,actor,op,scope.conversation());
      if("VOICE".equals(kind))
        db.update("update candidate_typed_operation set expires_at='infinity' where actor=? and operation=?",actor,op);
      if("GROUP".equals(row.type())) {
        db.update("""
            insert into lab_audience select ?,p.user_id,p.id,p.visibility_revision
            from group_candidate_membership_periods p join conversation_members cm
              on cm.user_id=p.user_id and cm.conversation_id=p.conversation_id
            where p.conversation_id=? and p.ended_at is null and cm.status='ACTIVE'
            """,mid,scope.conversation());
      } else {
        db.update("""
            insert into lab_audience select ?,case when g.actor_is_low then p.account_low else p.account_high end,
              g.id,d.history_revision from nexa_relationship_candidate.direct_authority_grants g
            join nexa_relationship_candidate.relationship_pairs p on p.id=g.pair_id
            join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=p.id
              and d.actor_is_low=g.actor_is_low and d.history_visible and d.metadata_visible
            where g.conversation_id=? and g.lifecycle='ACTIVE'
            """,mid,scope.conversation());
      }
      return mid;
    });
    return ok(read(auth,scope,message,false));
  }

  private Object read(Authentication auth,Target scope,UUID mid,boolean audio) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      var db=host.storage();
      String from="""
           from lab_typed x join lab_audience a on a.message=x.id
           join candidate_typed_operation o on o.actor=x.actor and o.operation=x.operation
           where a.viewer=? and a.lineage=? and a.visibility=? and x.conversation_id=? and x.id=?
          """;
      if(unified && new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db)
          .queryForList("select id from ("+RecipientProgress.visible(row)+") v where v.id=:mid",
              RecipientProgress.params(actor,row).addValue("mid",mid),UUID.class).isEmpty()) throw NOT_FOUND.failure();
      Object[] bind={actor,scope.lineage(),scope.visibility(),scope.conversation(),mid};
      if(audio) return (Object)db.queryForList("select o.content "+from+
          " and o.kind='VOICE' and encode(sha256(o.content),'hex')=o.fingerprint",byte[].class,bind)
          .stream().findFirst().orElseThrow(NOT_FOUND::failure);
      String identity="x.seq::text,x.created_at";
      if (serving) {
        String table="GROUP".equals(row.type())?"group_candidate_text_messages":"direct_text_messages";
        from=from.replace("where a.viewer", "join "+table+
            " canonical on canonical.id=x.id and canonical.conversation_id=x.conversation_id where a.viewer");
        identity="canonical.server_sequence::text as seq,canonical.created_at";
      }
      var detail=db.queryForList("select x.id,"+identity+",o.kind,o.latitude,o.longitude,o.accuracy,"+
          "case when o.kind='VOICE' then o.fingerprint end as sha256 "+from,bind)
          .stream().findFirst().orElseThrow(NOT_FOUND::failure);
      if(serving) detail.put("created_at",((java.sql.Timestamp)detail.get("created_at")).toInstant());
      return detail;
    });
  }

  @GetMapping("/typed")
  ResponseEntity<?> timeline(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@RequestParam(defaultValue="0") String before) {
    var scope=target(room,lineage,revision);
    long limit=decimal(before);
    if(unified) return canonicalPage(auth,scope,limit,true);
    return ok(host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->
        host.storage().queryForList("""
          select x.id,x.seq::text as sequence,x.created_at,o.kind from lab_typed x
          join lab_audience a on a.message=x.id join candidate_typed_operation o
            on o.actor=x.actor and o.operation=x.operation
          where a.viewer=? and a.lineage=? and a.visibility=? and x.conversation_id=? and x.seq<?
          order by x.seq desc limit 50
          """,actor,scope.lineage(),scope.visibility(),scope.conversation(),limit==0?Long.MAX_VALUE:limit)));
  }

  @GetMapping("/typed/{message}")
  ResponseEntity<?> detail(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message) {
    return ok(read(auth,target(room,lineage,revision),id(message),false));
  }

  VoiceCandidate.Metadata voiceMetadata(Authentication auth,String room,String lineage,String revision,String message,String digest) {
    var scope=target(room,lineage,revision);
    var audio=(byte[])read(auth,scope,id(message),true);
    return VoiceCandidate.verify("audio/wav",audio,digest,codec);
  }

  @GetMapping("/typed/{message}/audio")
  ResponseEntity<?> play(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("audio/wav"))
        .body((byte[])read(auth,target(room,lineage,revision),id(message),true));
  }

  // Internal only. Only expose a single authoritative sequence.
  @GetMapping("/snapshot")
  ResponseEntity<?> snapshot(Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision) {
    var scope=target(room,lineage,revision);
    if(!unified) throw NOT_FOUND.failure();
    return canonicalPage(auth,scope,0,false);
  }

  @GetMapping("/history/{message}/stream/{upload}")
  ResponseEntity<org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody> stream(
      Authentication auth,@PathVariable String room,@PathVariable String lineage,
      @PathVariable String revision,@PathVariable String message,@PathVariable String upload){
    var scope=target(room,lineage,revision);
    var mid=id(message);
    var file=id(upload);
    var info=media.projection(auth,scope,mid).stream().filter(f->file.equals(f.id())).findFirst()
        .orElseThrow(NOT_FOUND::failure);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentLength(info.length())
        .contentType(MediaType.APPLICATION_OCTET_STREAM).body(out->{
          for(int offset=0;offset<info.length();offset+=65536){
            byte[] data;
            try {data=media.chunk(auth,scope,mid,file,offset);}
            catch(RuntimeException denied){return;}
            if(data.length!=Math.min(65536,info.length()-offset)) return;
            out.write(data);
            out.flush();
          }
        });
  }

  void requireType(Authentication auth,Target scope,String type) {
    if (!wireTrial) throw NOT_FOUND.failure();
    host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      if (!row.type().equals(type)) throw NOT_FOUND.failure();
      return true;
    });
  }

  private ResponseEntity<?> canonicalPage(Authentication auth,Target scope,long before,boolean typedOnly) {
    return ok(canonicalRows(auth, scope, before, typedOnly, null));
  }

  TimelinePage replay(Authentication auth, Replay request, UUID generation) {
    if (!wireTrial || request.after()<0) throw NOT_FOUND.failure();
    Target scope=request.scope();
    return new TimelinePage("timeline.page",generation,request.subscription(),scope.conversation(),
        scope.lineage(),Long.toString(scope.visibility()),canonicalRows(auth,scope,0,false,request.after()));
  }

  List<Map<String,Object>> canonicalRows(Authentication auth,Target scope,long before,
      boolean typedOnly,Long after) {
    return host.withScope(auth,scope.conversation(),scope.lineage(),scope.visibility(),(actor,row)->{
      boolean group="GROUP".equals(row.type());
      String table=group?"group_candidate_text_messages":"direct_text_messages";
      String links=group?"candidate_group_reply":"candidate_direct_reply";
      String kind=group?"'TEXT'":"coalesce(to_jsonb(m)->'media_items'->0->>'mediaType','TEXT')";
      var sql=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(host.storage());
      var rows=sql.queryForList("with visible as ("+RecipientProgress.visible(row)+") "+
          "select m.id,m.server_sequence::text as sequence,m.created_at,m.sender_id=:actor own,"+
          "coalesce(k.kind,"+kind+") kind,parent.id quote,'canonical' lane from visible v join "+table+
          " m on m.id=v.id left join premium_kinds k on k.mid=m.id left join "+links+
          " l on l.child=m.id left join visible parent on parent.id=l.parent "+
          "where (:before=0 or m.server_sequence<:before) "+(typedOnly?"and k.kind in ('LOCATION','VOICE') ":"")+
          (after==null ? "order by m.server_sequence desc limit 50"
              : "and m.server_sequence>:after order by m.server_sequence asc limit 16"),
          RecipientProgress.params(actor,row).addValue("before",before).addValue("after",after));
      if(serving) for(var item:rows) {
        item.put("created_at",((java.sql.Timestamp)item.get("created_at")).toInstant());
        item.put("kind",ServingTimeline.canonicalKind(item.get("kind").toString()));
      }
      return rows;
    });
  }
}
