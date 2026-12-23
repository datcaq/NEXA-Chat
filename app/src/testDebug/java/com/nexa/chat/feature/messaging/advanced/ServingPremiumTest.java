package com.nexa.chat.feature.messaging.advanced;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire;
import java.util.UUID;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;

public class ServingPremiumTest {
    private final UUID gen=randomUUID(), sub=randomUUID(), mid=randomUUID();
    private final ChatAdmission owner=new ChatAdmission(new Scope(randomUUID(),randomUUID(),randomUUID()),
            Type.DIRECT,randomUUID(),randomUUID(),1);
    private boolean current=true;

    private PremiumInboxWire.Capabilities caps(String extra) throws Exception {
        return PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true"+extra+"}}");
    }

    private ServingPremium bind(boolean reactions) throws Exception {
        var caps=caps(",\"premium-wss.v1\":true,\"reaction.v1\":"+reactions);
        var request=new Request.Builder().url("https://127.0.0.1:36444/realtime");
        ServingPremium.offer(request,caps);
        var response=new Response.Builder().request(request.build()).code(101).message("upgrade")
                .protocol(Protocol.HTTP_1_1).header("Sec-WebSocket-Protocol","nexa.premium.v1").build();
        return new ServingPremium(owner,caps,response,gen,sub,()->current);
    }

    @Test public void discoveryOffDoesNotOfferOrAllowMutations() throws Exception {
        for(String extra:new String[]{"",",\"premium-wss.v1\":false,\"reaction.v1\":false"}){
            var request=new Request.Builder().url("https://127.0.0.1:36444/realtime");
            ServingPremium.offer(request,caps(extra));
            assertNull(request.build().header("Sec-WebSocket-Protocol"));
            assertFalse(caps(extra).reaction);
        }
        var port=bind(false);
        assertThrows(IllegalStateException.class,()->port.request(HttpUrl.get("https://127.0.0.1:36444"),
                mid,randomUUID(),"0","👍"));
    }

    private JsonObject state(){
        var row=new JsonObject();
        row.addProperty("messageId",mid.toString());
        row.addProperty("revision","0");
        row.add("mine",JsonNull.INSTANCE);
        row.addProperty("scope","DIRECT_VISIBLE");
        row.add("counts",new JsonObject());
        return row;
    }

    @Test public void peerRefreshAndRetirement() throws Exception {
        var port=bind(true);
        var dto=state();
        assertTrue(port.reconcile(mid,dto).counts.isEmpty());
        dto.getAsJsonObject("counts").addProperty("👍","1");
        assertEquals(1,port.reconcile(mid,dto).counts.size());
        current=false;
        assertNull(port.get(mid));
        current=true;
        assertThrows(IllegalStateException.class,()->port.reconcile(mid,dto));
    }

    @Test public void dedupeUsesEventNotRevisionAndVisibilityRetires() throws Exception {
        var port=bind(true);
        var event=new JsonObject();
        event.addProperty("eventId",randomUUID().toString());
        event.addProperty("kind","SUMMARY_CHANGED");
        event.addProperty("conversationType","DIRECT");
        event.addProperty("conversationId",owner.conversation.toString());
        event.addProperty("lineage",owner.lineage.toString());
        event.addProperty("visibilityRevision","1");
        event.addProperty("revision","1");
        event.add("payload",new JsonObject());
        assertFalse(port.invalidate(randomUUID(),event));
        assertTrue(port.invalidate(gen,event));
        assertFalse(port.invalidate(gen,event));
        event.addProperty("eventId",randomUUID().toString());
        assertTrue(port.invalidate(gen,event));
        port.reconcile(mid,state());
        event.addProperty("visibilityRevision","2");
        assertFalse(port.invalidate(gen,event));
        assertNull(port.get(mid));
    }
}
