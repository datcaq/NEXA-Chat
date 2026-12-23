package com.nexa.chat.backend.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.*;
import javax.net.ssl.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.bind.annotation.*;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import static com.nexa.chat.backend.messaging.PackageCalls.*;

/** Private loopback lab. Never pass a client identity or room name through to the SFU. */
@RestController
@Profile("serving-candidate & !prod & !production")
@ConditionalOnProperty(name={"nexa.package2.sfu.enabled","nexa.package2.calls.enabled",
    "nexa.package2.isolated","nexa.premium.serving.enabled"},havingValue="true")
final class IsolatedSfu {
  private final PackageCalls calls;
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final String issuer;
  private final byte[] secret;
  private final HttpClient client;
  private static final String HOST="nexa-stage.test:446";

  IsolatedSfu(PackageCalls calls,InboxCandidateController inbox,ObjectMapper json,PlatformTransactionManager manager) throws Exception{
    this.calls=calls;this.json=json;this.db=inbox.host().storage();tx=new TransactionTemplate(manager);
    issuer=Files.readString(Path.of("/run/secrets/sfu-id")).strip();
    secret=Files.readAllBytes(Path.of("/run/secrets/sfu-key"));
    if(secret.length<32||issuer.isBlank())throw new IllegalArgumentException();
    KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());
    trust.load(null,null);
    try(var stream=Files.newInputStream(Path.of("/run/secrets/sfu-ca"))){
      trust.setCertificateEntry("lab",CertificateFactory.getInstance("X.509").generateCertificate(stream));
    }
    var factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    factory.init(trust);
    var context=SSLContext.getInstance("TLS");
    context.init(null,factory.getTrustManagers(),null);
    client=HttpClient.newBuilder().sslContext(context).connectTimeout(Duration.ofSeconds(2)).build();
  }
  private String sign(String subject,Map<String,Object> grants,Instant until) {
    try{
      var jwt=new SignedJWT(new JWSHeader(JWSAlgorithm.HS256),new JWTClaimsSet.Builder()
          .issuer(issuer).subject(subject).jwtID(UUID.randomUUID().toString())
          .expirationTime(Date.from(until)).claim("video",grants).build());
      jwt.sign(new MACSigner(secret));
      return jwt.serialize();
    }catch(JOSEException error){throw UNAVAILABLE.failure();}
  }
  record Input(UUID operationId,UUID callId,Action action,Mode mode){}
  @GetMapping("/api/v1/groups/{room}/calls")
  ResponseEntity<?> invitation(Authentication auth,@PathVariable UUID room,@RequestHeader("X-Membership-Period") UUID period,
      @RequestHeader("X-Visibility-Revision") long revision) {
    var result=calls.admitted(auth,new Binding(room,period,revision),calls.ledger()::groupInvitation);
    return ok(Map.of("callId",result.id(),"state",result.state(),"mode",result.mode(),"revision",result.revision()));
  }

  @PostMapping("/api/v1/groups/{room}/calls")
  ResponseEntity<?> change(Authentication auth,@PathVariable UUID room,@RequestHeader("X-Membership-Period") UUID period,
      @RequestHeader("X-Visibility-Revision") long revision,@RequestBody Input body){
    Binding binding=new Binding(room,period,revision);
    if(body.action()==null || !Set.of(Action.INVITE,Action.JOIN,Action.LEAVE,Action.HANGUP,Action.CANCEL).contains(body.action()))
      throw INVALID_REQUEST.failure();
    var result=calls.admitted(auth,binding,a->{
      if(!a.group())throw NOT_FOUND.failure();
      return calls.ledger().apply(a,new Command(body.operationId(),body.callId(),body.action(),body.mode()),30);
    });
    return ok(Map.of("callId",result.id(),"state",result.state(),"revision",result.revision()));
  }
  private static ResponseEntity<?> ok(Object value){
    return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(value);
  }
  @PostMapping("/api/v1/groups/{room}/calls/{call}/admission")
  ResponseEntity<?> issue(Authentication auth,@PathVariable UUID room,@PathVariable UUID call,
      @RequestHeader("X-Membership-Period") UUID period,@RequestHeader("X-Visibility-Revision") long revision){
    var jwt=DirectVerifiedPrincipal.from(auth);
    return calls.admitted(auth,new Binding(room,period,revision),a->{
      if(!a.group())throw NOT_FOUND.failure();
      calls.ledger().lock(room);
      if(!live(a,call))throw NOT_FOUND.failure();
      // A signed, room-specific control request distinguishes a missing room
      // from an unavailable upstream. Proxy failures must not mint new leases.
      if(!control(call,null,false))throw UNAVAILABLE.failure();
      if(!live(a,call))throw NOT_FOUND.failure();
      Instant until=db.queryForObject("""
          select least(absolute_expires_at,clock_timestamp()+interval '20 seconds',?::timestamptz)
          from nexa_auth_candidate.sessions where id=? and user_id=? and revoked_at is null
          """,java.sql.Timestamp.class,java.sql.Timestamp.from(jwt.expiresAt()),a.session(),a.user()).toInstant();
      if(!until.isAfter(Instant.now()))throw UNAUTHENTICATED.failure();
      var ids=db.queryForList("""
          insert into p2_sfu_admission(call_id,actor,identity_id,valid_until) values(?,?,?,?)
          on conflict(call_id,actor) do update set valid_until=greatest(p2_sfu_admission.valid_until,excluded.valid_until)
          where p2_sfu_admission.attempts=0 and not p2_sfu_admission.done
          returning identity_id
          """,UUID.class,call,a.user(),UUID.randomUUID(),java.sql.Timestamp.from(until));
      if(ids.size()!=1)throw NOT_FOUND.failure();
      UUID id=ids.getFirst();
      String token=sign(id.toString(),Map.of("roomJoin",true,"room",call.toString(),
          "canPublish",true,"canSubscribe",true,"canPublishData",false),until);
      return ok(Map.of("room",call,"participant",id,"url","wss://"+HOST,"token",token,"expires",until.toEpochMilli()));
    });
  }
  private boolean live(Actor actor,UUID call){
    if(!calls.ledger().participates(call,actor))return false;
    var hosts=db.query("""
      select p.actor,p.session_id,p.lineage,p.visibility from p2_call c join p2_participant p on p.call_id=c.id and p.actor=c.initiator where c.id=? and c.lane='GROUP' and c.state='ACCEPTED' and c.room=? and c.ended is null and p.departed is null
      """,(rs,i)->new Actor(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),new Binding(actor.binding().room(),rs.getObject(3,UUID.class),rs.getLong(4)),true),call,actor.binding().room());
    return hosts.size()==1 && calls.ledger().current(hosts.getFirst());
  }
  private boolean control(UUID call,UUID identity,boolean room){
    String action=identity==null?"ListParticipants":room?"DeleteRoom":"RemoveParticipant";
    String jwt=sign("reconciler",room?Map.of("roomCreate",true):Map.of("roomAdmin",true,"room",call.toString()),
        Instant.now().plusSeconds(20));
    try{
      String data=json.writeValueAsString(room||identity==null?Map.of("room",call):Map.of("room",call,"identity",identity));
      var request=HttpRequest.newBuilder(URI.create("https://"+HOST+"/twirp/livekit.RoomService/"+action))
          .timeout(Duration.ofSeconds(3)).header("Authorization","Bearer "+jwt).header("Content-Type","application/json")
          .POST(HttpRequest.BodyPublishers.ofString(data)).build();
      var result=client.send(request,HttpResponse.BodyHandlers.ofString());
      return result.statusCode()==200 || result.statusCode()==404 &&
          "not_found".equals(json.readTree(result.body()).path("code").asText());
    }catch(InterruptedException interrupted){Thread.currentThread().interrupt();return false;}
    catch(java.io.IOException unavailable){return false;}
  }
  private record Claim(int ticket,boolean close){}
  record Task(UUID call,UUID id,Actor actor,boolean owner){}
  @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000,initialDelay=3000)
  void reconcile(){
    var tasks=db.query("""
      select d.call_id,d.identity_id,c.room,p.actor,p.session_id,p.lineage,p.visibility,p.actor=c.initiator as owner
      from p2_sfu_admission d join p2_call c on c.id=d.call_id join p2_participant p on p.call_id=d.call_id and p.actor=d.actor
      where d.retry_at<=clock_timestamp() and not d.done order by d.retry_at limit 32
      """,(rs,i)->new Task(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
        new Actor(rs.getObject(4,UUID.class),rs.getObject(5,UUID.class),
        new Binding(rs.getObject(3,UUID.class),rs.getObject(6,UUID.class),rs.getLong(7)),true),rs.getBoolean(8)));
    for(var task:tasks){
      Claim claim=tx.execute(status->{
        var a=task.actor();calls.ledger().lock(a.binding().room());
        if(db.update("""
          update p2_sfu_admission set retry_at=clock_timestamp()+interval '2 seconds'
          where identity_id=? and retry_at<=clock_timestamp() and not done
          """,task.id())!=1 || live(a,task.call()))return null;
        if(task.owner())db.update("""
          update p2_call set state='ENDED',ended=greatest(started,answered,clock_timestamp()),revision=revision+1
          where id=? and ended is null
          """,task.call());
        else db.update("update p2_participant set departed=clock_timestamp() where call_id=? and actor=? and departed is null",
            task.call(),a.user());
        int ticket=db.queryForObject("""
          update p2_sfu_admission set attempts=attempts+1,retry_at=clock_timestamp()+interval '8 seconds'
          where identity_id=? returning attempts
          """,Integer.class,task.id());
        return new Claim(ticket,db.queryForObject("select ended is not null from p2_call where id=?",Boolean.class,task.call()));
      });
      if(claim==null)continue;
      boolean success=control(task.call(),task.id(),claim.close());
      // Do not overwrite a newer claim if a stalled replica eventually returns.
      int delay=success?2:Math.min(16,1<<Math.min(4,claim.ticket()));
      db.update("""
        update p2_sfu_admission set retry_at=clock_timestamp()+make_interval(secs=>?),done=(? and valid_until+interval '10 seconds'<clock_timestamp()),
        last_ok=? where identity_id=? and attempts=? and not done
        """,delay,success,success,task.id(),claim.ticket());
    }
  }
  @ExceptionHandler(DirectRestErrors.Failure.class)
  ResponseEntity<?> denied(DirectRestErrors.Failure failure){return failure.error().response();}
}
