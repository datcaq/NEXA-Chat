package com.nexa.chat.feature.calling;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.UUID;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;
import org.junit.Test;

public class PreOfferRecoveryTest {
    final Scope owner=new Scope(randomUUID(),randomUUID(),randomUUID());
    final UUID call=randomUUID(),old=randomUUID(),sub=randomUUID(),fresh=randomUUID(),next=randomUUID();
    final ChatAdmission chat=new ChatAdmission(owner,Type.DIRECT,randomUUID(),randomUUID(),1);
    final JsonObject history=new JsonObject(),row=new JsonObject();
    public PreOfferRecoveryTest(){
        history.addProperty("type","call.history");
        history.addProperty("connectionGeneration",fresh.toString());
        history.addProperty("conversationId",chat.conversation.toString());
        row.addProperty("callId",call.toString());
        row.addProperty("mode","VOICE");
        row.addProperty("state","ACCEPTED");
        row.addProperty("started","2026-12-01T00:00:00Z");
        row.add("ended",JsonNull.INSTANCE);
        JsonArray items=new JsonArray();items.add(row);history.add("items",items);
    }
    PreOfferRecovery ticket(){return new PreOfferRecovery(chat,call,old,sub,0,false,false);}
    @Test public void onlyOnceBeforeOffer(){
        var t=ticket();
        assertTrue(t.reconcile(chat,fresh,next,60000,history));
        assertFalse(t.reconcile(chat,fresh,next,60000,history));
        assertFalse(ticket().reconcile(chat,fresh,next,60001,history));
        assertFalse(new PreOfferRecovery(chat,call,old,sub,0,true,false).reconcile(chat,fresh,next,1,history));
    }
    @Test public void revokedAndStale(){
        assertFalse(ticket().reconcile(chat,old,next,1,history));
        assertFalse(ticket().reconcile(chat,fresh,sub,1,history));
        assertFalse(ticket().reconcile(new ChatAdmission(owner,Type.DIRECT,chat.conversation,chat.lineage,2),fresh,next,1,history));
        assertFalse(ticket().reconcile(new ChatAdmission(new Scope(owner.account(),randomUUID(),randomUUID()),
                Type.DIRECT,chat.conversation,chat.lineage,1),fresh,next,1,history));
        row.addProperty("state","ENDED");
        assertFalse(ticket().reconcile(chat,fresh,next,1,history));
    }
}
