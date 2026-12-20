package com.nexa.chat.feature.messaging.realtime;

import android.util.Log;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.auth.session.GroupTestSession;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javax.net.ssl.*;
import okhttp3.*;
import org.junit.*;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;

/** Explicit, one-use input from a private disposable runner. No default network activity. */
public class GroupLifecycleExecutableTest {
    private static final String GROUPS="/api/v1/groups";
    private static final MediaType JSON=MediaType.get("application/json");
    private static final String TAG="NexaGroupEvidence";
    private static JsonObject json(Object... fields) {
        JsonObject j=new JsonObject();
        for(int i=0;i<fields.length;i+=2) j.add(fields[i].toString(),new Gson().toJsonTree(fields[i+1]));
        return j;
    }
    private static UUID id(JsonObject j,String field) { return GroupChatWire.uuid(j,field); }
    private static RequestBody body(JsonObject j) { return RequestBody.create(j.toString(),JSON); }

    private static final class Client implements AutoCloseable {
        final HttpUrl origin;
        final Scope scope;
        final OkHttpClient http, writer;
        final HttpUrl app, replica;
        final OkHttpClient publisher;
        final String release;
        final BlockingQueue<String> events=new LinkedBlockingQueue<>();
        WebSocket socket;
        UUID generation;
        Client(int port,OkHttpClient template,JsonObject login,String release) throws Exception {
            this.release=release;
            boolean reverse="true".equals(InstrumentationRegistry.getArguments().getString("tv2AdbReverse"));
            origin=HttpUrl.get("https://"+(reverse ? "127.0.0.1" : "10.0.2.2")+":"+port);
            JsonObject response=execute(template,new Request.Builder().url(origin.resolve("/api/v1/auth/login"))
                    .post(body(login)).build(),200).getAsJsonObject();
            http=GroupTestSession.bind(template,origin,response.get("accessToken").getAsString());
            app=origin.newBuilder().port(36444).build();
            replica=origin.newBuilder().port(36445).build();
            writer=GroupTestSession.bind(template,app,response.get("accessToken").getAsString());
            publisher=GroupTestSession.bind(template,replica,response.get("accessToken").getAsString());
            UUID actor=id(get("/api/v1/users/me"),"id");
            scope=new Scope(actor,randomUUID(),id(response,"sessionId"));
        }

        static JsonElement execute(OkHttpClient client,Request request,int... expected) throws Exception {
            try(Response reply=client.newCall(request).execute()) {
                assertTrue(request.method()+" status "+reply.code(),Arrays.stream(expected).anyMatch(code -> code==reply.code()));
                return reply.code()==204 ? JsonNull.INSTANCE : JsonParser.parseString(reply.body().string());
            }
        }
        JsonElement request(String method,String path,JsonObject data,int status) throws Exception {
            return execute(http,new Request.Builder().url(origin.resolve(path)).method(method,
                    data==null ? (method.equals("POST") ? RequestBody.create(new byte[0],null) : null)
                            : body(data)).build(),status);
        }
        JsonObject get(String path) throws Exception { return request("GET",path,null,200).getAsJsonObject(); }
        GroupLifecycle lifecycle(UUID room,List<UUID> changes) {
            return new GroupLifecycle(scope,app,room,release,()->true,GroupAuthorityResolver.scoped(writer),
                    Runnable::run,(g,p)->{assertEquals(room,g); changes.add(p);});
        }
        GroupCandidateWire authority(UUID room) throws Exception {
            return new GroupCandidateWire(room,scope.account(),scope.sessionId(),get(GROUPS+"/"+room+"/membership-authority"));
        }
        void connect() throws Exception {
            UUID old=generation;
            if(socket!=null) socket.cancel();
            events.clear();
            socket=http.newWebSocket(new Request.Builder().url(origin.resolve("/realtime")).build(),new WebSocketListener(){
                public void onMessage(WebSocket ws,String text){if(ws==socket) events.add(text);}
            });
            var ready=frame("connection.ready");
            assertEquals(scope.account(),id(ready,"authenticatedUserId"));
            generation=id(ready,"connectionGeneration");
            assertNotEquals(old,generation);
        }
        JsonObject frame(String expected) throws Exception {
            String input=events.poll(8,TimeUnit.SECONDS);
            assertNotNull("missing "+expected,input);
            var frame=JsonParser.parseString(input).getAsJsonObject();
            assertEquals(expected,frame.get("type").getAsString());
            return frame;
        }
        GroupSubscriptionCycle.Binding subscribe(GroupCandidateWire snapshot,Runnable clear) throws Exception {
            var cycle=new GroupSubscriptionCycle(snapshot,generation,()->true,clear);
            var attempt=cycle.start(origin);
            var response=execute(http,attempt.request,201).getAsJsonObject();
            var binding=attempt.complete(201,response);
            assertNotNull(binding);
            return binding;
        }
        public void close(){ if(socket!=null)socket.cancel(); }
    }

