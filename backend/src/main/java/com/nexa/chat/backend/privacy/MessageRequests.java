package com.nexa.chat.backend.privacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.nexa.chat.backend.messaging.CombinedDirectBackend.VerifiedCaller;
import com.nexa.chat.backend.messaging.DirectMessagingService.AccountPair;
import com.nexa.chat.backend.security.TransactionSessionFence;
import java.util.*;
import java.time.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.jdbc.core.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import static com.nexa.chat.backend.privacy.ContactsFailure.*;

@RestController
@Profile("serving-candidate & !production & !prod")
@ConditionalOnProperty(name={"nexa.package2.requests.enabled","nexa.package2.isolated","nexa.premium.serving.enabled"}, havingValue="true")
@RequestMapping("/api/v1/message-requests")
final class MessageRequests {
  // No production defaults. The owner policy must supply limits, reciprocal behavior and
  // consent direction. Consent writes participate in this transaction or fail it.
  interface Policy {
    Duration ttl();
    default void checkNewConsent(Row request) {}
    default void bindConsent(Row request) {}
    void authorizeSend(UUID actor, UUID recipient, List<Row> previous);
    boolean unread(Row row);
    Duration cooldown(Row previous, UUID sender);
    Set<UUID> consentActors(UUID sender, UUID recipient);
  }
  record Row(UUID id,UUID sender,UUID recipient,long revision,String status,Instant created,Instant expires,Instant decided) {
    AccountPair pair(){return ordered(sender,recipient);}
    boolean member(UUID actor){return sender.equals(actor)||recipient.equals(actor);}
  }
  record View(UUID id,UUID sender,UUID recipient,long revision,String status,boolean unread){}
  record Page(List<View> items, UUID nextCursor){}
  private static final String TABLE="p2_message_requests";
  private static final RowMapper<Row> MAP=(rs,n)->new Row(rs.getObject("request_id",UUID.class),
      rs.getObject("sender",UUID.class),rs.getObject("recipient",UUID.class),rs.getLong("revision"),
      rs.getString("state"),rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("expires_at").toInstant(),
      rs.getTimestamp("decided_at")==null?null:rs.getTimestamp("decided_at").toInstant());
  private final JdbcTemplate db;
  private final RelationshipPairFence pairs;
  private final TransactionSessionFence sessions;
  private final RelationshipAuthority authority;
  private final PostgresRelationshipWriter writer;
  private final TransactionTemplate tx;
  private final Policy policy;
  MessageRequests(JdbcTemplate db, PlatformTransactionManager manager, TransactionSessionFence sessions,
      RelationshipAuthority authority, PostgresRelationshipWriter writer, Policy policy) {
    this.db=db; this.sessions=sessions; this.authority=authority; this.writer=writer; this.policy=policy;
    pairs=new RelationshipPairFence(db);
    tx=new TransactionTemplate(manager);
    tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    if(policy.ttl().toMillis()<1) throw new IllegalArgumentException();
  }
  static AccountPair ordered(UUID a,UUID b) {
    if(a.equals(b)) throw NOT_FOUND.error();
    return a.toString().compareTo(b.toString())<0 ? new AccountPair(a,b):new AccountPair(b,a);
  }
  private static VerifiedCaller verified(Authentication auth) {
    var a=VerifiedCaller.fromAuthentication(auth);
    if(a==null)throw UNAUTHENTICATED.error();
    return a;
  }
  private void session(VerifiedCaller actor) {
    if(!actor.withinTokenLifetime()||!sessions.lockCurrentSession(actor.userId(),actor.sessionId())
        || !actor.withinTokenLifetime())throw UNAUTHENTICATED.error();
  }
  private boolean allowed(VerifiedCaller actor,AccountPair pair){
    var v=authority.decide(actor,new RelationshipAuthority.Query(pair,RelationshipAuthority.Purpose.DISCOVER,null,null)).verdict();
    if(v==RelationshipAuthority.Verdict.UNAVAILABLE)throw UNAVAILABLE.error();
    return v==RelationshipAuthority.Verdict.ALLOWED;
  }
  private Row find(UUID id){
    return db.query("select * from "+TABLE+" where request_id=? and not retired",MAP,id)
        .stream().findFirst().orElseThrow(NOT_FOUND::error);
  }
  private View project(UUID actor, Row row){
    if(!row.member(actor))throw NOT_FOUND.error();
    boolean expired=row.status().equals("PENDING") && db.queryForObject(
        "select clock_timestamp()>=expires_at from p2_message_requests where request_id=?",Boolean.class,row.id());
    return new View(row.id(),row.sender(),row.recipient(),row.revision()+(expired?1:0),
        expired?"EXPIRED":row.status(),!expired && actor.equals(row.recipient()) &&
        row.status().equals("PENDING") && policy.unread(row));
  }
  private static UUID uuid(JsonNode body,String field) {
    if(body==null || body.size()!=2 || !body.path(field).isTextual()) throw INVALID_REQUEST.error();
    String text=body.path(field).textValue();
    try {
      var id=UUID.fromString(text);
      if(id.toString().equals(text))return id;
    } catch(IllegalArgumentException ignored){}
    throw INVALID_REQUEST.error();
  }
  @PostMapping
  ResponseEntity<View> send(Authentication auth,@RequestBody JsonNode body){
    return ok(command(verified(auth),uuid(body,"operationId"),uuid(body,"recipientId"),"SEND",0));
  }
  @PostMapping("/{id}/{action:accept|reject}")
  ResponseEntity<View> decide(Authentication auth,@PathVariable UUID id,@PathVariable String action,@RequestBody JsonNode body){
    var revision=body.path("expectedRevision");
    if(!revision.isIntegralNumber()||!revision.canConvertToLong()||revision.longValue()<1) throw INVALID_REQUEST.error();
    return ok(command(verified(auth),uuid(body,"operationId"),id,action.equals("accept")?"ACCEPTED":"REJECTED",revision.longValue()));
  }
  View command(VerifiedCaller actor,UUID op,UUID target,String action,long revision){
    return tx.execute(t->{
      UUID user=actor.userId();
      boolean send=action.equals("SEND");
      var pair=send?ordered(user,target):find(target).pair();
      pairs.lock(List.of(pair));
      pairs.lockClientKey(user,op);
      session(actor);
      if(!send && !find(target).recipient().equals(user))throw NOT_FOUND.error();
      if(!allowed(actor,pair))throw NOT_FOUND.error();
      String fp=action+"/"+target+"/"+revision;
      var replay=db.query("select fingerprint,request_id from p2_request_operations where actor=? and operation=?",
          (rs,n)->{
            if(!fp.equals(rs.getString(1)))throw CONFLICT.error();
            return rs.getObject(2,UUID.class);
          },user,op);
      if(!replay.isEmpty())return project(user,find(replay.getFirst()));
      UUID id=target;
      if(send){
        db.update("""
            update p2_message_requests set state='EXPIRED',revision=revision+1,decided_at=expires_at
            where least(sender,recipient)=? and greatest(sender,recipient)=? and state='PENDING'
              and not retired and expires_at<=clock_timestamp()
            """,pair.low(),pair.high());
        var previous=db.query("""
            select * from p2_message_requests where least(sender,recipient)=? and greatest(sender,recipient)=?
              and not retired order by created_at desc,request_id desc limit 1
            """,MAP,pair.low(),pair.high());
        policy.authorizeSend(user,target,previous);
        if(!previous.isEmpty()){
          Row last=previous.getFirst();
          if(last.status().equals("PENDING") || last.status().equals("ACCEPTED")) throw CONFLICT.error();
          Duration delay=policy.cooldown(last,user);
          if(delay==null || delay.isNegative())throw UNAVAILABLE.error();
          if(db.queryForObject("""
              select clock_timestamp()<decided_at+?*interval '1 millisecond'
              from p2_message_requests where request_id=?
              """,Boolean.class,delay.toMillis(),last.id()))throw CONFLICT.error();
        }
        id=UUID.randomUUID();
        db.update("""
            insert into p2_message_requests(request_id,sender,recipient,state,expires_at)
            values(?,?,?,'PENDING',statement_timestamp()+?*interval '1 millisecond')
            """,id,user,target,policy.ttl().toMillis());
      }else{
        if(db.update("""
            update p2_message_requests set state=?,revision=revision+1,decided_at=clock_timestamp()
            where request_id=? and recipient=? and revision=? and state='PENDING' and not retired
              and expires_at>clock_timestamp()
            """,action,id,user,revision)!=1)throw CONFLICT.error();
        if(action.equals("ACCEPTED")){
          Row request=find(id);
          policy.checkNewConsent(request);
          var actors=policy.consentActors(request.sender(),request.recipient());
          if(actors==null || actors.isEmpty() || !Set.of(pair.low(),pair.high()).containsAll(actors))
            throw UNAVAILABLE.error();
          // Use the existing writer, including grant retirement. Never infer a friendship or OPEN.
          for(UUID direction:List.of(pair.low(),pair.high())) {
            if(!actors.contains(direction))continue;
            writer.grantConsent(pair,direction);
            if(!db.queryForObject("""
                select exists(select from nexa_relationship_candidate.direct_consents c
                  join nexa_relationship_candidate.relationship_pairs p on p.id=c.pair_id
                  where p.account_low=? and p.account_high=? and c.actor_is_low=?
                  and not exists(select from nexa_relationship_candidate.user_blocks b where b.pair_id=p.id))
                """,Boolean.class,pair.low(),pair.high(),direction.equals(pair.low())))throw UNAVAILABLE.error();
          }
          policy.bindConsent(request);
          session(actor);
          if(!allowed(actor,pair))throw NOT_FOUND.error();
        }
      }
      db.update("insert into p2_request_operations(actor,operation,fingerprint,request_id) values(?,?,?,?)",user,op,fp,id);
      return project(user,find(id));
    });
  }
  @GetMapping("/{id}")
  ResponseEntity<View> get(Authentication auth,@PathVariable UUID id){
    return detail(verified(auth),id);
  }
  ResponseEntity<View> detail(VerifiedCaller actor,UUID id){
    return tx.execute(t->{
      var row=find(id);
      pairs.lock(List.of(row.pair()));
      session(actor);
      if(!row.member(actor.userId()) || !allowed(actor,row.pair()))throw NOT_FOUND.error();
      var current=find(id);
      var response=ResponseEntity.ok().cacheControl(CacheControl.noStore())
          .header("X-Request-Created-At",current.created().toString())
          .header("X-Request-Expires-At",current.expires().toString());
      if ("REJECTED".equals(current.status())) {
        response.header("X-Request-Rejected-At",current.decided().toString());
        response.header("X-Request-Resend-At",current.decided().plus(policy.cooldown(current,current.sender())).toString());
      }
      return response.body(project(actor.userId(),current));
    });
  }
  enum Direction{INCOMING,OUTGOING}
  @GetMapping
  ResponseEntity<Page> list(Authentication auth,@RequestParam Direction direction,
      @RequestParam(defaultValue="20") int limit,@RequestParam(required=false) UUID cursor){
    if(limit<1||limit>50)throw INVALID_REQUEST.error();
    var actor=verified(auth);
    return ok(scan(limit,window->tx.execute(t->{
      String side=direction==Direction.INCOMING?"recipient":"sender";
      String q="select * from "+TABLE+" where not retired and "+side+"=?";
      List<Object> params=new ArrayList<>();
      params.add(actor.userId());
      Row anchor=null;
      if(cursor!=null){
        anchor=find(cursor);
        if(!(direction==Direction.INCOMING?anchor.recipient():anchor.sender()).equals(actor.userId()))throw NOT_FOUND.error();
        q+=" and (created_at,request_id)<(select created_at,request_id from "+TABLE+" where request_id=?)";
        params.add(cursor);
      }
      params.add(window);
      var rows=db.query(q+" order by created_at desc,request_id desc limit ?",MAP,params.toArray());
      var scope=new ArrayList<>(rows);
      if(anchor!=null)scope.add(anchor);
      pairs.lock(scope.stream().map(Row::pair).toList());
      session(actor);
      RelationshipAccountFence.lockForRead(db,scope.stream().flatMap(r->
          java.util.stream.Stream.of(r.sender(),r.recipient())).toList());
      if(anchor!=null && !allowed(actor,find(cursor).pair()))throw NOT_FOUND.error();
      var out=new ArrayList<View>();
      UUID next=null;
      for(var row:rows){
        if(!allowed(actor,row.pair()))continue;
        if(out.size()==limit){next=out.getLast().id();break;}
        out.add(project(actor.userId(),find(row.id())));
      }
      return next==null && rows.size()==window ? null : new Page(out,next);
    })));
  }
  // Retry with a larger prefix in a fresh transaction so hidden rows never become
  // cursors and pair locks are always acquired together before the session fence.
  static Page scan(int limit, java.util.function.IntFunction<Page> query){
    for(int window=limit+1;;window=Math.min(1024,window*2)){
      Page page=query.apply(window);
      if(page!=null)return page;
      if(window>=1024)throw UNAVAILABLE.error();
    }
  }
  private static <T> ResponseEntity<T> ok(T value){
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
  }
  @ExceptionHandler(MessageRequestPolicy.Throttled.class)
  ResponseEntity<?> limited(){
    return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).body(
        Map.of("code","RATE_LIMITED","message","Request limit reached","requestId",UUID.randomUUID()));
  }
  @ExceptionHandler(Problem.class)
  ResponseEntity<?> failure(Problem e){
    return ResponseEntity.status(e.failure.status).cacheControl(CacheControl.noStore()).body(
        Map.of("code",e.failure.code(),"message",e.failure==CONFLICT?"Request conflict":e.failure.message,"requestId",UUID.randomUUID()));
  }
  @ExceptionHandler({DataAccessException.class,TransactionException.class})
  ResponseEntity<?> unavailable(){return failure(UNAVAILABLE.error());}
}
