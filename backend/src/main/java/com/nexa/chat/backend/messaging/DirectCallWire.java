package com.nexa.chat.backend.messaging;

import com.fasterxml.jackson.databind.*;
import com.nexa.chat.backend.privacy.PostgresRelationshipReader;
import com.nexa.chat.backend.privacy.RelationshipAuthority;
import com.nexa.chat.backend.privacy.RelationshipPrivacy;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.springframework.security.core.Authentication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import static com.nexa.chat.backend.messaging.PackageCalls.*;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

@Component
@Profile("serving-candidate & !prod & !production")
@ConditionalOnProperty(name={"nexa.package2.calls.enabled","nexa.package2.isolated","nexa.premium.serving.enabled"},havingValue="true")
final class DirectCallWire {
  private final PackageCalls calls;
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final SecretKeySpec key;
  private final SecureRandom random=new SecureRandom();
  private final TurnLease turn;
  private final org.springframework.transaction.support.TransactionTemplate tx;
  record Channel(Binding binding,UUID gen,UUID sub){}
  record Listener(Channel channel,UUID user,UUID session){}
  record Poll(Channel channel){}
  private static final Set<String> MEDIA=Set.of("OFFER","ANSWER","ICE");
  DirectCallWire(org.springframework.transaction.PlatformTransactionManager manager,PackageCalls calls,InboxCandidateController inbox,ObjectMapper json,
      @org.springframework.beans.factory.annotation.Value("${nexa.package2.calls.key}") String file,
      @org.springframework.beans.factory.annotation.Value("${nexa.package2.calls.turn}") String turnFile,
      @org.springframework.beans.factory.annotation.Value("${nexa.package2.calls.stun}") String stun,
      @org.springframework.beans.factory.annotation.Value("${nexa.package2.calls.turns}") String turns) throws Exception {
    tx=new org.springframework.transaction.support.TransactionTemplate(manager);
    this.calls=calls;this.db=inbox.host().storage();this.json=json;
    byte[] raw=Files.readAllBytes(Path.of(file));
    if(raw.length!=32)throw new IllegalArgumentException();
    key=new SecretKeySpec(raw,"AES");
    turn=new TurnLease(List.of(java.net.URI.create(stun),java.net.URI.create(turns)),
        Files.readAllBytes(Path.of(turnFile)),Clock.systemUTC(),Duration.ofSeconds(90),this::charge);
  }
  private boolean charge(UUID user,UUID session,UUID call){
    return db.update("""
        update p2_call_route set
          caller_lease=case when caller=? then clock_timestamp() else caller_lease end,
          peer_lease=case when peer=? then clock_timestamp() else peer_lease end
        where call_id=? and ((caller=? and caller_sid=? and (caller_lease is null or caller_lease<clock_timestamp()-interval '5 seconds'))
          or (peer=? and peer_sid=? and (peer_lease is null or peer_lease<clock_timestamp()-interval '5 seconds')))
        """,user,user,call,user,session,user,session)==1;
  }
  private byte[] crypt(UUID event,byte[] body,boolean encrypt){
    try{
      Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
      byte[] iv=encrypt?new byte[12]:Arrays.copyOf(body,12);
      if(encrypt)random.nextBytes(iv);
      aes.init(encrypt?Cipher.ENCRYPT_MODE:Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,iv));
      aes.updateAAD(event.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
      if(!encrypt)return aes.doFinal(body,12,body.length-12);
      var out=aes.doFinal(body);
      return java.nio.ByteBuffer.allocate(12+out.length).put(iv).put(out).array();
    }catch(Exception failure){throw UNAVAILABLE.failure();}
  }
  private static Actor actor(Listener l){return new Actor(l.user(),l.session(),l.channel().binding(),false);}
  private static Listener source(Actor a,Channel ch){
    if(a.group())throw NOT_FOUND.failure();
    return new Listener(ch,a.user(),a.session());
  }
  private List<Listener> listeners(UUID room){
    return db.query("""
      select * from p2_call_channel where room=? and disconnected_at is null and touched>clock_timestamp()-interval '10 seconds'
      """,(rs,i)->new Listener(new Channel(new Binding(room,rs.getObject("lineage",UUID.class),rs.getLong("visibility")),
      rs.getObject("generation",UUID.class),rs.getObject("subscription",UUID.class)),rs.getObject("actor",UUID.class),
      rs.getObject("sid",UUID.class)),room);
  }
  // Only resolve the other endpoint of the already fenced pair. No grant is issued here.
  private Listener foreground(Listener me, UUID call) {
    var room=me.channel().binding().room();
    if (!listeners(room).contains(me)) throw NOT_FOUND.failure();
    if (call!=null) {
      // A caller can cancel during a recipient network handoff, even without a live socket.
      var reserved=db.query("""
          select peer,peer_sid,peer_grant,peer_rev,peer_gen from p2_call_route
          where call_id=? and caller=? and caller_gen=? and caller_sub=? and peer_sub is null
          """,(rs,i)->new Listener(new Channel(new Binding(room,rs.getObject(3,UUID.class),rs.getLong(4)),
              rs.getObject(5,UUID.class),null),rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),
          call,me.user(),me.channel().gen(),me.channel().sub()).stream().findFirst().orElseThrow(NOT_FOUND::failure);
      if (!calls.ledger().current(actor(reserved))) throw NOT_FOUND.failure();
      return reserved;
    }
    var pair=new DirectMessageStore(db).findPair(room).orElseThrow(NOT_FOUND::failure);
    UUID user=me.user().equals(pair.low()) ? pair.high() : pair.low();
    var facts=new PostgresRelationshipReader(db).read(user,new RelationshipAuthority.Query(
        pair,RelationshipAuthority.Purpose.METADATA,null,null)).orElseThrow(NOT_FOUND::failure);
    if (!facts.metadataVisible() || !facts.historyVisible() || !(facts.activeFriendship() || facts.directionalConsent())
        || !RelationshipPrivacy.mayInteractDirect(facts.pair(),facts.lifecycle()==RelationshipAuthority.Lifecycle.ACTIVE))
      throw NOT_FOUND.failure();
    var grant=facts.grant().id();
    var target=db.query("""
        select f.sid,f.generation,d.history_revision from p2_foreground f
        join nexa_auth_candidate.sessions s on s.id=f.sid and s.user_id=f.actor
        join nexa_relationship_candidate.direct_authority_grants g on g.id=? and g.conversation_id=?
        join nexa_relationship_candidate.direct_disclosure_policies d on d.pair_id=g.pair_id and d.actor_is_low=g.actor_is_low
        where f.actor=? and f.expires_at>clock_timestamp() and f.touched>clock_timestamp()-interval '10 seconds'
          and s.revoked_at is null and s.absolute_expires_at>clock_timestamp()
        order by f.connected desc,f.generation limit 1
        """,(rs,i)->new Listener(new Channel(new Binding(room,grant,rs.getLong(3)),rs.getObject(2,UUID.class),null),
            user,rs.getObject(1,UUID.class)),grant,room,user)
        .stream().findFirst().orElseThrow(NOT_FOUND::failure);
    if(!calls.ledger().current(actor(target)))throw NOT_FOUND.failure();
    return target;
  }

