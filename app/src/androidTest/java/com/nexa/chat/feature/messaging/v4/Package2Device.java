package com.nexa.chat.feature.messaging.v4;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.UUID;
import okhttp3.*;
import static com.nexa.chat.feature.messaging.v4.MessagingContract.*;
import static org.junit.Assert.*;

public final class Package2Device {
    public static void denied(int status,Runnable task){
        try{task.run();fail("expected denial");}
        catch(RequestTransport.Denied e){assertEquals(status,e.status);}
    }
    static JsonObject operation(UUID recipient){
        JsonObject data=new JsonObject();
        data.addProperty("operationId",UUID.randomUUID().toString());
        data.addProperty("recipientId",recipient.toString());
        return data;
    }
    public static void expiry(Scope a,Scope c,Package2Http x,Package2Http z,boolean seed){
        String base="/api/v1/message-requests";
        if(seed){
            var sent=x.post(a,base,operation(c.account()));
            JsonObject stale=new JsonObject();
            stale.addProperty("operationId",UUID.randomUUID().toString());
            stale.addProperty("expectedRevision",sent.get("revision").getAsLong()+1);
            denied(409,()->z.post(c,base+"/"+sent.get("id").getAsString()+"/accept",stale));
            return;
        }
        for(var row:z.requests.refresh(1))if(row.sender.equals(a.account())){
            assertEquals(Status.EXPIRED,z.requests.detail(row.id).status);
            assertFalse(z.requests.submit(new Command(c,row.id,Action.ACCEPT,row.revision,null)));
            JsonObject decision=new JsonObject();
            decision.addProperty("operationId",UUID.randomUUID().toString());
            decision.addProperty("expectedRevision",1);
            denied(409,()->z.post(c,base+"/"+row.id+"/accept",decision));
            denied(409,()->x.post(a,base,operation(c.account())));
            return;
        }
        fail("Missing expired request");
    }
    /** Resume only an explicitly selected interrupted lab run. Never replay a pending operation. */
    public static void run(Scope a,HttpUrl one,OkHttpClient first,Scope b,HttpUrl two,OkHttpClient second,
                           Scope c,OkHttpClient third){
        run(a,one,first,b,two,second,c,third,false);
    }
    public static void run(Scope a,HttpUrl one,OkHttpClient first,Scope b,HttpUrl two,OkHttpClient second,
                           Scope c,OkHttpClient third,boolean resume){
        String path="/api/v1/message-requests";
        try(var x=new Package2Http(a,()->a,one,first);
            var y=new Package2Http(b,()->b,two,second);
            var z=new Package2Http(c,()->c,one,third)){
            var token=y.code(null);
            assertEquals(b.account().toString(),x.code(token.get("opaque").getAsString()).get("peer").getAsString());
            var rotated=y.code(null);
            denied(404,()->x.code(token.get("opaque").getAsString()));
            y.revoke();
            denied(404,()->x.code(rotated.get("opaque").getAsString()));
            var badge=y.get(b,"/api/v1/inbox/global-unread");
            UUID id;
            if (resume) {
                var existing=y.requests.refresh(1);
                assertEquals(1,existing.size());
                var row=existing.get(0);
                assertEquals(a.account(),row.sender);
                assertEquals(Status.PENDING,row.status);
                id=row.id;
            } else {
                var data=operation(b.account());
                var sent=x.post(a,path,data);
                assertEquals(sent,x.post(a,path,data));
                id=UUID.fromString(sent.get("id").getAsString());
            }
            denied(404,()->z.requests.detail(id));
            denied(409,()->y.post(b,path,operation(a.account())));
            var incoming=y.requests;
            incoming.refresh(1);
            assertEquals(Integer.valueOf(1),incoming.unread());
            assertEquals(badge,y.get(b,"/api/v1/inbox/global-unread"));
            var pending=incoming.detail(id);
            assertTrue(incoming.submit(new Command(b,id,Action.REJECT,pending.revision,null)));
            assertNotNull(x.rejected(id));
            denied(409,()->x.post(a,path,operation(b.account())));
            z.requests.refresh();
            assertTrue(z.requests.submit(new Command(c,b.account(),Action.REQUEST,null,null)));
            incoming.invalidate();
            assertNull(incoming.unread());
            var rows=incoming.refresh(1);
            assertEquals(2,rows.size());
            for(var row:rows) if(row.sender.equals(c.account()))
                assertTrue(incoming.submit(new Command(b,row.id,Action.ACCEPT,row.revision,null)));
            incoming.refresh(50);
            assertEquals(Integer.valueOf(0),incoming.unread());
            incoming.close();
            assertNull(incoming.unread());
        }
    }
}
