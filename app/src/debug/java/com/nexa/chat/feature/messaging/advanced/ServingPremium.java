package com.nexa.chat.feature.messaging.advanced;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities;
import com.nexa.chat.feature.messaging.inbox.PremiumEvents;
import java.util.*;
import java.util.function.BooleanSupplier;
import okhttp3.*;

/** One verified serving subscription. The host owns the socket and serializes REST reconciliation. */
public final class ServingPremium implements AutoCloseable {
    public static final String PROTOCOL="nexa.premium.v1";
    private static final List<String> EMOJI=List.of("❤️","😆","😮","😢","😡","👍");
    private final ChatAdmission scope;
    private final UUID generation, subscription;
    private final BooleanSupplier current;
    private final ReactionRepository repository;
    private final Set<UUID> events=new HashSet<>();
    private final boolean group;
    private volatile boolean closed;
    private final Capabilities caps;
    private ServingMessages messages;

    public synchronized ServingMessages messages(OkHttpClient client,HttpUrl origin){
        if(!active() || messages!=null) throw new IllegalStateException();
        messages=new ServingMessages(client,origin,scope,caps,()->!closed && current.getAsBoolean());
        return messages;
    }

    public static void offer(Request.Builder upgrade,Capabilities caps){
        if(caps.premiumWss) upgrade.header("Sec-WebSocket-Protocol",PROTOCOL);
    }

    public ServingPremium(ChatAdmission scope, Capabilities caps, Response handshake,
                          UUID generation, UUID subscription, BooleanSupplier current){
        if(!caps.premiumWss || !PremiumEvents.negotiated(handshake)) throw new IllegalStateException();
        this.caps=caps;
        this.scope=scope;
        this.generation=Objects.requireNonNull(generation);
        this.subscription=Objects.requireNonNull(subscription);
        this.current=current;
        group=scope.type==Type.GROUP;
        repository=caps.reaction ? new ReactionRepository(scope,ignored->active(),
                (owner,operation,message,emoji,revision)->false,EMOJI,()->{}) : null;
    }

    private boolean active(){
        if(!closed && !current.getAsBoolean()) close();
        return !closed;
    }

    private static String string(JsonObject j,String name){
        if(!j.getAsJsonPrimitive(name).isString()) throw new IllegalArgumentException();
        return j.get(name).getAsString();
    }

    private boolean matches(JsonObject event){
        return scope.conversation.toString().equals(string(event,"conversationId"))
                && scope.lineage.toString().equals(string(event,"lineage"))
                && Long.toString(scope.visibility).equals(string(event,"visibilityRevision"));
    }

    // The summary envelope has no generation or subscription. Only the owning socket may dispatch it.
    public synchronized boolean invalidate(UUID source, JsonObject event){
        if(!active() || !generation.equals(source) || repository==null) return false;
        try {
            if(event.size()!=8 || !"SUMMARY_CHANGED".equals(string(event,"kind"))
                    || !scope.type.name().equals(string(event,"conversationType"))
                    || event.getAsJsonObject("payload").size()!=0
                    || !string(event,"revision").matches("0|[1-9][0-9]{0,18}")) return false;
            if(!matches(event)){close();return false;}
            String raw=string(event,"eventId");
            UUID id=UUID.fromString(raw);
            if(!id.toString().equals(raw) || !events.add(id)) return false;
            epoch++;
            if(reading!=null) reading.cancel();
            repository.clear();
            return true;
        } catch(RuntimeException malformed){return false;}
    }

    public synchronized boolean metadata(JsonObject event,UUID message,String sequence){
        if(!active()) return false;
        try {
            var payload=event.getAsJsonObject("payload");
            return "timeline.live".equals(string(event,"type")) && matches(event)
                    && generation.toString().equals(string(event,"connectionGeneration"))
                    && subscription.toString().equals(string(event,"subscriptionId"))
                    && message.toString().equals(string(payload,"messageId"))
                    && sequence.equals(string(payload,"serverSequence"));
        } catch(RuntimeException malformed){return false;}
    }