  void incoming(Authentication auth, UUID gen, Set<UUID> delivered, java.util.function.Consumer<Object> emit) {
    var principal=DirectVerifiedPrincipal.from(auth);
    if(db.update("update p2_foreground set touched=clock_timestamp() where generation=? and sid=? and actor=?",
        gen,principal.sessionId(),principal.userId())!=1)throw UNAUTHENTICATED.failure();
    var pending=db.queryForList("""
        select c.id,c.room,r.peer_grant,r.peer_rev from p2_call_route r join p2_call c on c.id=r.call_id
        where r.peer=? and r.peer_sid=? and r.peer_sub is null
        and (c.state='RINGING' or (c.state='CANCELLED' and c.ended>clock_timestamp()-interval '30 seconds'))
        """,principal.userId(),principal.sessionId());
    for (var p:pending) {
      var b=new Binding((UUID)p.get("room"),(UUID)p.get("peer_grant"),(Long)p.get("peer_rev"));
      try {
        calls.admitted(auth,b,a->{
          calls.ledger().lock(b.room());
          expire(b.room());
          var rows=db.queryForList("""
              select e.event_id,e.operation,e.kind,e.seq,c.mode,c.initiator,c.deadline from p2_call_route r
              join p2_call c on c.id=r.call_id join p2_call_event e on e.call_id=c.id
              join p2_foreground f on f.sid=r.peer_sid and f.actor=r.peer
              where c.id=? and c.room=? and r.peer=? and r.peer_sid=? and f.generation=?
                and f.expires_at>clock_timestamp() and r.peer_sub is null
                and ((e.kind='INVITE' and c.state='RINGING' and c.deadline>clock_timestamp())
                  or (e.kind='CANCEL' and c.state='CANCELLED'))
              for share of f
              """,p.get("id"),b.room(),a.user(),a.session(),gen);
          for(var r:rows){
            UUID event=(UUID)r.get("event_id");
            if(delivered.contains(event))continue;
            if("INVITE".equals(r.get("kind")))calls.ledger().requireInitiator(a,(UUID)p.get("id"));
            var message=new LinkedHashMap<String,Object>(Map.of("type","call.incoming","kind",r.get("kind"),
                "mode",r.get("mode"),"callId",p.get("id"),"eventId",event,"operationId",r.get("operation"),
                "conversationId",b.room(),"authorityId",b.lineage(),"connectionGeneration",gen,"sender",r.get("initiator")));
            message.put("expiresAt",((java.sql.Timestamp)r.get("deadline")).toInstant().toString());
            message.put("revision",r.get("seq"));
            emit.accept(message);
            delivered.add(event);
          }
          return null;
        });
      } catch(DirectMessagingService.Rejected rejected) {
        if(rejected.failure()!=DirectMessagingService.Failure.DENIED) throw rejected;
      } catch(DirectRestErrors.Failure denied) {
        if(denied.error()!=NOT_FOUND && denied.error()!=MEMBERSHIP_CHANGED)throw denied;
      }
    }
  }

