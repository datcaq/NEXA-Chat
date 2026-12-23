package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;
import java.time.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;
import static com.nexa.chat.feature.messaging.v4.MessagingContract.*;

public class RequestTransportTest implements RequestTransport.Exchange {
    final UUID me=randomUUID(),peer=randomUUID(),id=randomUUID(),cursor=randomUUID(),other=randomUUID();
    final Scope owner=new Scope(me,randomUUID(),randomUUID());
    Scope current=owner;
    Instant time=Instant.EPOCH;
    final RequestTransport port=new RequestTransport(owner,()->current,this,new RequestTransport.Timing(){
        public Instant created(UUID id){return Instant.EPOCH;}
        public Instant rejected(UUID id){return Instant.EPOCH;}
        public Instant now(){return time;}
    });
    final MessagingRepository repo=new MessagingRepository(owner,()->current,port);
    boolean repeat,retire,conflict,expired;
    Action action;
    int writes;

    JsonObject row(UUID key,UUID sender,UUID recipient,String status,long revision){
        var result=new JsonObject();
        result.addProperty("id",key.toString());
        result.addProperty("sender",sender.toString());
        result.addProperty("recipient",recipient.toString());
        result.addProperty("status",status);
        result.addProperty("revision",revision);
        result.addProperty("unread",status.equals("PENDING"));
        return result;
    }

    public JsonObject get(Scope scope,String path){
        assertSame(owner,scope);
        if(retire) current=null;
        if(path.endsWith("/"+id)) return row(id,peer,me,"PENDING",1);
        var page=new JsonObject();
        var items=new JsonArray();
        if(path.contains("direction=INCOMING") && !path.contains("cursor="))
            items.add(row(id,peer,me,expired?"EXPIRED":"PENDING",1));
        if(path.contains("direction=OUTGOING")) items.add(row(randomUUID(),me,other,"PENDING",1));
        page.add("items",items);
        page.addProperty("nextCursor",path.contains("INCOMING") && (repeat || !path.contains("cursor="))?cursor.toString():null);
        return page;
    }
    public JsonObject post(Scope scope,String path,JsonObject data){
        writes++;
        assertEquals(2,data.size());
        UUID.fromString(data.get("operationId").getAsString());
        if(conflict) throw new RequestTransport.Denied(409);
        if(action==Action.REQUEST){
            assertEquals("/api/v1/message-requests",path);
            return row(randomUUID(),me,UUID.fromString(data.get("recipientId").getAsString()),"PENDING",1);
        }
        assertEquals(1,data.get("expectedRevision").getAsLong());
        assertEquals("/api/v1/message-requests/"+id+(action==Action.ACCEPT?"/accept":"/reject"),path);
        return row(id,peer,me,action==Action.ACCEPT?"ACCEPTED":"REJECTED",2);
    }
    void load(){assertTrue(repo.replace(repo.generation(),owner,1,port.refresh(),Collections.emptyMap()));}
    @Test public void directionsBadgeDetailsAndAccept(){
        load();
        assertEquals(1,repo.requestRows(true).size());
        assertEquals(1,repo.requestRows(false).size());
        assertEquals(Integer.valueOf(1),port.unread());
        assertEquals(repo.unreadRequests(),port.unread());
        assertEquals(id,port.detail(id).id);
        assertFalse(repo.request(peer));
        action=Action.ACCEPT;
        assertTrue(repo.decide(id,true));
        assertFalse(repo.decide(id,false));
        assertNull(port.unread());
        assertEquals(1,writes);
    }
    @Test public void rejectAndRefresh(){load();action=Action.REJECT;assertTrue(repo.decide(id,false));}
    @Test public void sendAndReverseConflict(){
        load();action=Action.REQUEST;conflict=true;
        assertEquals(409,assertThrows(RequestTransport.Denied.class,()->repo.request(randomUUID())).status);
        assertNull(port.unread());
    }
    @Test public void send(){load();action=Action.REQUEST;assertTrue(repo.request(randomUUID()));}
    @Test public void staleAndCyclicPage(){
        repeat=true;
        assertThrows(IllegalArgumentException.class,port::refresh);
        repeat=false;retire=true;
        assertThrows(IllegalStateException.class,port::refresh);
        assertNull(port.unread());
    }
    @Test public void pendingCannotBeAcceptedAfterSevenDays(){
        load();
        time=Instant.EPOCH.plus(Duration.ofDays(7));
        assertFalse(repo.decide(id,true));
        assertEquals(0,writes);
    }
    @Test public void serverExpiryAndPolicyBoundaries(){
        expired=true;load();
        assertFalse(repo.decide(id,true));
        assertEquals(Integer.valueOf(0),repo.unreadRequests());
        Instant t=Instant.EPOCH;
        assertFalse(RequestTransport.withinTtl(t,t.plus(Duration.ofDays(7))));
        assertFalse(RequestTransport.cooldownPassed(t,t.plusSeconds(86399)));
        assertTrue(RequestTransport.cooldownPassed(t,t.plusSeconds(86400)));
    }
}
