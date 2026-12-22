package com.nexa.chat.feature.messaging.realtime;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import org.junit.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.Assert.*;

public class SessionAlertsTest {
    private final UUID id=UUID.randomUUID(), grant=UUID.randomUUID();
    private Summary row(Type type,UUID line,String sequence,boolean own,Integer unread){
        return new Summary(id,type,null,null,Instant.EPOCH,"1","1",
                type==Type.DIRECT?line:null,type==Type.GROUP?line:null,
                sequence==null?null:new Preview(UUID.nameUUIDFromBytes(sequence.getBytes()),sequence,own,null,"TEXT",null),unread,null);
    }
    @Test public void activeRoomSuppressesOnlyVisibleConversation(){
        assertTrue(SessionAlerts.notifyRoom(null,id,true));
        assertTrue(SessionAlerts.notifyRoom(UUID.randomUUID(),id,true));
        assertFalse(SessionAlerts.notifyRoom(id,id,true));
        assertTrue(SessionAlerts.notifyRoom(id,id,false));
    }
    @Test public void onlyFreshIncomingInSamePeriod(){
        for(Type type:Type.values()){
            var before=row(type,grant,"9",false,1);
            assertTrue(SessionAlerts.newer(before,row(type,grant,"10",false,2)));
            assertFalse(SessionAlerts.newer(before,row(type,UUID.randomUUID(),"10",false,2)));
            assertFalse(SessionAlerts.newer(before,row(type,grant,"10",true,1)));
            assertFalse(SessionAlerts.newer(before,before));
            assertFalse(SessionAlerts.newer(before,row(type,grant,"8",false,1)));
        }
    }
    @Test public void knownReadAndUnseededAreSuppressed(){
        var before=row(Type.DIRECT,grant,null,false,0);
        assertFalse(SessionAlerts.newer(before,row(Type.DIRECT,grant,"1",false,0)));
        var unknown=row(Type.DIRECT,grant,"1",false,null);
        assertTrue(SessionAlerts.newer(before,unknown));
        assertNull(unknown.unreadCount());
        var fresh=row(Type.DIRECT,grant,"1",false,1);
        assertFalse(SessionAlerts.newer(null,fresh));
        assertTrue(SessionAlerts.newer(before,fresh));
    }
}