  private Listener peer(Listener me,UUID call){
    var list=listeners(me.channel().binding().room());
    if(list.size()!=2 || !list.contains(me))throw NOT_FOUND.failure();
    var other=list.getFirst().equals(me)?list.getLast():list.getFirst();
    if(!calls.ledger().current(actor(other)))throw NOT_FOUND.failure();
    if(call!=null && !Boolean.TRUE.equals(db.queryForObject("""
        select exists(select from p2_call_route r join p2_call c on c.id=r.call_id where call_id=? and c.room=? and r.pending_actor is null
          and ((caller_gen=? and peer_gen=? and caller_sub=? and peer_sub=?)
           or (peer_gen=? and caller_gen=? and peer_sub=? and caller_sub=?)))
        """,Boolean.class,call,me.channel().binding().room(),me.channel().gen(),other.channel().gen(),
        me.channel().sub(),other.channel().sub(),me.channel().gen(),other.channel().gen(),me.channel().sub(),other.channel().sub())))
      throw NOT_FOUND.failure();
    return other;
  }
  void online(DirectVerifiedPrincipal p,UUID gen) {
    db.update("""
        insert into p2_foreground(actor,sid,generation,expires_at) values(?,?,?,?)
        on conflict(sid) do update set generation=excluded.generation,expires_at=excluded.expires_at,
          touched=clock_timestamp(),connected=clock_timestamp() where p2_foreground.actor=excluded.actor
        """,p.userId(),p.sessionId(),gen,java.sql.Timestamp.from(p.expiresAt()));
  }

  void disconnected(UUID gen){
    db.update("delete from p2_foreground where generation=?",gen);
    db.update("""
        update p2_call_channel set disconnected_at=clock_timestamp()
        where generation=? and disconnected_at is null
        """,gen);
  }