    private static GroupLifecycle.Result command(Function<Consumer<GroupLifecycle.Result>,Boolean> send,
                                                  int expected) throws Exception {
        var future=new CompletableFuture<GroupLifecycle.Result>();
        assertTrue(send.apply(future::complete));
        var result=future.get(12,TimeUnit.SECONDS);
        assertEquals(expected,result.status);
        return result;
    }

    private static UUID create(Client a) throws Exception {
        var req=new Request.Builder().url(a.origin.resolve(GROUPS)).header("Idempotency-Key",randomUUID().toString())
                .post(body(json("name","TV2 acceptance","inviteeUserIds",new JsonArray()))).build();
        return id(Client.execute(a.http,req,201).getAsJsonObject().getAsJsonObject("group")
                .getAsJsonObject("conversation"),"id");
    }
    private static void join(Client a,Client b,UUID group) throws Exception {
        var invitation=a.request("POST",GROUPS+"/"+group+"/invitations",
                json("inviteeUserIds",Collections.singletonList(b.scope.account())),200).getAsJsonArray().get(0).getAsJsonObject();
        String path="/api/v1/group-invitations/"+id(invitation,"id")+"/accept";
        b.request("POST",path,null,200);
        assertEquals("INVITATION_PROCESSED",b.request("POST",path,null,409).getAsJsonObject().get("code").getAsString());
    }
    private static void deny(Client b,UUID room) throws Exception {
        b.request("GET",GROUPS+"/"+room+"/membership-authority",null,404);
        var req=new Request.Builder().url(b.origin.resolve("/realtime/subscriptions"))
                .header("X-Realtime-Connection",b.generation.toString()).header("X-Nexa-Retirement","1")
                .post(body(json("conversationId",room))).build();
        Client.execute(b.http,req,404);
    }
    private static void retire(Client b,GroupSubscriptionCycle.Binding binding,long start,String action) throws Exception {
        var frame=b.frame("subscription.retired");
        assertTrue("retired binding",binding.retired(frame));
        long ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
        Log.i(TAG,"H06 "+action+" 204 matched retirement in "+ms+"ms");
        assertTrue(ms<8000);
    }

