package com.nexa.chat.backend.privacy;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("serving-candidate & !production & !prod")
@ConditionalOnProperty(name={"nexa.package2.requests.enabled","nexa.package2.isolated","nexa.premium.serving.enabled"},havingValue="true")
final class MessageRequestPolicy implements MessageRequests.Policy {
  static final class Throttled extends RuntimeException {}
  private final JdbcTemplate db;
  MessageRequestPolicy(JdbcTemplate db){this.db=db;}
  public Duration ttl(){return Duration.ofDays(7);}
  public Duration cooldown(MessageRequests.Row last,UUID sender){return Duration.ofHours(24);}
  public boolean unread(MessageRequests.Row request){return "PENDING".equals(request.status());}
  public Set<UUID> consentActors(UUID sender,UUID recipient){return Set.of(sender);}
  public void authorizeSend(UUID actor,UUID recipient,List<MessageRequests.Row> previous){
    if(!previous.isEmpty() && previous.getFirst().status().equals("PENDING"))throw ContactsFailure.CONFLICT.error();
    db.query("select pg_advisory_xact_lock(1345475155,hashtext(?))",r->{},actor.toString());
    if(db.queryForObject("""
        select count(*)>=10 from p2_message_requests
        where sender=? and created_at>clock_timestamp()-interval '1 minute'
        """,Boolean.class,actor))throw new Throttled();
  }
  public void checkNewConsent(MessageRequests.Row request){
    var pair=request.pair();
    if(db.queryForObject("""
        select exists(select from nexa_relationship_candidate.direct_consents c
        join nexa_relationship_candidate.relationship_pairs p on p.id=c.pair_id
        where p.account_low=? and p.account_high=? and c.actor_is_low=?)
        """,Boolean.class,pair.low(),pair.high(),request.sender().equals(pair.low())))
      throw ContactsFailure.CONFLICT.error();
  }
  public void bindConsent(MessageRequests.Row request){
    var pair=request.pair();
    if(db.update("""
        update nexa_relationship_candidate.direct_consents c set request_origin=?
        from nexa_relationship_candidate.relationship_pairs p where p.id=c.pair_id
        and p.account_low=? and p.account_high=? and c.actor_is_low=? and c.request_origin is null
        """,request.id(),pair.low(),pair.high(),request.sender().equals(pair.low()))!=1)
      throw ContactsFailure.UNAVAILABLE.error();
  }
}