  // Only restore pre-offer control state. Never resume an SDP exchange or copy media.
  private UUID resume(Actor a,Channel ch){
    var b=a.binding();
    var prior=db.queryForList("""
      select generation,subscription from p2_call_channel
      where room=? and actor=? and sid=? and lineage=? and visibility=? and generation<>?
        and disconnected_at between clock_timestamp()-interval '60 seconds' and clock_timestamp()
        and touched>=clock_timestamp()-interval '60 seconds'
      for update
      """,b.room(),a.user(),a.session(),b.lineage(),b.visibility(),ch.gen());
    if(prior.size()!=1)return null;
    var old=prior.getFirst();
    for(var other:listeners(b.room())){
      if(other.user().equals(a.user()) || !calls.ledger().current(actor(other)))continue;
      for(boolean caller:new boolean[]{true,false}){
        String side=caller?"caller":"peer",peer=caller?"peer":"caller";
        String sql="""
            update p2_call_route r set %1$s_gen=?,%1$s_sub=?
            from p2_call c where c.id=r.call_id and c.room=? and c.state='ACCEPTED'
              and r.phase=0 and r.%1$s=? and r.%1$s_sid=? and r.%1$s_gen=? and r.%1$s_sub=?
              and r.%2$s=? and r.%2$s_sid=? and r.%2$s_gen=? and r.%2$s_sub=?
              and (select count(*) from p2_participant p where p.call_id=c.id and p.departed is null
                   and ((p.actor=r.caller and p.session_id=r.caller_sid and p.lineage=r.caller_grant and p.visibility=r.caller_rev)
                     or (p.actor=r.peer and p.session_id=r.peer_sid and p.lineage=r.peer_grant and p.visibility=r.peer_rev)))=2
            returning r.call_id
            """.formatted(side,peer);
        var rebound=db.queryForList(sql,UUID.class,ch.gen(),ch.sub(),b.room(),a.user(),a.session(),old.get("generation"),old.get("subscription"),
            other.user(),other.session(),other.channel().gen(),other.channel().sub());
        if(!rebound.isEmpty())return rebound.getFirst();
      }
    }
    return null;
  }
  // A new negotiation needs two new socket bindings, even if only one network failed.
  // Old events remain in the operation ledger, but below the immutable replay floor.
  private UUID freshBinding(Actor a,Channel ch) {
    var room=a.binding().room();
    for(boolean caller:new boolean[]{true,false}){
      String side=caller?"caller":"peer",peer=caller?"peer":"caller";
      var both=db.query("""
        select r.call_id,h.actor,h.sid,h.lineage,h.visibility,h.disconnected_at is null
        from p2_call_route r join p2_call c on c.id=r.call_id
        join p2_call_channel h on h.room=c.room and h.actor=r.%2$s
        join p2_call_channel old on old.room=c.room and old.actor=r.%1$s
        where c.room=? and c.state='ACCEPTED' and c.ended is null and r.phase>0
          and old.fresh and h.fresh and old.actor=? and old.sid=? and old.lineage=? and old.visibility=?
          and old.generation=r.%1$s_gen and old.subscription=r.%1$s_sub and old.generation<>?
          and old.sid=r.%1$s_sid and old.lineage=r.%1$s_grant and old.visibility=r.%1$s_rev
          and h.generation=r.%2$s_gen and h.subscription=r.%2$s_sub
          and h.sid=r.%2$s_sid and h.lineage=r.%2$s_grant and h.visibility=r.%2$s_rev
          and old.disconnected_at between clock_timestamp()-interval '60 seconds' and clock_timestamp()
          and old.touched>clock_timestamp()-interval '60 seconds'
          and ((r.pending_actor is null and h.disconnected_at between clock_timestamp()-interval '60 seconds' and clock_timestamp())
            or (r.pending_actor=h.actor and h.disconnected_at is null and h.touched>clock_timestamp()-interval '10 seconds'))
        for update of r,h,old
        """.formatted(side,peer),(rs,i)->new Restart(rs.getObject(1,UUID.class),new Actor(rs.getObject(2,UUID.class),
            rs.getObject(3,UUID.class),new Binding(room,rs.getObject(4,UUID.class),rs.getLong(5)),false),rs.getBoolean(6)),
          room,a.user(),a.session(),a.binding().lineage(),a.binding().visibility(),ch.gen());
      if(both.size()!=1)continue;
      var restart=both.getFirst();
      if(!calls.ledger().participates(restart.call(),a)||!calls.ledger().participates(restart.call(),restart.other()))return null;
      db.update("""
          update p2_call_route set %1$s_gen=?,%1$s_sub=?,replay_floor=seq,
             pending_actor=?,phase=case when ? then 0 else phase end where call_id=?
          """.formatted(side),ch.gen(),ch.sub(),restart.complete()?null:a.user(),restart.complete(),restart.call());
      return restart.call();
    }
    return null;
  }
  private record Restart(UUID call,Actor other,boolean complete){}
  @org.springframework.beans.factory.annotation.Value("${nexa.package2.calls.fresh:false}")
  private boolean enableFresh;
  @org.springframework.beans.factory.annotation.Value("${nexa.package2.calls.boundary:false}")
  private boolean boundary;

