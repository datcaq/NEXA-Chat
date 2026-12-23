package com.nexa.chat.backend.messaging;

import java.util.*;
import static com.nexa.chat.backend.messaging.PackageCalls.*;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;

/**
 * Internal pairwise protocol guard, also used for each GROUP peer pair.
 * No session credentials, raw ICE, SDP, or transport are retained here.
 * A future dispatcher must derive both endpoints from current, fenced subscriptions
 * and revalidate again at delivery. No delivery path is registered.
 */
final class CallNegotiation {
  enum Kind { OFFER, ANSWER, ICE }
  record Endpoint(Actor actor, UUID generation, UUID subscription) {
    Endpoint {
      Objects.requireNonNull(actor);
      Objects.requireNonNull(generation);
      Objects.requireNonNull(subscription);
    }
    @Override public String toString() { return "Endpoint[redacted]"; }
  }
  record Step(UUID negotiation,UUID operation,Kind kind,Endpoint from,Endpoint to,String digest) {
    @Override public String toString() { return "Step[redacted]"; }
  }

  private final UUID call;
  private final UUID negotiation;
  private final Endpoint caller, receiver;
  private final int maxCandidates;
  private final Map<UUID,Step> seen=new HashMap<>();
  private boolean offered, answered, retired;

  CallNegotiation(UUID call,UUID negotiation,Endpoint caller,Endpoint receiver,int maxCandidates) {
    this.call=Objects.requireNonNull(call);
    this.negotiation=Objects.requireNonNull(negotiation);
    this.caller=caller;
    this.receiver=receiver;
    this.maxCandidates=maxCandidates;
    if(maxCandidates<=0 || caller.actor().user().equals(receiver.actor().user())
        || caller.actor().group()!=receiver.actor().group()
        || !caller.actor().binding().room().equals(receiver.actor().binding().room()))
      throw INVALID_REQUEST.failure();
  }

  synchronized void retire() {
    seen.clear();
    retired=true;
  }

  /** False suppresses exact duplicates. A changed fingerprint is always a conflict. */
  synchronized boolean advance(Snapshot current,Step next) {
    if(!call.equals(current.id()) || retired || !negotiation.equals(next.negotiation()))
      throw NOT_FOUND.failure();
    if(current.state()!=State.ACCEPTED) {
      retire();
      throw NOT_FOUND.failure();
    }
    boolean outbound=caller.equals(next.from()) && receiver.equals(next.to());
    boolean inbound=receiver.equals(next.from()) && caller.equals(next.to());
    if(!outbound && !inbound) throw NOT_FOUND.failure();
    if(next.operation()==null || next.kind()==null || next.digest()==null ||
        !next.digest().matches("[0-9a-f]{64}")) throw INVALID_REQUEST.failure();
    Step old=seen.get(next.operation());
    if(old!=null) {
      if(!old.equals(next)) throw IDEMPOTENCY_CONFLICT.failure();
      return false;
    }
    switch(next.kind()) {
      case OFFER -> {
        if(!outbound || offered) throw NOT_FOUND.failure();
        offered=true;
      }
      case ANSWER -> {
        if(!inbound || !offered || answered) throw NOT_FOUND.failure();
        answered=true;
      }
      case ICE -> {
        if(!offered || (inbound && !answered) || seen.size() - (answered?2:1)>=maxCandidates)
          throw NOT_FOUND.failure();
      }
    }
    seen.put(next.operation(),next);
    return true;
  }
}