    public synchronized Request request(HttpUrl origin,UUID message,UUID operation,String revision,String emoji){
        if(!active() || repository==null || !origin.isHttps()
                || !(origin.host().equals("127.0.0.1") || origin.host().equals("10.0.2.2"))
                || (origin.port()!=36444 && origin.port()!=36445)) throw new IllegalStateException();
        String path="/api/v1/"+(group?"groups/":"conversations/")+scope.conversation+"/messages/"+message+"/reactions";
        var builder=new Request.Builder().url(origin.resolve(path))
                .header(group?"X-Membership-Period":"X-Direct-Authority",scope.lineage.toString())
                .header("X-Visibility-Revision",Long.toString(scope.visibility));
        if(operation!=null){
            if(!revision.matches("0|[1-9][0-9]{0,18}") || (emoji!=null && !EMOJI.contains(emoji)))
                throw new IllegalArgumentException();
            var body=new JsonObject();
            body.addProperty("operationId",operation.toString());
            body.addProperty("expectedRevision",revision);
            body.addProperty("emoji",emoji);
            builder.put(RequestBody.create(body.toString(),MediaType.get("application/json")));
        }
        return builder.build();
    }

    public synchronized boolean retire(JsonObject event){
        if(!active()) return false;
        try {
            if(event.size()!=(group?8:6) || !"subscription.retired".equals(string(event,"type"))
                    || !"1".equals(event.get("schemaVersion").toString())
                    || !"NOT_FOUND".equals(string(event,"code"))
                    || !generation.toString().equals(string(event,"connectionGeneration"))
                    || !subscription.toString().equals(string(event,"subscriptionId"))
                    || !scope.conversation.toString().equals(string(event,"conversationId"))) return false;
            if(group && (!scope.lineage.toString().equals(string(event,"membershipPeriodId"))
                    || !Long.toString(scope.visibility).equals(string(event,"visibilityRevision")))) return false;
            close();
            return true;
        } catch(RuntimeException malformed){return false;}
    }

    private Call reading;
    private long epoch;

    /** On the host worker after subscribe or invalidation. Never publish a superseded GET. */
    public JsonObject refresh(OkHttpClient http,HttpUrl origin,UUID message) throws java.io.IOException {
        final Call call;
        final long ticket;
        synchronized(this){
            if(reading!=null) throw new IllegalStateException("Serialize reaction reads");
            call=http.newCall(request(origin,message,null,null,null));
            reading=call;
            ticket=epoch;
        }
        try(Response response=call.execute()){
            if(response.code()!=200) throw new java.io.IOException("Reaction GET "+response.code());
            var dto=JsonParser.parseString(response.body().string()).getAsJsonObject();
            synchronized(this){
                if(!active() || ticket!=epoch) throw new java.io.IOException("Superseded reaction read");
                reconcile(message,dto);
                return dto;
            }
        } catch(java.io.IOException | RuntimeException error){
            synchronized(this){ if(repository!=null) repository.remove(message); }
            throw error;
        } finally {
            synchronized(this){reading=null;}
        }
    }

    synchronized ReactionRepository.Aggregate reconcile(UUID message,JsonObject dto){
        if(!active() || repository==null) throw new IllegalStateException();
        if(dto.size()!=5 || !message.toString().equals(string(dto,"messageId"))
                || !(group?"SELF_ONLY":"DIRECT_VISIBLE").equals(string(dto,"scope")))
            throw new IllegalArgumentException();
        String mine=dto.get("mine").isJsonNull()?null:string(dto,"mine");
        var counts=new HashMap<String,String>();
        var raw=dto.getAsJsonObject("counts");
        for(String key:raw.keySet()) counts.put(key,string(raw,key));
        if(group && !(mine==null?counts.isEmpty():counts.equals(Map.of(mine,"1"))))
            throw new IllegalArgumentException();
        var row=repository.decode(message,string(dto,"revision"),counts,mine);
        repository.refresh(scope,row);
        return repository.get(message);
    }

    public synchronized ReactionRepository.Aggregate get(UUID message){
        return active() && repository!=null ? repository.get(message):null;
    }

    @Override public synchronized void close(){
        closed=true;
        if(messages!=null) messages.close();
        if(reading!=null) reading.cancel();
        events.clear();
        if(repository!=null) repository.clear();
    }
}