  Object register(Authentication auth,Channel ch,boolean fresh){
    if(fresh&&!enableFresh)throw INVALID_REQUEST.failure();
    return calls.admitted(auth,ch.binding(),a->{
      var me=source(a,ch);var b=a.binding();calls.ledger().lock(b.room());
      if (!Boolean.TRUE.equals(db.queryForObject("""
          select exists(select from p2_foreground where actor=? and sid=? and generation=?)
          and not exists(select from p2_call_route r join p2_call c on c.id=r.call_id
            where c.room=? and c.state='RINGING' and r.peer=? and r.peer_sub is null
            and (r.peer_sid<>? or r.peer_grant<>? or r.peer_rev<>?))
          """,Boolean.class,a.user(),a.session(),ch.gen(),b.room(),a.user(),a.session(),b.lineage(),b.visibility())))
        throw NOT_FOUND.failure();
      UUID resumed=fresh?freshBinding(a,ch):null;
      if(resumed==null)resumed=resume(a,ch);
      db.update("""
        insert into p2_call_channel(room,actor,sid,lineage,visibility,generation,subscription,fresh) values(?,?,?,?,?,?,?,?)
        on conflict(room,actor) do update set sid=excluded.sid,lineage=excluded.lineage,visibility=excluded.visibility,
        generation=excluded.generation,subscription=excluded.subscription,touched=clock_timestamp(),disconnected_at=null,fresh=excluded.fresh,resumed_call=?
        """,b.room(),me.user(),me.session(),b.lineage(),b.visibility(),ch.gen(),ch.sub(),fresh,resumed);
      db.update("""
          update p2_call_route r set peer_gen=?,peer_sub=? from p2_call c
          where c.id=r.call_id and c.room=? and c.state='RINGING' and r.peer_sub is null
            and r.peer=? and r.peer_sid=? and r.peer_grant=? and r.peer_rev=?
            and exists(select from p2_foreground f where f.sid=r.peer_sid and f.generation=?)
          """,ch.gen(),ch.sub(),b.room(),a.user(),a.session(),b.lineage(),b.visibility(),ch.gen());
      expire(b.room());
      return Map.of("type","call.ready","connectionGeneration",ch.gen(),"subscriptionId",ch.sub());
    });
  }
  // Also release abandoned slots when neither client is connected.
  void sweep(){
    for(UUID room:db.queryForList("select room from p2_call where lane='GROUP' and ended is null",UUID.class)){
      tx.executeWithoutResult(status->{
        calls.ledger().lock(room);
        calls.ledger().retireGroup(room,null);
      });
    }
    db.update("delete from p2_foreground where expires_at<=clock_timestamp() or touched<clock_timestamp()-interval '60 seconds'");
    db.update("delete from p2_signal_payload where expires<=clock_timestamp()");
    db.update("delete from p2_call_channel where touched<clock_timestamp()-interval '60 seconds'");
    for(UUID room:db.queryForList("""
      select c.room from p2_call c join p2_call_route r on c.id=r.call_id
      where c.ended is null order by c.started limit 128
      """,UUID.class)){
      tx.executeWithoutResult(status->{
        calls.ledger().lock(room);
        expire(room);
      });
    }
  }