    @Test public void twoClientsAppAndReplica() throws Exception {
        Assume.assumeTrue("Requires verified disposable stack",
                "true".equals(InstrumentationRegistry.getArguments().getString("tv2GroupCandidate")));
        File input=new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(),"group-input");
        JsonObject cfg;
        try(var reader=new InputStreamReader(new FileInputStream(input),StandardCharsets.UTF_8)){
            cfg=JsonParser.parseReader(reader).getAsJsonObject();
        } finally { input.delete(); }
        var store=KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null);
        store.setCertificateEntry("disposable",CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(cfg.get("ca").getAsString().getBytes(StandardCharsets.US_ASCII))));
        var factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        var tm=(X509TrustManager)factory.getTrustManagers()[0];
        var tls=SSLContext.getInstance("TLS");
        tls.init(null,new TrustManager[]{tm},null);
        var client=new OkHttpClient.Builder().sslSocketFactory(tls.getSocketFactory(),tm)
                .followRedirects(false).retryOnConnectionFailure(false).build();
        String release=cfg.get("release").getAsString();
        var args=InstrumentationRegistry.getArguments();
        boolean trial="true".equals(args.getString("tv2WireTrial"));
        if(trial) {
            assertTrue(com.nexa.chat.BuildConfig.PREMIUM_WIRE_TRIAL);
            try(Client a=new Client(33444,client,cfg.getAsJsonObject("a"),release);
                Client b=new Client(33445,client,cfg.getAsJsonObject("b"),release)){
                com.nexa.chat.lab.WireDevice.run(a.scope,a.origin,a.http,a.get("/api/v1/inbox").getAsJsonArray("items"),
                        b.scope,b.origin,b.http,b.get("/api/v1/inbox").getAsJsonArray("items"));
            }
            return;
        }
        boolean checkDirect="true".equals(args.getString("tv2Direct"));
        boolean same=checkDirect && !"true".equals(args.getString("tv2CrossNode"));
        try(Client a=new Client(same ? 36445 : 36444,client,cfg.getAsJsonObject("a"),release);
            Client b=new Client(36445,client,cfg.getAsJsonObject("b"),release)){
            assertNotEquals(a.scope.account(),b.scope.account());
            if(checkDirect) direct(a,b); else exercise(a,b);
        }
    }

    private static UUID directSubscribe(Client client, UUID room) throws Exception {
        var response=Client.execute(client.http,new Request.Builder()
                .url(client.origin.resolve("/realtime/subscriptions"))
                .header("X-Realtime-Connection",client.generation.toString())
                .post(body(json("conversationId",room))).build(),201).getAsJsonObject();
        assertEquals(client.generation,id(response,"connectionGeneration"));
        return id(response,"subscriptionId");
    }

    private static void receipts(Client a, Client b, UUID room, UUID mid, UUID grantA, UUID grantB) throws Exception {
        var owner = new LinkedBlockingQueue<Runnable>();
        try (var sender = com.nexa.chat.feature.messaging.inbox.ReceiptFixture.open(a.http,a.origin,a.scope,
                     a.get("/api/v1/inbox").toString(),a.get("/api/v1/capabilities").toString(),room,owner::add);
             var recipient = com.nexa.chat.feature.messaging.inbox.ReceiptFixture.open(b.http,b.origin,b.scope,
                     b.get("/api/v1/inbox").toString(),b.get("/api/v1/capabilities").toString(),room,owner::add)) {
            for (int pass=0;pass<2;pass++) {
                var request = new Request.Builder().url(a.origin.resolve("/api/v1/conversations/"+room+"/messages?limit=100"));
                assertFalse(sender.scopedHistory(request,room,randomUUID()));
                assertTrue(sender.scopedHistory(request,room,grantA));
                var rows = Client.execute(a.http,request.build(),200).getAsJsonObject().getAsJsonArray("items");
                var entries = new ArrayList<org.json.JSONObject>();
                for (var row : rows) if (mid.equals(id(row.getAsJsonObject(),"messageId")))
                    entries.add(new org.json.JSONObject(row.toString()));
                assertEquals(1,entries.size());
                sender.reconcile(room,grantA,entries);
                if (pass==0) {
                    assertNull(sender.receipt(mid));
                    recipient.received(room,grantB,mid,a.scope.account());
                    var completion = owner.poll(10,TimeUnit.SECONDS);
                    assertNotNull(completion);
                    completion.run();
                } else {
                    assertEquals(com.nexa.chat.feature.messaging.inbox.DirectReceiptClient.State.DELIVERED,
                            sender.receipt(mid));
                    sender.close();
                    assertNull(sender.receipt(mid));
                }
            }
        }
    }

    private static void direct(Client a, Client b) throws Exception {
        String open="/api/v1/conversations/direct";
        var left=Client.execute(a.http,new Request.Builder().url(a.origin.resolve(open))
                .post(body(json("peerUserId",b.scope.account()))).build(),200,201).getAsJsonObject();
        var right=b.request("POST",open,json("peerUserId",a.scope.account()),200).getAsJsonObject();
        UUID room=id(left,"id");
        assertEquals(room,id(right,"id"));
        id(right,"directAuthorityId");
        a.connect();
        directSubscribe(a,room);
        b.connect();
        int missing=0;
        for(int round=0;round<2;round++){
            if(round==1){
                UUID stale=b.generation;
                b.connect();
                Client.execute(b.http,new Request.Builder().url(b.origin.resolve("/realtime/subscriptions"))
                        .header("X-Realtime-Connection",stale.toString())
                        .post(body(json("conversationId",room))).build(),404);
            }
            UUID subscription=directSubscribe(b,room);
            UUID key=randomUUID();
            var op=json("type","message.send","schemaVersion",1,"conversationId",room,
                    "payload",json("clientMessageId",key,"directAuthorityId",id(left,"directAuthorityId"),
                            "body","Disposable correlation check"));
            long start=android.os.SystemClock.elapsedRealtime();
            assertTrue(a.socket.send(op.toString()));
            var ack=a.frame("message.ack").getAsJsonObject("payload");
            assertTrue(ack.get("persisted").getAsBoolean());
            assertEquals(key,id(ack,"clientMessageId"));
            UUID mid=id(ack,"messageId");
            long ackMs=android.os.SystemClock.elapsedRealtime()-start;
            String text=b.events.poll(8,TimeUnit.SECONDS);
            long liveMs=android.os.SystemClock.elapsedRealtime()-start;
            assertTrue(a.socket.send(op.toString()));
            assertEquals(ack,a.frame("message.ack").getAsJsonObject("payload"));
            int count=0;
            for(var entry:b.get("/api/v1/conversations/"+room+"/messages").getAsJsonArray("items")){
                var row=entry.getAsJsonObject();
                if(!mid.equals(id(row,"messageId"))) continue;
                assertEquals(key,id(row,"clientMessageId"));
                assertEquals(ack.get("serverSequence"),row.get("serverSequence"));
                count++;
            }
            assertEquals(1,count);
            String trace="DIRECT "+a.origin.port()+"->"+b.origin.port()+" round="+round
                    +" ACK="+ackMs+"ms HISTORY=1 replay=matched";
            if(text==null) Log.e(TAG,trace+" missing LIVE 8000ms disposable messageId="+mid);
            if(text==null){missing++;continue;}
            var frame=JsonParser.parseString(text).getAsJsonObject();
            assertEquals("message.live",frame.get("type").getAsString());
            assertEquals(b.generation,id(frame,"connectionGeneration"));
            assertEquals(subscription,id(frame,"subscriptionId"));
            assertEquals(room,id(frame,"conversationId"));
            var payload=frame.getAsJsonObject("payload");
            assertEquals(mid,id(payload,"messageId"));
            assertEquals(ack.get("serverSequence"),payload.get("serverSequence"));
            assertNull("duplicate LIVE",b.events.poll(2200,TimeUnit.MILLISECONDS));
            Log.i(TAG,trace+" LIVE="+liveMs+"ms");
            if ("true".equals(InstrumentationRegistry.getArguments().getString("tv1Receipts")))
                receipts(a,b,room,mid,id(left,"directAuthorityId"),id(right,"directAuthorityId"));
        }
        assertEquals("missing DIRECT LIVE rounds",0,missing);
    }
    private void exercise(Client a,Client b) throws Exception {
        UUID room=create(a);
        UUID other=create(a);
        join(a,b,room);
        join(a,b,other);
        String path=GROUPS+"/"+room;
        String messages=path+"/messages";
        var changes=new ArrayList<UUID>();
        try(var owner=a.lifecycle(room,changes);var member=b.lifecycle(room,changes)){
            var first=command(owner::discover,200);
            assertEquals("OWNER",first.role);
            assertEquals("OWNER_TRANSFER_REQUIRED",command(owner::leave,409).code);
            var member1=command(member::discover,200);
            assertEquals("MEMBER",member1.role);
            assertEquals(member1.period,command(cb->owner.currentPeriod(b.scope.account(),cb),200).period);
            b.request("DELETE",path+"/members/"+a.scope.account()+"/periods/"+first.period,null,403);
            var sender=a.authority(room);
            for(int i=0;i<2;i++) Client.execute(a.http,sender.rest(a.origin,randomUUID(),"before"),201);
            String cursor=b.get(messages+"?limit=1").get("nextCursor").getAsString();
            for(String domain:new String[]{"archive","work-classification"}){
                String pref="/api/v1/users/me/"+domain;
                b.request("PUT",pref+"/"+room,json("operationId",randomUUID(),"authorityId",member1.period,
                        "expectedRevision",b.get(pref).get("revision").getAsLong(),
                        domain.equals("archive")?"archived":"work",true),200);
            }
            b.connect();
            var subscribed=b.authority(room);
            int[] cleared={0};
            var binding=b.subscribe(subscribed,()->cleared[0]++);
            var independent=b.authority(other);
            var retained=b.subscribe(independent,()->fail("unrelated retired"));
            long start=System.nanoTime();
            command(member::leave,204);
            retire(b,binding,start,"leave");
            assertEquals(1,cleared[0]);
            assertTrue(changes.contains(member1.period));
            a.get("/api/v1/users/me");
            var peer=a.authority(other);
            var ack=Client.execute(a.publisher,peer.rest(a.replica,randomUUID(),"unrelated"),201).getAsJsonObject();
            var live=b.frame("group.message.live");
            assertTrue(retained.matches(independent,b.generation,id(live,"subscriptionId")));
            assertEquals(id(ack,"messageId"),id(live.getAsJsonObject("payload"),"messageId"));
            Log.i(TAG,"unrelated room delivered on same generation");
            String leave=path+"/membership-periods/"+member1.period+"/leave";
            b.request("POST",leave,null,204);
            b.connect();
            deny(b,room);
            Client.execute(a.http,sender.rest(a.origin,randomUUID(),"gap"),201);
            join(a,b,room);
            var member2=command(member::discover,200);
            assertNotEquals(member1.period,member2.period);
            b.request("POST",leave,null,404);
            a.request("DELETE",path+"/members/"+b.scope.account()+"/periods/"+member1.period,null,404);
            for(String domain:new String[]{"archive","work-classification"})
                assertFalse(b.get("/api/v1/users/me/"+domain).getAsJsonArray("conversations")
                        .contains(new JsonPrimitive(room.toString())));
            assertTrue(b.get("/api/v1/inbox/global-unread").get("unreadCount").isJsonNull());
            var stale=Client.execute(b.http,GroupChatWire.historyRequest(b.origin,room,cursor,1),400);
            assertEquals("INVALID_CURSOR",stale.getAsJsonObject().get("code").getAsString());
            b.connect();
            var fresh=b.authority(room);
            assertEquals(member2.period,fresh.period);
            var rejoined=b.subscribe(fresh,()->cleared[0]++);
            assertTrue(b.get(messages).getAsJsonArray("items").isEmpty());
            UUID key=randomUUID();
            boolean cross="true".equals(InstrumentationRegistry.getArguments().getString("tv2CrossNode"));
            var packet=sender.rest(cross ? a.app : a.replica,key,"first eligible");
            var publisher=cross ? a.writer : a.publisher;
            var confirmed=Client.execute(publisher,packet,201).getAsJsonObject();
            var history=GroupChatWire.History.parse(room,b.get(messages).toString());
            assertEquals(1,history.items.size());
            assertEquals(id(confirmed,"messageId"),history.items.get(0).messageId);
            Log.i(TAG,"G14 "+(cross?"app to replica":"replica local")+" POST 201 and replica HISTORY matched");
            var event=b.frame("group.message.live");
            UUID subscription=id(event,"subscriptionId");
            assertTrue(rejoined.matches(fresh,b.generation,subscription));
            var delivery=new GroupChatWire.Delivery(room,()->true);
            delivery.bindGeneration(b.generation);
            assertTrue(delivery.bindSubscription(b.generation,subscription));
            var visible=delivery.live(b.generation,event.toString());
            assertNotNull(visible);
            assertEquals(id(confirmed,"messageId"),visible.messageId);
            assertEquals(visible.messageId,id(Client.execute(publisher,packet,200).getAsJsonObject(),"messageId"));
            history=GroupChatWire.History.parse(room,b.get(messages).toString());
            assertEquals(1,history.items.size());
            assertEquals(visible.messageId,history.items.get(0).messageId);
            assertFalse(delivery.admit(b.generation,history.items.get(0)));
            Log.i(TAG,"G14 first LIVE matched persisted messageId and one history row after rejoin");
            start=System.nanoTime();
            command(cb->owner.remove(b.scope.account(),member2.period,cb),204);
            retire(b,rejoined,start,"remove");
            assertEquals(2,cleared[0]);
            a.request("DELETE",path+"/members/"+b.scope.account()+"/periods/"+member2.period,null,204);
            b.connect();
            deny(b,room);
            join(a,b,room);
            var member3=command(member::discover,200);
            assertNotEquals(member2.period,member3.period);
            command(owner::discover,200);
            UUID op=randomUUID();
            command(cb->owner.transfer(op,b.scope.account(),member3.period,cb),204);
            String transfer=path+"/ownership/"+op;
            a.request("PUT",transfer,json("targetUserId",b.scope.account(),"targetPeriodId",member3.period),204);
            var conflict=a.request("PUT",transfer,json("targetUserId",b.scope.account(),"targetPeriodId",member2.period),409);
            assertEquals("TRANSFER_CONFLICT",conflict.getAsJsonObject().get("code").getAsString());
            assertEquals("OWNER",command(member::discover,200).role);
            assertEquals("MEMBER",command(owner::discover,200).role);
            command(owner::leave,204);
            assertEquals(4,changes.size());
            Log.i(TAG,"PASS owner transfer, exact replay, conflict, former owner leave");
        }
    }
}
