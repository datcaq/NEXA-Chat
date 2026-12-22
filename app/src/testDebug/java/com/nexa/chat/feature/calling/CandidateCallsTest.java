package com.nexa.chat.feature.calling;

import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.google.gson.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;
import static com.nexa.chat.feature.calling.CallSignalingPort.Kind.*;

public class CandidateCallsTest {
    final UUID me=randomUUID(),peer=randomUUID(),gen=randomUUID(),sub=randomUUID();
    final ChatAdmission chat=new ChatAdmission(new Scope(me,randomUUID(),randomUUID()),Type.DIRECT,randomUUID(),randomUUID(),1);
    final CallAdmission a=new CallAdmission(chat,()->chat,randomUUID(),me,new HashSet<>(Arrays.asList(me,peer)),true,true);
    final CandidateCalls wire=new CandidateCalls(a,gen,sub);
    final CallSignalingDispatcher sink=new CallSignalingDispatcher(CallSignalingPort.OFF);
    JsonObject ready(){
        var o=JsonParser.parseString(wire.sync()).getAsJsonObject();
        o.remove("conversationId");o.remove("authorityId");o.addProperty("type","call.ready");return o;
    }
    @Test public void optInIsExplicitAndBound(){
        var legacy=JsonParser.parseString(wire.sync()).getAsJsonObject();
        assertFalse(legacy.has("freshNegotiationV1"));
        var fresh=JsonParser.parseString(wire.freshSync()).getAsJsonObject();
        assertTrue(fresh.remove("freshNegotiationV1").getAsBoolean());
        assertEquals(legacy,fresh);
        wire.retire();
        assertThrows(IllegalArgumentException.class,wire::freshSync);
    }
    @Test public void reconnectCarriesOnlyLeaseDeadline(){
        wire.inheritDeadline(15_000L);
        wire.retire();
        var next=new CandidateCalls(a,randomUUID(),randomUUID());
        next.inheritDeadline(wire.nextLeaseAt());
        next.inheritDeadline(0);
        assertEquals(15_000L,next.nextLeaseAt());
        assertFalse(next.reconciledHistory());
        assertThrows(IllegalArgumentException.class,next::history);
        assertFalse(next.authorized(a,gen,"nexa.premium.v1"));
    }
    @Test public void historyRequiresMatchingTerminalRow(){
        assertTrue(wire.route(ready().toString(),gen,a,sink));
        var event=JsonParser.parseString(wire.history()).getAsJsonObject();
        event.remove("authorityId");event.remove("subscriptionId");
        var rows=new JsonArray();event.add("items",rows);
        var row=new JsonObject();rows.add(row);
        row.addProperty("callId",a.id.toString());row.addProperty("mode","VIDEO");
        row.addProperty("state","MISSED");row.addProperty("started","2026-12-20T10:00:00Z");
        row.add("ended",JsonNull.INSTANCE);
        assertTrue(wire.route(event.toString(),gen,a,sink));assertNull(wire.terminalHistory());
        row.addProperty("ended","2026-12-20T10:00:30Z");
        assertTrue(wire.route(event.toString(),gen,a,sink));
        assertEquals(CallHistory.Outcome.MISSED,wire.terminalHistory());
        row.addProperty("callId",randomUUID().toString());
        assertTrue(wire.route(event.toString(),gen,a,sink));assertNull(wire.terminalHistory());
    }
    @Test public void handshake(){
        assertFalse(wire.authorized(a,gen,"nexa.premium.lab.v1"));
        assertFalse(wire.authorized(a,randomUUID(),"nexa.premium.v1"));
        assertThrows(IllegalArgumentException.class,()->wire.encode(gen,a,randomUUID(),INVITE,null,null));
        var o=ready();
        o.addProperty("extra",true);
        assertThrows(IllegalArgumentException.class,()->wire.route(o.toString(),gen,a,sink));
        o.remove("extra");o.addProperty("subscriptionId",randomUUID().toString());
        assertThrows(IllegalArgumentException.class,()->wire.route(o.toString(),gen,a,sink));
    }
    @Test public void payloadAndSize(){
        assertTrue(wire.route(ready().toString(),gen,a,sink));
        assertThrows(IllegalArgumentException.class,()->wire.encode(gen,a,randomUUID(),OFFER,null,null));
        assertThrows(IllegalArgumentException.class,()->wire.encode(gen,a,randomUUID(),ICE,"invalid",null));
        assertThrows(IllegalArgumentException.class,()->wire.encode(gen,a,randomUUID(),OFFER,"v".repeat(16384),null));
        var offer=JsonParser.parseString(wire.encode(gen,a,randomUUID(),OFFER,"v=0",null)).getAsJsonObject();
        assertEquals(11,offer.size());
        assertTrue(offer.get("ice").isJsonNull());
        offer.addProperty("sender",peer.toString());offer.addProperty("eventId",randomUUID().toString());
        offer.addProperty("revision",9);offer.addProperty("authorityId",randomUUID().toString());
        assertThrows(IllegalArgumentException.class,()->wire.route(offer.toString(),gen,a,sink));
    }
    @Test public void retirement(){
        assertTrue(wire.route(ready().toString(),gen,a,sink));
        wire.encode(gen,a,randomUUID(),HANGUP,null,null);
        assertThrows(IllegalArgumentException.class,()->wire.encode(gen,a,randomUUID(),INVITE,null,null));
        wire.retire();
        assertFalse(wire.authorized(a,gen,"nexa.premium.v1"));
        assertThrows(IllegalArgumentException.class,wire::history);
    }
}