  private void expire(UUID room){
    db.update("""
      update p2_call c set state='FAILED',ended=greatest(clock_timestamp(),started,answered),revision=revision+1
      from p2_call_route r where c.id=r.call_id and c.room=? and c.ended is null and
        ((select count(*) from p2_call_channel h where h.room=c.room and ((h.disconnected_at is null and h.touched>clock_timestamp()-interval '10 seconds')
            or (c.state='ACCEPTED' and (r.phase=0 or (h.fresh and
                (select count(*) from p2_call_channel j where j.room=c.room and j.fresh)=2))
                and h.disconnected_at between clock_timestamp()-interval '60 seconds' and clock_timestamp()))
          and ((h.generation=r.caller_gen and h.subscription=r.caller_sub)
            or (h.generation=r.peer_gen and h.subscription=r.peer_sub)))<
            case when r.peer_sub is null and c.state='RINGING' then 1 else 2 end or
            (r.peer_sub is null and not exists(select from nexa_auth_candidate.sessions s where s.id=r.peer_sid
              and s.user_id=r.peer and s.revoked_at is null and s.absolute_expires_at>clock_timestamp())) or
      """ + PackageCalls.Ledger.INVALID_DIRECT_SESSION + ")",room);
    for(var l:listeners(room)){
      if(!calls.ledger().current(actor(l)))db.update("""
          update p2_call set state='FAILED',ended=greatest(clock_timestamp(),started,answered),revision=revision+1
          where room=? and lane='DIRECT' and ended is null and id in
          (select call_id from p2_call_route where caller_gen=? or peer_gen=?)
          """,room,l.channel().gen(),l.channel().gen());
    }
  }
  private byte[] encode(JsonNode n){
    try{return json.writeValueAsBytes(n);}catch(Exception e){throw INVALID_REQUEST.failure();}
  }
  private byte[] digest(byte[] bytes){
    try{return MessageDigest.getInstance("SHA-256").digest(bytes);}catch(Exception e){throw UNAVAILABLE.failure();}
  }
  private static UUID id(JsonNode node,String key){
    try{String v=node.path(key).textValue();var result=UUID.fromString(v);if(result.toString().equals(v))return result;}
    catch(RuntimeException ignored){}
    throw INVALID_REQUEST.failure();
  }
  static UUID room(JsonNode n){return id(n,"conversationId");}
  static void check(Channel ch,JsonNode n){
    if(!ch.gen().equals(id(n,"connectionGeneration"))||!ch.sub().equals(id(n,"subscriptionId"))
        ||!ch.binding().lineage().equals(id(n,"authorityId")))throw NOT_FOUND.failure();
  }
  private static void payload(JsonNode n,String kind){
    if(n.size()!=11 || !n.has("ice") || !n.has("sdp"))throw INVALID_REQUEST.failure();
    var ice=n.get("ice");var sdp=n.get("sdp");
    if(kind.equals("ICE")){
      if(!ice.isObject()||ice.size()!=3||!ice.path("index").isInt()||!ice.has("mid")
        ||!(ice.get("mid").isNull()||ice.get("mid").isTextual()))throw INVALID_REQUEST.failure();
      new DirectCallSignals.Ice(ice.get("mid").textValue(),ice.get("index").intValue(),ice.path("sdp").textValue());
    }else if(!ice.isNull())throw INVALID_REQUEST.failure();
    if(kind.equals("OFFER")||kind.equals("ANSWER")){
      if(!sdp.isTextual()||sdp.textValue().isBlank()||sdp.textValue().length()>262144)throw INVALID_REQUEST.failure();
    }else if(!sdp.isNull())throw INVALID_REQUEST.failure();
  }
  Object submit(Authentication auth,Channel ch,JsonNode n){
    UUID call=id(n,"callId"),op=id(n,"operationId");
    String kind=n.path("kind").asText();
    Mode mode;
    try{mode=Mode.valueOf(n.path("mode").asText());}catch(Exception e){throw INVALID_REQUEST.failure();}
    if(!MEDIA.contains(kind)&&!Set.of("INVITE","ACCEPT","REJECT","CANCEL","HANGUP").contains(kind))
      throw INVALID_REQUEST.failure();
    payload(n,kind);
    var body=encode(json.createArrayNode().add(call.toString()).add(kind).add(mode.name()).add(n.get("sdp")).add(n.get("ice")));
    byte[] hash=digest(body);
    return calls.admitted(auth,ch.binding(),a->{
      var me=source(a,ch);var b=a.binding();calls.ledger().lock(b.room());
      if (!Boolean.TRUE.equals(db.queryForObject("select exists(select from p2_foreground where actor=? and sid=? and generation=?)",
          Boolean.class,a.user(),a.session(),ch.gen()))) throw NOT_FOUND.failure();
      var prior=db.queryForList("select * from p2_call_event where sender=? and operation=?",a.user(),op);
      var invite=kind.equals("INVITE")&&prior.isEmpty();
      boolean waiting=Boolean.TRUE.equals(db.queryForObject("""
          select exists(select from p2_call_route where call_id=? and peer_sub is null and caller=?)
          """,Boolean.class,call,a.user()));
      var other = invite && listeners(b.room()).size()==1 ? foreground(me,null)
          : waiting && (kind.equals("CANCEL") || !prior.isEmpty()) ? foreground(me,call)
          : peer(me,invite?null:call);
      if(!prior.isEmpty()){
        var old=prior.getFirst();
        if(Boolean.TRUE.equals(db.queryForObject("select replay_floor>=? from p2_call_route where call_id=?",Boolean.class,old.get("seq"),call)))
          throw NOT_FOUND.failure();
        if(!Arrays.equals(hash,(byte[])old.get("fingerprint")))throw IDEMPOTENCY_CONFLICT.failure();
        return ack(ch,call,op,old.get("seq"));
      }
      if(invite){
        calls.ledger().releaseInvalidDirect(a.user());
        calls.ledger().releaseInvalidDirect(other.user());
        if(Boolean.TRUE.equals(db.queryForObject("""
          select exists(select from p2_participant where actor in (?,?) and departed is null)
          """,Boolean.class,a.user(),other.user())))throw REVISION_CONFLICT.failure();
      }
      if(MEDIA.contains(kind)){
        if(calls.ledger().signalScope(a,actor(other),call).mode()!=mode)throw NOT_FOUND.failure();
        String guard=switch(kind){
          case "OFFER" -> "phase=0 and caller=?";
          case "ANSWER" -> "phase=1 and peer=?";
          default -> "(phase=2 or (phase=1 and caller=?))";
        };
        if(db.update("update p2_call_route set phase=phase+? where call_id=? and seq<1020 and "+guard,
            kind.equals("ICE")?0:1,call,a.user())!=1)throw NOT_FOUND.failure();
      }else{
        calls.ledger().apply(a,new Command(op,call,Action.valueOf(kind),mode),30);
        if(invite){
          var o=other.channel();
          db.update("""
            insert into p2_call_route(call_id,caller,peer,caller_sid,peer_sid,caller_grant,peer_grant,
              caller_rev,peer_rev,caller_gen,peer_gen,caller_sub,peer_sub) values(?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,call,a.user(),other.user(),a.session(),other.session(),b.lineage(),o.binding().lineage(),b.visibility(),
            o.binding().visibility(),ch.gen(),o.gen(),ch.sub(),o.sub());
        }
      }
      var seq=db.queryForObject("update p2_call_route set seq=seq+1 where call_id=? returning seq",Long.class,call);
      UUID event=UUID.randomUUID();
      db.update("insert into p2_call_event(event_id,call_id,sender,operation,kind,seq,fingerprint) values(?,?,?,?,?,?,?)",
          event,call,a.user(),op,kind,seq,hash);
      if(MEDIA.contains(kind))db.update("insert into p2_signal_payload(event_id,payload) values(?,?)",event,crypt(event,body,true));
      return ack(ch,call,op,seq);
    });
  }
  private Object ack(Channel ch,UUID call,UUID op,Object seq){
    return Map.of("type","call.ack","operationId",op,"callId",call,"revision",seq,"connectionGeneration",ch.gen());
  }
  void poll(Authentication auth,Channel ch,Set<UUID> delivered,java.util.function.Consumer<Object> write){
    calls.admitted(auth,ch.binding(),a->{
      Listener me=source(a,ch);
      Binding b=a.binding();calls.ledger().lock(b.room());
      if(db.update("""
        update p2_call_channel set touched=clock_timestamp() where room=? and actor=? and generation=? and subscription=?
        """,b.room(),a.user(),ch.gen(),ch.sub())!=1)throw NOT_FOUND.failure();
      expire(b.room());
      // Only a disposable DB administrator can install this fixture. No client clock input.
      String stamp=boundary && Boolean.TRUE.equals(db.queryForObject(
          "select to_regclass('public.p2_probe_age') is not null",Boolean.class))
          ? "coalesce((select e.created+age_us*interval '1 microsecond' from public.p2_probe_age where operation=e.operation),clock_timestamp())"
          : "clock_timestamp()";
      for(var row:db.queryForList("""
        select e.*,c.state,c.mode,p.payload from p2_call_event e join p2_call_route r using(call_id)
        join p2_call c on c.id=e.call_id left join p2_signal_payload p using(event_id)
        where c.room=? and e.sender<>? and e.seq>r.replay_floor and r.pending_actor is null
        and e.created>%s-interval '60 seconds'
        and ((r.caller=? and r.caller_gen=?) or (r.peer=? and r.peer_gen=?))
        and not exists(select from p2_call_channel h where h.room=c.room and h.disconnected_at is not null)
        and not exists(select from p2_call_channel h where h.room=c.room and h.actor=? and h.resumed_call=c.id and e.kind='ACCEPT')
        and ((c.state='RINGING' and e.kind='INVITE') or
             (c.state='ACCEPTED' and e.kind in ('ACCEPT','OFFER','ANSWER','ICE')) or
             (c.ended is not null and e.kind in ('HANGUP','REJECT','CANCEL')))
        order by r.invite_order,e.seq
        """.formatted(stamp),b.room(),a.user(),a.user(),ch.gen(),a.user(),ch.gen(),a.user())){
        UUID event=(UUID)row.get("event_id"),call=(UUID)row.get("call_id");
        if(delivered.contains(event))continue;
        Listener other=peer(me,call);
        if(!other.user().equals(row.get("sender")))throw NOT_FOUND.failure();
        var msg=new LinkedHashMap<String,Object>();
        msg.put("type","call.signal");msg.put("kind",row.get("kind"));msg.put("mode",row.get("mode"));
        msg.put("callId",call);msg.put("operationId",row.get("operation"));msg.put("eventId",event);
        msg.put("revision",row.get("seq"));msg.put("sender",other.user());msg.put("conversationId",b.room());
        msg.put("connectionGeneration",ch.gen());msg.put("subscriptionId",ch.sub());msg.put("authorityId",b.lineage());
        msg.put("sdp",null);msg.put("ice",null);
        if(MEDIA.contains(row.get("kind"))){
          calls.ledger().signalScope(a,actor(other),call);
          if(row.get("payload")==null)continue;
          try{
            var data=json.readTree(crypt(event,(byte[])row.get("payload"),false));
            msg.put("sdp",data.get(3));msg.put("ice",data.get(4));
          }catch(Exception failure){throw UNAVAILABLE.failure();}
        }
        write.accept(msg);
        delivered.add(event);
      }
      return null;
    });
  }
  void recheck(Authentication auth,Channel ch,Runnable emit){
    calls.admitted(auth,ch.binding(),a->{
      calls.ledger().lock(a.binding().room());
      if(!listeners(a.binding().room()).contains(source(a,ch)))throw NOT_FOUND.failure();
      emit.run();
      return null;
    });
  }
  Object history(Authentication auth,Channel ch){
    return calls.admitted(auth,ch.binding(),a->{
      source(a,ch);
      Binding b=a.binding();calls.ledger().lock(b.room());expire(b.room());
      var rows=db.queryForList("""
        select c.id as "callId", c.state,c.mode,c.started,c.ended from p2_call c join p2_call_route r on c.id=r.call_id
        where c.room=? and ((caller=? and caller_grant=? and caller_rev=?) or (peer=? and peer_grant=? and peer_rev=?))
        and (ended is null or ended>clock_timestamp()-interval '2160 hours') order by r.invite_order desc nulls last,c.started desc,c.id desc limit 50
        """,b.room(),a.user(),b.lineage(),b.visibility(),a.user(),b.lineage(),b.visibility());
      return Map.of("type","call.history","items",rows,"connectionGeneration",ch.gen(),"conversationId",b.room());
    });
  }
  // Timing hints only. Never substitute a local timer for the shared PostgreSQL gate.
  record Issuance(UUID call,Channel channel){}
  private final Map<Issuance,Long> hints=Collections.synchronizedMap(new LinkedHashMap<>(){
    @Override protected boolean removeEldestEntry(Map.Entry<Issuance,Long> e){return size()>1024;}
  });
  static boolean renewalWindow(long elapsed){
    return elapsed>=5_000_000_000L && elapsed<90_000_000_000L;
  }
  Object lease(Authentication auth,Channel ch,UUID call,Runnable verifySocket){
    var key=new Issuance(call,ch);
    Long stamp=hints.get(key);
    if(stamp!=null && renewalWindow(System.nanoTime()-stamp) && hints.remove(key,stamp)){
      long wait=calls.admitted(auth,ch.binding(),a->{
        var me=source(a,ch);calls.ledger().lock(a.binding().room());
        var other=peer(me,call);
        calls.ledger().signalScope(a,actor(other),call);
        return db.queryForObject("""
          select coalesce(ceil(extract(epoch from
            ((case when caller=? then caller_lease else peer_lease end)+interval '5 seconds'-clock_timestamp()))*1000),0)::bigint
          from p2_call_route where call_id=?
          """,Long.class,a.user(),call);
      });
      if(wait>0 && wait<=5000){
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
          throw UNAVAILABLE.failure();
        try{Thread.sleep(wait+1);}
        catch(InterruptedException stopped){Thread.currentThread().interrupt();throw UNAVAILABLE.failure();}
      }
    }
    // Re-enter the entire authorization path, including charge(), after any clock catch-up.
    verifySocket.run();
    Object response=issue(auth,ch,call);
    hints.put(key,System.nanoTime());
    return response;
  }
  private Object issue(Authentication auth,Channel ch,UUID call){
    var principal=DirectVerifiedPrincipal.from(auth);
    return calls.admitted(auth,ch.binding(),a->{
      var me=source(a,ch);calls.ledger().lock(a.binding().room());
      var other=peer(me,call);
      var l=calls.ledger().directLease(a,actor(other),call,principal.expiresAt(),turn);
      return Map.of("issued",l.issuedAt().toEpochMilli(),"expires",l.expiresAt().toEpochMilli(),
          "username",l.username(),"password",l.credential(),"stun",l.urls().get(0).toString(),"turns",l.urls().get(1).toString());
    });
  }
}
