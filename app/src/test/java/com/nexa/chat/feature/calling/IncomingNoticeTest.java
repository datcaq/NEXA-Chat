package com.nexa.chat.feature.calling;

import com.google.gson.JsonObject;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public class IncomingNoticeTest {
    private final JsonObject frame=new JsonObject();
    public IncomingNoticeTest(){
        for(String key:new String[]{"sender","operationId","eventId","callId","authorityId","conversationId","connectionGeneration"})
            frame.addProperty(key,UUID.randomUUID().toString());
        frame.addProperty("type","call.incoming");
        frame.addProperty("kind","INVITE");
        frame.addProperty("mode","VOICE");
        frame.addProperty("revision",1);
        frame.addProperty("expiresAt","2026-12-22T14:00:00Z");
    }
    @Test public void identityAndDeadline(){
        var n=new IncomingNotice(frame);
        assertTrue(n.scoped(n.generation,n.sender,n.conversation,n.authority));
        assertFalse(n.scoped(UUID.randomUUID(),n.sender,n.conversation,n.authority));
        assertFalse(n.scoped(n.generation,UUID.randomUUID(),n.conversation,n.authority));
        assertFalse(n.scoped(n.generation,n.sender,UUID.randomUUID(),n.authority));
        assertFalse(n.scoped(n.generation,n.sender,n.conversation,UUID.randomUUID()));
        assertEquals(0,n.remaining(0));
        assertEquals(0,n.remaining(n.expires));
        assertEquals(1,n.remaining(n.expires-1));
    }
    @Test public void cancellationRequiresSecondRevision(){
        frame.addProperty("kind","CANCEL");
        assertThrows(IllegalArgumentException.class,()->new IncomingNotice(frame));
        frame.addProperty("revision",2);
        assertTrue(new IncomingNotice(frame).cancel);
    }
    @Test public void rejectPayloadAndUnknownMode(){
        frame.addProperty("sdp","forbidden");
        assertThrows(IllegalArgumentException.class,()->new IncomingNotice(frame));
        frame.remove("sdp");
        frame.addProperty("mode","GROUP");
        assertThrows(IllegalArgumentException.class,()->new IncomingNotice(frame));
    }
}
