package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.advanced.ServingReactionWire;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.UUID;
import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;

public class ServingForegroundTest {
    private final UUID room = randomUUID(), lineage = randomUUID(), id = randomUUID();
    private final ChatAdmission owner = new ChatAdmission(new Scope(randomUUID(),randomUUID(),randomUUID()),
            Type.DIRECT,room,lineage,1);

    @Test public void distinctEventsAtSameRevisionInvalidateButReplayDoesNot() throws Exception {
        var caps = PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":true,"
                + "\"reaction.v1\":true,\"premium-wss.v1\":true}}");
        var events = new PremiumEvents();
        var e = new JsonObject();
        e.addProperty("conversationId",room.toString());
        e.addProperty("lineage",lineage.toString());
        e.addProperty("conversationType","DIRECT");
        e.addProperty("kind","SUMMARY_CHANGED");
        e.addProperty("visibilityRevision","1");
        e.addProperty("revision","1");
        e.add("payload",new JsonObject());
        for (int i=0; i<2; i++) {
            e.addProperty("eventId",randomUUID().toString());
            assertFalse(events.invalidates(e.toString(),false,caps,room,false,lineage,"1"));
            assertFalse(events.invalidates(e.toString(),true,caps,room,false,randomUUID(),"1"));
            assertTrue(events.invalidates(e.toString(),true,caps,room,false,lineage,"1"));
            assertFalse(events.invalidates(e.toString(),true,caps,room,false,lineage,"1"));
        }
    }

    @Test public void groupCallInvalidationsWithoutReactionsRejectReplayAndWrongPeriod() throws Exception {
        var caps = PremiumInboxWire.capabilities("{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":true,"
                + "\"reaction.v1\":false,\"premium-wss.v1\":true}}");
        var events = new PremiumEvents();
        var e = new JsonObject();
        e.addProperty("conversationId",room.toString());
        e.addProperty("lineage",lineage.toString());
        e.addProperty("conversationType","GROUP");
        e.addProperty("kind","SUMMARY_CHANGED");
        e.addProperty("visibilityRevision","1");
        e.addProperty("revision","1");
        e.add("payload",new JsonObject());
        for (int i=0; i<2; i++) {
            e.addProperty("eventId",randomUUID().toString());
            assertFalse(events.invalidates(e.toString(),false,caps,room,true,lineage,"1"));
            assertFalse(events.invalidates(e.toString(),true,caps,room,true,randomUUID(),"1"));
            assertTrue(events.invalidates(e.toString(),true,caps,room,true,lineage,"1"));
            assertFalse(events.invalidates(e.toString(),true,caps,room,true,lineage,"1"));
        }
    }

    @Test public void noNetworkBeforeEchoOrAfterRetirement() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var session = new ServingReactions(request -> {
            calls.incrementAndGet();
            assertEquals(lineage.toString(),request.header("X-Direct-Authority"));
            assertEquals("GET",request.method());
            throw new IllegalStateException();
        },HttpUrl.get("https://127.0.0.1/"),Runnable::run,owner,()->owner,()->fail());
        session.actions.replaceVisible(java.util.Collections.singletonList(session.actions.row(id,null,null)));
        session.visible(id);
        assertEquals(0,calls.get());
        session.connected();
        assertEquals(1,calls.get());
        session.close();
        session.refresh();
        assertEquals(1,calls.get());
        assertFalse(session.actions.current());
    }

    @Test(expected=IllegalArgumentException.class) public void cleartextRejected() {
        ServingReactionWire.request(HttpUrl.get("http://localhost/"),owner,id,null,null,null);
    }
}
