package com.nexa.chat.backend.messaging;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static com.nexa.chat.backend.messaging.CallNegotiation.*;
import static com.nexa.chat.backend.messaging.DirectRestErrors.*;
import static com.nexa.chat.backend.messaging.PackageCalls.*;

/** In-memory adapter for one pair of authenticated subscriptions. No client-supplied peer identity.
 * Relay only while the dispatcher holds both session/authority fences. Never queue raw frames for replay.
 */
final class DirectCallSignals {
  record Ice(String mid,int index,String sdp) {
    Ice {
      if(index<0 || sdp==null || sdp.isBlank() || sdp.length()>8192 || mid!=null && mid.length()>256)
        throw INVALID_REQUEST.failure();
    }
    @Override public String toString(){return "Ice[redacted]";}
  }
  record Input(UUID callId,UUID conversationId,UUID authorityId,UUID connectionGeneration,
               UUID operationId,Kind type,String sdp,Ice ice) {
    @Override public String toString(){return "Input[redacted]";}
  }
  record Event(UUID callId,UUID conversationId,UUID authorityId,UUID connectionGeneration,
               UUID operationId,UUID eventId,long revision,UUID sender,Kind type,String sdp,Ice ice) {
    @Override public String toString(){return "Event[redacted]";}
  }
  private final CallNegotiation guard;
  private final UUID epoch=UUID.randomUUID();
  private final UUID call;
  private long revision;

  DirectCallSignals(UUID call,Endpoint caller,Endpoint receiver,long lastRevision,int maxIce) {
    if(caller.actor().group() || lastRevision<0 || maxIce>1020)throw INVALID_REQUEST.failure();
    this.call=call;
    revision=lastRevision;
    guard=new CallNegotiation(call,epoch,caller,receiver,maxIce);
  }
  void retire(){guard.retire();}

  synchronized Optional<Event> admit(Snapshot current,Endpoint from,Endpoint to,Input input){
    var source=from.actor().binding();
    var dest=to.actor().binding();
    if(!call.equals(input.callId()) || !source.room().equals(input.conversationId())
        || !source.lineage().equals(input.authorityId()) || !from.generation().equals(input.connectionGeneration()))
      throw NOT_FOUND.failure();
    if(input.type()==null || input.operationId()==null || revision==Long.MAX_VALUE)throw INVALID_REQUEST.failure();
    boolean candidate=input.type()==Kind.ICE;
    if(candidate!=(input.ice()!=null) || candidate==(input.sdp()!=null) ||
        !candidate && (input.sdp().isBlank() || input.sdp().length()>262144))throw INVALID_REQUEST.failure();
    var step=new Step(epoch,input.operationId(),input.type(),from,to,fingerprint(input));
    if(!guard.advance(current,step))return Optional.empty();
    return Optional.of(new Event(call,dest.room(),dest.lineage(),to.generation(),input.operationId(),
        UUID.randomUUID(),++revision,from.actor().user(),input.type(),input.sdp(),input.ice()));
  }

  private static String fingerprint(Input input){
    try{
      var digest=MessageDigest.getInstance("SHA-256");
      var ice=input.ice();
      if(ice!=null){
        digest.update(java.nio.ByteBuffer.allocate(8).putInt(ice.index())
            .putInt(ice.mid()==null?-1:ice.mid().length()).array());
        if(ice.mid()!=null)digest.update(ice.mid().getBytes(StandardCharsets.UTF_16BE));
      }
      return HexFormat.of().formatHex(digest.digest((ice==null?input.sdp():ice.sdp()).getBytes(StandardCharsets.UTF_16BE)));
    }catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
  }
}
