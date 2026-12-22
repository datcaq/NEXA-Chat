package com.nexa.chat.feature.calling;

import com.google.gson.JsonObject;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.UUID;
import okhttp3.*;
import static com.nexa.chat.feature.calling.GroupSfuHttp.Action.*;
import static com.nexa.chat.feature.calling.GroupSfuHttp.Mode.VOICE;
import static org.junit.Assert.*;

public final class GroupSfuDevice {
    private static GroupSfuHttp client(Scope s,HttpUrl origin,OkHttpClient http,JsonObject item){
        ChatAdmission chat=new ChatAdmission(s,Type.GROUP,UUID.fromString(item.get("conversationId").getAsString()),
            UUID.fromString(item.get("membershipPeriod").getAsString()),item.get("visibilityRevision").getAsLong());
        return new GroupSfuHttp(chat,()->chat,origin,http);
    }
    private static void denied(GroupSfuHttp client,UUID call)throws Exception{
        try{client.admission(call);fail("Unexpected admission");}
        catch(GroupSfuHttp.Denied expected){assertEquals(404,expected.status);}
    }
    public interface Retirement {void run() throws Exception;}
    public static void retire(OkHttpClient bare,Scope a,HttpUrl one,OkHttpClient first,JsonObject left,
                              Scope b,HttpUrl two,OkHttpClient second,JsonObject right,
                              Retirement cut,Retirement disband,boolean logout)throws Exception{
        try(var x=client(a,one,first,left);var y=client(b,two,second,right)){
            if (bare != null && "true".equals(androidx.test.platform.app.InstrumentationRegistry
                    .getArguments().getString("tv2GroupHost"))) {
                try (var caller = client(a,one,first,left); var guest = client(b,two,second,right)) {
                    Class.forName("com.nexa.chat.feature.calling.NativeGroup").getMethod("hostFlow",
                            OkHttpClient.class,GroupSfuHttp.class,GroupSfuHttp.class).invoke(null,bare,caller,guest);
                }
            }
            UUID call=x.mutate(INVITE,VOICE,UUID.randomUUID(),null).call;
            assertEquals("ACCEPTED",y.mutate(JOIN,VOICE,UUID.randomUUID(),call).state);
            try(var host=x.admission(call);var member=y.admission(call)){
                assertNotEquals(host.participant,member.participant);
                if(bare==null)cut.run();
                else try{Class.forName("com.nexa.chat.feature.calling.NativeGroup").getMethod("run",OkHttpClient.class,
                        GroupSfuHttp.Lease.class,GroupSfuHttp.Lease.class,Runnable.class).invoke(null,bare,host,member,
                        (Runnable)()->{try{cut.run();}catch(Exception e){throw new IllegalStateException("retirement failed");}});}
                catch(ReflectiveOperationException failure){
                    disband.run();
                    throw failure;
                }
                try{y.admission(call);fail("retired participant");}
                catch(GroupSfuHttp.Denied e){assertEquals(logout?401:404,e.status);}
                disband.run();
                denied(x,call);
            }
        }
    }
    public static void run(Scope a,HttpUrl one,OkHttpClient first,JsonObject left,
                           Scope b,HttpUrl two,OkHttpClient second,JsonObject right,
                           Scope c,HttpUrl third,OkHttpClient outsider)throws Exception{
        try(var x=client(a,one,first,left);var y=client(b,two,second,right);var z=client(c,third,outsider,right)){
            UUID op=UUID.randomUUID();
            var ringing=x.mutate(INVITE,VOICE,op,null);
            assertEquals("RINGING",ringing.state);
            UUID call=ringing.call;
            var visible=y.currentCall();
            assertEquals(call,visible.call);
            assertEquals("RINGING",visible.state);
            assertEquals(VOICE,visible.mode);
            assertEquals(call,x.mutate(INVITE,VOICE,op,null).call);
            var joined=y.mutate(JOIN,VOICE,UUID.randomUUID(),call);
            assertEquals("ACCEPTED",joined.state);
            assertTrue(joined.revision>ringing.revision);
            assertEquals("ACCEPTED",x.currentCall().state);
            assertEquals(joined.revision,y.currentCall().revision);
            denied(z,call);
            try(var host=x.admission(call);var guest=y.admission(call)){
                assertEquals(call,host.room);
                assertEquals(call,guest.room);
                assertNotEquals(host.participant,guest.participant);
                // Probe DNS only, never forward the bearer or admission to another origin.
                try{
                    first.dns().lookup("nexa-stage.test");
                    android.util.Log.i("P2Sfu","DNS resolved, media not established");
                }catch(java.net.UnknownHostException e){
                    android.util.Log.i("P2Sfu","Docker-only hostname unresolved");
                }
            }
            assertEquals("ACCEPTED",y.mutate(LEAVE,VOICE,UUID.randomUUID(),call).state);
            denied(y,call);
            assertEquals("ENDED",x.mutate(HANGUP,VOICE,UUID.randomUUID(),call).state);
            denied(x,call);
        }
    }
}
