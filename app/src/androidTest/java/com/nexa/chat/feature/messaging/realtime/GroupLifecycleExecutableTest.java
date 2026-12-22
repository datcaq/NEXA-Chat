package com.nexa.chat.feature.messaging.realtime;

import android.util.Log;
import com.nexa.chat.feature.messaging.advanced.ServingPremium;
import com.nexa.chat.feature.messaging.advanced.ServingMessages;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire;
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
        final String release, refresh;
        final BlockingQueue<String> events=new LinkedBlockingQueue<>();
        volatile boolean lost;
        volatile WebSocket socket;
        volatile Response handshake;
        PremiumInboxWire.Capabilities caps;
        volatile int closing,closed;
        volatile boolean watch,stale;
        final CountDownLatch done=new CountDownLatch(1);
        UUID generation;
        Client(Client previous,int port){
            release=previous.release;refresh=previous.refresh;scope=previous.scope;
            app=previous.app;replica=previous.replica;writer=previous.writer;publisher=previous.publisher;
            origin=port==36444?app:replica;http=port==36444?writer:publisher;
        }
        Client(int port,OkHttpClient template,JsonObject login,String release) throws Exception {
            this.release=release;
            boolean reverse="true".equals(InstrumentationRegistry.getArguments().getString("tv2AdbReverse"));
            origin=HttpUrl.get("https://"+(reverse ? "127.0.0.1" : "10.0.2.2")+":"+port);
            JsonObject response=execute(template,new Request.Builder().url(origin.resolve("/api/v1/auth/login"))
                    .post(body(login)).build(),200).getAsJsonObject();
            refresh=response.get("refreshToken").getAsString();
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
        void connect() throws Exception { connect(false); }
        void connect(boolean premium) throws Exception {
            UUID old=generation;
            if(socket!=null) socket.cancel();
            events.clear();
            var upgrade=new Request.Builder().url(origin.resolve("/realtime"));
            handshake=null;
            if(premium){
                caps=PremiumInboxWire.capabilities(get("/api/v1/capabilities").toString());
                assertTrue(caps.premiumWss && caps.reaction && caps.receipt);
                ServingPremium.offer(upgrade,caps);
            }
            lost=false;
            socket=http.newWebSocket(upgrade.build(),new WebSocketListener(){
                public void onFailure(WebSocket ws,Throwable t,Response r){if(ws==socket)lost=true;}
                public void onClosing(WebSocket ws,int code,String reason){if(ws==socket){closing=code;lost=true;
                    if(watch)trace("closing port="+origin.port()+" code="+code);
                    ws.close(1000,null);}}
                public void onClosed(WebSocket ws,int code,String reason){if(ws==socket){
                    closed=code;lost=true;
                    if(watch)trace("closed port="+origin.port()+" code="+code);
                    done.countDown();
                }}
                public void onOpen(WebSocket ws,Response response){if(ws==socket) handshake=response;}
                public void onMessage(WebSocket ws,String text){if(ws==socket){
                    if(watch&&confirmed!=0)stale=true;
                    events.add(text);
                }}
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
        String mode=args.getString("tv2Mode","");
        if("finalProof".equals(mode)){
            assertEquals("95d9348a1d4be24c3f2833cdaa54205ec179b7c46d84a6e7abeb0ef650362fce",release);
            proofs(client,cfg,release);return;
        }
        boolean reverse="reverse".equals(mode) || "receipts".equals(mode);
        boolean same=checkDirect && !"true".equals(args.getString("tv2CrossNode"));
        try(Client a=new Client(same || reverse ? 36445 : 36444,client,cfg.getAsJsonObject("a"),release);
            Client b=new Client(reverse ? 36444 : 36445,client,cfg.getAsJsonObject("b"),release)){
            assertNotEquals(a.scope.account(),b.scope.account());
            if(mode.equals("finalRemove")||mode.equals("finalGroupLogout")||mode.equals("unifiedRemove")||mode.equals("unifiedGroupLogout")){
                assertEquals(mode.startsWith("final")?"95d9348a1d4be24c3f2833cdaa54205ec179b7c46d84a6e7abeb0ef650362fce":"b4aa8207d57a443a8a20d6ce9e591d20f24977993db3c9287a3c593f3862e51b",release);
                UUID room=create(a);
                join(a,b,room);
                var first=inboxItem(a,room);
                var second=inboxItem(b,room);
                boolean logout=mode.endsWith("GroupLogout");
                try(var owner=new com.nexa.chat.feature.messaging.v4.Package2Http(a.scope,()->a.scope,a.origin,a.http)){
                    com.nexa.chat.feature.calling.GroupSfuDevice.retire(mode.startsWith("final")?client:null,a.scope,a.origin,a.http,first,b.scope,b.origin,b.http,second,
                        ()->{
                            if(logout)b.request("POST","/api/v1/auth/logout",json("refreshToken",b.refresh),204);
                            else a.request("DELETE",GROUPS+"/"+room+"/members/"+b.scope.account()+"/periods/"+id(second,"membershipPeriod"),null,204);
                        },()->owner.disband(room,id(first,"membershipPeriod"),randomUUID()),logout);
                }
                return;
            }
            if ("officialRequests".equals(mode)) {
                org.junit.Assert.assertTrue("75c9d5a4bf8efe1018413b1547287c3df1d9ca857fd9d413c051cbccb413a88d".equals(release)
                        || "9a5fe58ac1fc1ee81e16a015b602accab9b6039d1dbfd205824d7adc0f6b57af".equals(release)
                        || "c294ee08f3d4a5f3c36438c4770062ec14cd1ee3279fe97c85385acb1f1a7f2a".equals(release)
                        || "91027e06b00d538e0f13b57793191ba70b3ccbd9e4322fc567260504470909e8".equals(release));
                // A and B already share DIRECT. Use the independent third account as recipient.
                try (Client c=new Client(36445,client,cfg.getAsJsonObject("c"),release)) {
                    com.nexa.chat.feature.messaging.v4.Package2Device.run(a.scope,a.origin,a.http,
                            c.scope,c.origin,c.http,b.scope,b.writer,"true".equals(args.getString("resumePending")));
                }
                return;
            }
            if ("officialClosure".equals(mode)) {
                org.junit.Assert.assertTrue("75c9d5a4bf8efe1018413b1547287c3df1d9ca857fd9d413c051cbccb413a88d".equals(release)
                        || "9a5fe58ac1fc1ee81e16a015b602accab9b6039d1dbfd205824d7adc0f6b57af".equals(release)
                        || "c294ee08f3d4a5f3c36438c4770062ec14cd1ee3279fe97c85385acb1f1a7f2a".equals(release)
                        || "91027e06b00d538e0f13b57793191ba70b3ccbd9e4322fc567260504470909e8".equals(release));
                UUID room=create(a);
                UUID period=id(inboxItem(a,room),"membershipPeriod");
                var invite=a.request("POST",GROUPS+"/"+room+"/invitations",
                        json("inviteeUserIds",Collections.singletonList(b.scope.account())),200)
                        .getAsJsonArray().get(0).getAsJsonObject();
                UUID invitation=id(invite,"id");
                try (var owner=new com.nexa.chat.feature.messaging.v4.Package2Http(a.scope,()->a.scope,a.origin,a.http)) {
                    if ("91027e06b00d538e0f13b57793191ba70b3ccbd9e4322fc567260504470909e8".equals(release)) {
                        try (var recipient=new com.nexa.chat.feature.messaging.v4.Package2Http(b.scope,()->b.scope,b.origin,b.http)) {
                            var issued=owner.issueGroup(room,period,invitation,randomUUID(),null);
                            var rotated=owner.issueGroup(room,period,invitation,randomUUID(),issued.opaque);
                            assertEquals(room,recipient.previewGroup(rotated.opaque.toString()).group);
                            owner.revokeGroup(room,period,invitation,rotated.opaque);
                        }
                    }
                    owner.cancel(room,period,invitation);
                    b.request("POST","/api/v1/group-invitations/"+invitation+"/accept",null,409);
                    owner.disband(room,period,randomUUID());
                    a.request("GET",GROUPS+"/"+room+"/membership-authority",null,404);
                }
                return;
            }
            if ("officialGroup".equals(mode)) {
                org.junit.Assert.assertTrue("75c9d5a4bf8efe1018413b1547287c3df1d9ca857fd9d413c051cbccb413a88d".equals(release)
                        || "9a5fe58ac1fc1ee81e16a015b602accab9b6039d1dbfd205824d7adc0f6b57af".equals(release)
                        || "c294ee08f3d4a5f3c36438c4770062ec14cd1ee3279fe97c85385acb1f1a7f2a".equals(release)
                        || "91027e06b00d538e0f13b57793191ba70b3ccbd9e4322fc567260504470909e8".equals(release));
                try (Client c=new Client(36444,client,cfg.getAsJsonObject("c"),release)) {
                    UUID room=create(a);
                    join(a,b,room);
                    com.nexa.chat.feature.calling.GroupSfuDevice.run(a.scope,a.origin,a.http,inboxItem(a,room),
                            b.scope,b.origin,b.http,inboxItem(b,room),c.scope,c.origin,c.http);
                }
                return;
            }
            if(mode.matches("unified(Direct|Timeout|Logout|Block|Account|Group)")||mode.equals("finalGroup")){
                assertEquals(mode.startsWith("final")?"95d9348a1d4be24c3f2833cdaa54205ec179b7c46d84a6e7abeb0ef650362fce":"b4aa8207d57a443a8a20d6ce9e591d20f24977993db3c9287a3c593f3862e51b",release);

                if(mode.equals("finalGroup")||mode.equals("unifiedGroup")||mode.equals("unifiedAccount")){
                    try(Client c=new Client(36444,client,cfg.getAsJsonObject("c"),release)){
                        if(mode.equals("finalGroup")||mode.equals("unifiedGroup")){
                            UUID room=create(a);
                            join(a,b,room);
                            var account=new com.nexa.chat.feature.messaging.v4.AccountHttp(a.origin,client,a.http,a.scope,()->a.scope,()->fail());
                            com.nexa.chat.feature.messaging.v4.Package2Device.denied(400,()->account.deletionIntent(a.scope,randomUUID(),
                                cfg.getAsJsonObject("a").get("password").getAsString().toCharArray(),true));
                            com.nexa.chat.feature.calling.GroupSfuDevice.run(a.scope,a.origin,a.http,inboxItem(a,room),
                                b.scope,b.origin,b.http,inboxItem(b,room),c.scope,c.origin,c.http);
                        }else{
                            c.connect(true);
                            com.nexa.chat.feature.messaging.v4.AccountDevice.run(client,c.origin,c.http,c.scope,
                                cfg.getAsJsonObject("c"),cfg.getAsJsonObject("b"),c.refresh);
                            for(int i=0;i<200&&!c.lost;i++)Thread.sleep(50);
                            assertTrue(c.lost);
                        }
                    }
                    return;
                }
                String path="/api/v1/conversations/direct";
                UUID room=id(Client.execute(a.http,new Request.Builder().url(a.origin.resolve(path))
                    .post(body(json("peerUserId",b.scope.account()))).build(),200,201).getAsJsonObject(),"id");
                b.request("POST",path,json("peerUserId",a.scope.account()),200);
                a.connect(true);b.connect(true);
                var row=inboxItem(a,room);
                var original=new ChatAdmission(a.scope,Type.DIRECT,room,id(row,"directAuthorityId"),row.get("visibilityRevision").getAsLong());
                var left=register(a,room,original.lineage);
                var right=register(b,room,id(inboxItem(b,room),"directAuthorityId"));
                UUID call=randomUUID();
                sendCall(a,signal(left,call,"INVITE"),"call.ack");b.frame("call.signal");
                sendCall(b,signal(right,call,"ACCEPT"),"call.ack");
                assertEquals("ACCEPT",a.frame("call.signal").get("kind").getAsString());
                var ticket=new com.nexa.chat.feature.calling.PreOfferRecovery(original,call,a.generation,
                    id(left,"subscriptionId"),android.os.SystemClock.elapsedRealtime(),false,false);
                assertTrue(a.socket.close(1000,null));
                for(int i=0;i<100&&!a.lost;i++)Thread.sleep(50);
                assertTrue(a.lost);
                Thread.sleep(mode.equals("unifiedTimeout")?62000:800);
                if(mode.equals("unifiedLogout")){
                    a.request("POST","/api/v1/auth/logout",json("refreshToken",a.refresh),204);
                    a.request("GET","/api/v1/inbox",null,401);
                    try(Client fresh=new Client(36444,client,cfg.getAsJsonObject("a"),release)){
                        recovery(fresh,room,call,a.generation,id(left,"subscriptionId"));
                    }
                    return;
                }
                if(mode.equals("unifiedBlock")){
                    Client.execute(b.http,new Request.Builder().url(b.origin.resolve("/api/v1/users/me/blocks/"+a.scope.account()))
                        .put(RequestBody.create(new byte[0],null)).build(),204);
                    try(Client next=new Client(a,36445)){
                        next.connect(true);
                        Client.execute(next.http,new Request.Builder().url(next.origin.resolve("/realtime/subscriptions"))
                            .header("X-Realtime-Connection",next.generation.toString()).header("X-Nexa-Retirement","1")
                            .post(body(json("conversationId",room))).build(),404);
                    }
                    return;
                }
                try(Client next=new Client(a,36445)){
                    next.connect(true);
                    var now=inboxItem(next,room);
                    var current=new ChatAdmission(next.scope,Type.DIRECT,room,id(now,"directAuthorityId"),now.get("visibilityRevision").getAsLong());
                    var binding=register(next,room,current.lineage);
                    left.addProperty("type","call.history");
                    sendCall(next,left,"sync.error");
                    var request=binding.deepCopy();request.addProperty("type","call.history");
                    var history=sendCall(next,request,"call.history");
                    boolean ok=ticket.reconcile(current,next.generation,id(binding,"subscriptionId"),
                        android.os.SystemClock.elapsedRealtime(),history);
                    var offer=signal(binding,call,"OFFER");offer.addProperty("sdp","v=0");
                    if(mode.equals("unifiedTimeout")){
                        assertFalse(ok);
                        assertEquals("FAILED",history.getAsJsonArray("items").get(0).getAsJsonObject().get("state").getAsString());
                        sendCall(next,offer,"sync.error");return;
                    }
                    assertTrue(ok);
                    assertFalse(ticket.reconcile(current,next.generation,id(binding,"subscriptionId"),android.os.SystemClock.elapsedRealtime(),history));
                    sendCall(next,offer,"call.ack");
                    assertEquals("OFFER",b.frame("call.signal").get("kind").getAsString());
                    assertTrue(next.socket.close(1000,null));
                    for(int i=0;i<100&&!next.lost;i++)Thread.sleep(50);
                    assertTrue(next.lost);Thread.sleep(800);
                    recovery(a,room,call,next.generation,id(binding,"subscriptionId"));
                }
                return;
            }
            if("p2Pages".equals(mode)||"p2Accepted".equals(mode)){
                assertEquals("693533ea380d135b8ee2a411c40df205b04392c0974a4e0efd887c972ba7c225",release);
                if("p2Pages".equals(mode)){
                    try(Client c=new Client(36444,client,cfg.getAsJsonObject("c"),release);
                        Client replica=new Client(36445,client,cfg.getAsJsonObject("c"),release)){
                        assertEquals(c.scope.account(),replica.scope.account());
                        assertNotEquals(c.scope.sessionId(),replica.scope.sessionId());
                        String base="/api/v1/message-requests", list=base+"?direction=OUTGOING&limit=";
                        UUID first=id(c.request("POST",base,json("operationId",randomUUID(),"recipientId",a.scope.account()),200)
                                .getAsJsonObject(),"id");
                        UUID second=id(replica.request("POST",base,json("operationId",randomUUID(),"recipientId",b.scope.account()),200)
                                .getAsJsonObject(),"id");
                        var page=c.get(list+"1");
                        assertEquals(1,page.getAsJsonArray("items").size());
                        assertEquals(second,id(page.getAsJsonArray("items").get(0).getAsJsonObject(),"id"));
                        String next=list+"1&cursor="+id(page,"nextCursor");
                        var tail=replica.get(next);
                        assertTrue(tail.get("nextCursor").isJsonNull());
                        assertEquals(1,tail.getAsJsonArray("items").size());
                        assertEquals(first,id(tail.getAsJsonArray("items").get(0).getAsJsonObject(),"id"));
                        var all=replica.get(list+"50").getAsJsonArray("items");
                        assertEquals(2,all.size());
                        assertEquals(page.getAsJsonArray("items").get(0),all.get(0));
                        assertEquals(tail.getAsJsonArray("items").get(0),all.get(1));
                        a.request("GET",next,null,404);
                        a.request("GET",base+"/"+second,null,404);
                        replica.request("POST","/api/v1/auth/logout",json("refreshToken",replica.refresh),204);
                        replica.request("GET",next,null,401);
                        assertEquals(tail,c.get(next));
                    }
                }else try(var x=new com.nexa.chat.feature.messaging.v4.Package2Http(a.scope,()->a.scope,a.origin,a.http)){
                    UUID room=create(a),period=id(inboxItem(a,room),"membershipPeriod");
                    var invite=a.request("POST",GROUPS+"/"+room+"/invitations",
                        json("inviteeUserIds",Collections.singletonList(b.scope.account())),200).getAsJsonArray().get(0).getAsJsonObject();
                    UUID invitation=id(invite,"id");
                    b.request("POST","/api/v1/group-invitations/"+invitation+"/accept",null,200);
                    UUID current=id(inboxItem(b,room),"membershipPeriod");
                    for(int i=0;i<2;i++){
                        com.nexa.chat.feature.messaging.v4.Package2Device.denied(409,()->x.cancel(room,period,invitation));
                        assertEquals(current,id(inboxItem(b,room),"membershipPeriod"));
                    }
                    com.nexa.chat.feature.messaging.v4.Package2Device.denied(404,()->x.cancel(room,randomUUID(),invitation));
                    x.disband(room,period,randomUUID());
                    com.nexa.chat.feature.messaging.v4.Package2Device.denied(404,()->x.cancel(room,period,invitation));
                }
                return;
            }
            if("p2RealQr".equals(mode)){
                assertEquals("693533ea380d135b8ee2a411c40df205b04392c0974a4e0efd887c972ba7c225",release);
                try(var x=new com.nexa.chat.feature.messaging.v4.Package2Http(a.scope,()->a.scope,a.origin,a.http);
                    var y=new com.nexa.chat.feature.messaging.v4.Package2Http(b.scope,()->b.scope,b.origin,b.http)){
                    var token=y.code(null);
                    String value=token.get("opaque").getAsString();
                    long start=android.os.SystemClock.elapsedRealtime();
                    assertEquals(b.scope.account(),id(x.code(value),"peer"));
                    android.util.Log.i("P2LocalMedia","QR verified before expiry");
                    Thread.sleep(301000);
                    com.nexa.chat.feature.messaging.v4.Package2Device.denied(404,()->x.code(value));
                    try(Client fresh=new Client(36444,client,cfg.getAsJsonObject("a"),release);
                        var again=new com.nexa.chat.feature.messaging.v4.Package2Http(fresh.scope,()->fresh.scope,fresh.origin,fresh.http)){
                        com.nexa.chat.feature.messaging.v4.Package2Device.denied(404,()->again.code(value));
                        String old=y.code(null).get("opaque").getAsString();
                        String next=y.code(null).get("opaque").getAsString();
                        com.nexa.chat.feature.messaging.v4.Package2Device.denied(404,()->again.code(old));
                        assertEquals(b.scope.account(),id(again.code(next),"peer"));
                        y.revoke();
                        com.nexa.chat.feature.messaging.v4.Package2Device.denied(404,()->again.code(next));
                    }
                    android.util.Log.i("P2LocalMedia","QR expiry ms="+(android.os.SystemClock.elapsedRealtime()-start));
                }
                return;
            }
            if("p2SeedExpiry".equals(mode)||"p2Expiry".equals(mode)){
                assertEquals("71478c2d3ba91816d4e1255f7ac9f3e023ee7b5f49f83eab604fa5703a04540c",release);
                try(Client c=new Client(36445,client,cfg.getAsJsonObject("c"),release);
                    var x=new com.nexa.chat.feature.messaging.v4.Package2Http(a.scope,()->a.scope,a.origin,a.http);
                    var z=new com.nexa.chat.feature.messaging.v4.Package2Http(c.scope,()->c.scope,c.origin,c.http)){
                    com.nexa.chat.feature.messaging.v4.Package2Device.expiry(a.scope,c.scope,x,z,"p2SeedExpiry".equals(mode));
                    c.request("POST","/api/v1/auth/logout",json("refreshToken",c.refresh),204);
                    try{z.requests.refresh();fail();}catch(com.nexa.chat.feature.messaging.v4.RequestTransport.Denied e){assertEquals(401,e.status);}
                    assertNull(z.requests.unread());
                }
                return;
            }
            if("p2Groups".equals(mode)){
                assertEquals("71478c2d3ba91816d4e1255f7ac9f3e023ee7b5f49f83eab604fa5703a04540c",release);
                try(var x=new com.nexa.chat.feature.messaging.v4.Package2Http(a.scope,()->a.scope,a.origin,a.http);
                    var y=new com.nexa.chat.feature.messaging.v4.Package2Http(b.scope,()->b.scope,b.origin,b.http)){
                    UUID room=create(a), period=id(inboxItem(a,room),"membershipPeriod");
                    String path=GROUPS+"/"+room+"/invitations";
                    UUID invite=id(a.request("POST",path,json("inviteeUserIds",Collections.singletonList(b.scope.account())),200)
                            .getAsJsonArray().get(0).getAsJsonObject(),"id");
                    x.cancel(room,period,invite);
                    x.cancel(room,period,invite);
                    b.request("POST","/api/v1/group-invitations/"+invite+"/accept",null,409);
                    join(a,b,room);
                    UUID other=id(inboxItem(b,room),"membershipPeriod"), op=randomUUID();
                    try{y.disband(room,other,op);fail();}catch(com.nexa.chat.feature.messaging.v4.RequestTransport.Denied e){assertEquals(404,e.status);}
                    try{x.disband(room,randomUUID(),op);fail();}catch(com.nexa.chat.feature.messaging.v4.RequestTransport.Denied e){assertEquals(404,e.status);}
                    x.disband(room,period,op);
                    x.disband(room,period,op);
                    for(Client user:new Client[]{a,b}) for(var item:user.get("/api/v1/inbox?filter=GROUP").getAsJsonArray("items"))
                        assertNotEquals(room,id(item.getAsJsonObject(),"conversationId"));
                }
                return;
            }
            if("p2Http".equals(mode)){
                assertEquals("71478c2d3ba91816d4e1255f7ac9f3e023ee7b5f49f83eab604fa5703a04540c",release);
                try(Client c=new Client(36444,client,cfg.getAsJsonObject("c"),release)){
                    com.nexa.chat.feature.messaging.v4.Package2Device.run(a.scope,a.origin,a.http,b.scope,b.origin,b.http,c.scope,c.http);
                }
                return;
            }
            if("setup".equals(mode)){
                UUID op=randomUUID();
                String path="/api/v1/contacts/friend-requests";
                a.request("POST",path,json("recipientId",b.scope.account(),"operationId",op),200);
                b.request("POST",path+"/"+op+"/accept",null,200);
                return;
            }
            if(mode.matches("final(Fresh|Relay)")||"p2LocalMedia".equals(mode)||mode.matches("p2(Calls|Voice|Block|Negative|Logout|Network)")){
                boolean calls=!"p2LocalMedia".equals(mode);
                if(mode.matches("final(Fresh|Relay)"))assertEquals("95d9348a1d4be24c3f2833cdaa54205ec179b7c46d84a6e7abeb0ef650362fce",release);
                else if(calls)assertEquals("693533ea380d135b8ee2a411c40df205b04392c0974a4e0efd887c972ba7c225",release);
                else
                assertEquals("36d1d3f4eb466256b53cdccc1dec5f47999440cb7053168fa0a20e5f448dd019",release);
                String path="/api/v1/conversations/direct";
                var left=Client.execute(a.http,new Request.Builder().url(a.origin.resolve(path))
                        .post(body(json("peerUserId",b.scope.account()))).build(),200,201).getAsJsonObject();
                var right=b.request("POST",path,json("peerUserId",a.scope.account()),200).getAsJsonObject();
                UUID room=id(left,"id");
                assertEquals(room,id(right,"id"));
                var first=inboxItem(a,room);
                var second=inboxItem(b,room);
                assertEquals(id(left,"directAuthorityId"),id(first,"directAuthorityId"));
                assertEquals(id(right,"directAuthorityId"),id(second,"directAuthorityId"));
                if(calls){
                    a.connect(true);b.connect(true);
                    for(Client user:new Client[]{a,b})assertEquals("nexa.premium.v1",user.handshake.header("Sec-WebSocket-Protocol"));
                    if("p2Negative".equals(mode)){
                        try(Client c=new Client(36444,client,cfg.getAsJsonObject("c"),release)){
                            negatives(a,b,c,room,id(left,"directAuthorityId"),id(right,"directAuthorityId"));
                        }
                        return;
                    }
                    UUID ga=a.generation,gb=b.generation,sa=directSubscribe(a,room),sb=directSubscribe(b,room);
                    var link=new com.nexa.chat.feature.calling.LocalMediaPair.Link(ga,sa,a.socket,a.events,a.http,a.origin);
                    UUID[] active={null};
                    var rightLink=new com.nexa.chat.feature.calling.LocalMediaPair.Link(gb,sb,b.socket,b.events,b.http,b.origin);
                    if(mode.equals("finalRelay"))link.trust=rightLink.trust=tm;
                    link.fresh=rightLink.fresh=mode.matches("final(Fresh|Relay)");
                    if(link.fresh||mode.equals("p2Network")||mode.equals("p2Logout"))link.cut=(call,stopA,stopB)->{
                        active[0]=call;
                        if(mode.equals("p2Logout")){
                            a.request("POST","/api/v1/auth/logout",json("refreshToken",a.refresh),204);
                            stopA.run();
                            a.request("GET","/api/v1/inbox",null,401);
                            var lease=new Request.Builder().url(b.origin.resolve("/api/v1/calls/"+call+"/turn-lease"))
                                .header("X-Realtime-Connection",gb.toString()).header("X-Direct-Authority",id(right,"directAuthorityId").toString())
                                .header("X-Conversation-Id",room.toString()).post(RequestBody.create(new byte[0],null)).build();
                            Client.execute(b.http,lease,404);
                            stopB.run();
                            for(int i=0;i<200&&!a.lost;i++)Thread.sleep(50);
                            assertTrue("logout socket still open",a.lost);
                            // Retry only this negative assertion outside the lease throttle interval.
                            Thread.sleep(5100);
                            Client.execute(b.http,lease,404);
                            var previous=json("connectionGeneration",gb,"subscriptionId",sb,
                                "authorityId",id(right,"directAuthorityId"),"conversationId",room);
                            var stale=signal(previous,call,"ICE");
                            stale.add("ice",json("mid","audio","index",0,"sdp","candidate:1"));
                            sendCall(b,stale,"sync.error");
                        }else{
                            android.util.Log.i("P2LocalMedia","CUT_PROXY_NOW");
                            boolean firstLost=false,secondLost=false;
                            for(int i=0;i<300&&!(firstLost&&secondLost);i++){
                                if(a.lost&&!firstLost){stopA.run();firstLost=true;}
                                if(b.lost&&!secondLost){stopB.run();secondLost=true;}
                                Thread.sleep(50);
                            }
                            assertTrue(firstLost&&secondLost);
                        }
                    };
                    com.nexa.chat.feature.calling.LocalMediaPair.exercise(
                        new ChatAdmission(a.scope,Type.DIRECT,room,id(left,"directAuthorityId"),first.get("visibilityRevision").getAsLong()),
                        new ChatAdmission(b.scope,Type.DIRECT,room,id(right,"directAuthorityId"),second.get("visibilityRevision").getAsLong()),"p2Block".equals(mode),
                        link,
                        rightLink);
                    if(active[0]!=null){
                        if(link.fresh){
                            try(Client x=new Client(a,36445);Client y=new Client(b,36444)){
                                // Wait for the disposable proxy to answer a verified authenticated GET.
                                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                                while(true){
                                    try{x.get("/api/v1/users/me");break;}
                                    catch(java.io.IOException unavailable){if(System.nanoTime()>=deadline)throw unavailable;Thread.sleep(150);}
                                }
                                var ax=inboxItem(x,room);var by=inboxItem(y,room);
                                assertEquals(id(left,"directAuthorityId"),id(ax,"directAuthorityId"));
                                assertEquals(id(right,"directAuthorityId"),id(by,"directAuthorityId"));
                                assertEquals(first.get("visibilityRevision"),ax.get("visibilityRevision"));
                                assertEquals(second.get("visibilityRevision"),by.get("visibilityRevision"));
                                x.connect(true);y.connect(true);
                                var lx=new com.nexa.chat.feature.calling.LocalMediaPair.Link(x.generation,directSubscribe(x,room),x.socket,x.events,x.http,x.origin);
                                var ly=new com.nexa.chat.feature.calling.LocalMediaPair.Link(y.generation,directSubscribe(y,room),y.socket,y.events,y.http,y.origin);
                                lx.previous=ga;ly.previous=gb;lx.oldSub=sa;ly.oldSub=sb;
                                if(mode.equals("finalRelay")){
                                    lx.trust=ly.trust=tm;
                                    lx.inheritTiming(link);
                                    ly.inheritTiming(rightLink);
                                }
                                lx.resume=ly.resume=active[0];lx.fresh=ly.fresh=true;
                                com.nexa.chat.feature.calling.LocalMediaPair.exercise(
                                    new ChatAdmission(x.scope,Type.DIRECT,room,id(ax,"directAuthorityId"),ax.get("visibilityRevision").getAsLong()),
                                    new ChatAdmission(y.scope,Type.DIRECT,room,id(by,"directAuthorityId"),by.get("visibilityRevision").getAsLong()),false,lx,ly);
                            }
                        }else if(mode.equals("p2Network")){
                            Thread.sleep(7000);
                            recovery(a,room,active[0],ga,sa);
                            recovery(b,room,active[0],gb,sb);
                        }else try(Client fresh=new Client(36444,client,cfg.getAsJsonObject("a"),release)){
                            recovery(fresh,room,active[0],ga,sa);
                        }
                    }
                    return;
                }
                com.nexa.chat.feature.calling.LocalMediaPair.run(
                    new ChatAdmission(a.scope,Type.DIRECT,room,id(left,"directAuthorityId"),
                            first.get("visibilityRevision").getAsLong()),
                    new ChatAdmission(b.scope,Type.DIRECT,room,id(right,"directAuthorityId"),
                            second.get("visibilityRevision").getAsLong()));
                return;
            }
            if("typed".equals(mode)){
                try(Client outsider=new Client(36444,client,cfg.getAsJsonObject("c"),release)){
                    UUID foreign=typed(a,b,outsider,false,null);
                    typed(a,b,outsider,true,foreign);
                }
                return;
            }
            if("premium".equals(mode)){
                try(Client legacy=new Client(36443,client,cfg.getAsJsonObject("c"),release)){
                    var disabled=PremiumInboxWire.capabilities(legacy.get("/api/v1/capabilities").toString());
                    assertFalse(disabled.premiumWss || disabled.reaction || disabled.receipt || disabled.timeline
                            || disabled.reply || disabled.voice || disabled.groupMedia || disabled.location);
                }
                try(Client outsider=new Client(36444,client,cfg.getAsJsonObject("c"),release)){
                    premium(a,b,outsider,false);
                    premium(a,b,outsider,true);
                }
                return;
            }
            if("receipts".equals(mode)){ receipts(a,b); return; }
            if(checkDirect) direct(a,b); else exercise(a,b);
        }
    }

    private static UUID canonical(Client b,ServingPremium viewer,ServingMessages reader,JsonObject sent,
                                  String kind,UUID parent) throws Exception {
        UUID mid=id(sent,"messageId");
        var live=b.frame("timeline.live");
        String seq=sent.get("serverSequence").getAsString();
        assertTrue(viewer.metadata(live,mid,seq));
        var payload=live.getAsJsonObject("payload");
        assertEquals(5,payload.size());
        assertEquals(kind,payload.get("kind").getAsString());
        assertEquals(parent==null?JsonNull.INSTANCE:new JsonPrimitive(parent.toString()),sent.get("replyToMessageId"));
        var instant=java.time.Instant.parse(sent.get("createdAt").getAsString());
        assertEquals(instant,java.time.Instant.parse(payload.get("createdAt").getAsString()));
        assertEquals(sent.get("replyToMessageId"),payload.get("replyToMessageId"));
        int found=0;
        for(var item:reader.history()){
            var row=item.getAsJsonObject();
            if(!mid.equals(id(row,"messageId"))) continue;
            found++;
            assertEquals(seq,row.get("serverSequence").getAsString());
            assertEquals(kind,row.get(row.has("messageType")?"messageType":"type").getAsString());
            assertEquals(instant,java.time.Instant.parse(row.get("createdAt").getAsString()));
            assertEquals(sent.get("replyToMessageId"),row.get("replyToMessageId"));
            if(kind.equals("MEDIA")) assertEquals(sent.get("attachments"),row.get("attachments"));
        }
        assertEquals(1,found);
        Log.i(TAG,"Canonical "+kind+" ACK/LIVE/HISTORY matched");
        return mid;
    }

    private static void playSilence(byte[] wav) throws Exception {
        var track=new android.media.AudioTrack.Builder()
                .setAudioFormat(new android.media.AudioFormat.Builder().setSampleRate(16000)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(wav.length-44).setTransferMode(android.media.AudioTrack.MODE_STATIC).build();
        try {
            assertEquals(wav.length-44,track.write(wav,44,wav.length-44));
            track.play();
            for(int i=0;i<40 && track.getPlaybackHeadPosition()==0;i++) Thread.sleep(50);
            assertTrue(track.getPlaybackHeadPosition()>0);
        } finally {track.release();}
    }

    private static UUID typed(Client a,Client b,Client c,boolean group,UUID foreign) throws Exception {
        UUID room;
        if(group){
            room=create(a);
            join(a,b,room);
            for(int i=0;i<2;i++) Client.execute(a.http,a.authority(room).rest(a.origin,randomUUID(),"Control"),201);
        } else {
            room=id(a.request("POST","/api/v1/conversations/direct",json("peerUserId",b.scope.account()),200)
                    .getAsJsonObject(),"id");
        }
        try(var viewer=bind(b,room,group);var author=bind(a,room,group)){
            assertTrue(b.caps.timeline && b.caps.reply && b.caps.voice && b.caps.location && b.caps.groupMedia);
            var sender=author.messages(a.http,a.origin);
            var reader=viewer.messages(b.http,b.origin);
            sender.history();
            var ids=sender.visibleOrder();
            UUID target=ids.get(ids.size()-1),op=randomUUID();
            var reply=sender.reply(op,"Scoped reply",target);
            var sent=sender.send(reply);
            assertEquals(sent,sender.send(reply));
            UUID text=canonical(b,viewer,reader,sent,"TEXT",target);
            Client.execute(a.http,sender.reply(op,"Scoped reply",ids.get(ids.size()-2)),409);
            var rejected=json("clientMessageId",randomUUID(),group?"messageType":"type","TEXT",
                    "replyToMessageId",foreign==null?randomUUID():foreign,"body","Hidden");
            Client.execute(a.http,reply.newBuilder().post(body(rejected)).build(),404);
            Client.execute(c.http,reply,404);
            var invalid=json("clientMessageId",randomUUID(),group?"messageType":"type","LOCATION",
                    "consent",true,"point",json("latitude",91,"longitude",0));
            Client.execute(a.http,reply.newBuilder().post(body(invalid)).build(),400);
            invalid.addProperty("consent",false);
            invalid.add("point",json("latitude",0,"longitude",0));
            Client.execute(a.http,reply.newBuilder().post(body(invalid)).build(),400);
            var preview=sender.preview(0,0);
            var point=sender.location(randomUUID(),preview,true);
            var location=sender.send(point);
            UUID place=canonical(b,viewer,reader,location,"LOCATION",null);
            var detail=reader.typed(place);
            assertTrue(detail.get("latitude").getAsDouble()==preview.latitude
                    && detail.get("longitude").getAsDouble()==preview.longitude);
            Client.execute(c.publisher,reader.detail(place,"typed"),404);
            byte[] wav=com.nexa.chat.lab.LabTyped.wav(new byte[32000]);
            UUID cancel=randomUUID(),voice=randomUUID();
            sender.json(sender.stage(cancel,wav,"audio/wav"));
            Client.execute(a.http,sender.cancel(cancel,true),204);
            Client.execute(a.http,sender.voice(cancel),404);
            sender.json(sender.stage(voice,wav,"audio/wav"));
            var audio=sender.send(sender.voice(voice));
            assertEquals(audio,sender.send(sender.voice(voice)));
            UUID sound=canonical(b,viewer,reader,audio,"VOICE",null);
            Client.execute(c.publisher,reader.detail(sound,"audio"),404);
            var bytes=reader.audio(sound);
            assertArrayEquals(wav,bytes);
            playSilence(bytes);
            Log.i(TAG,"Authorized AudioTrack playback PASS group="+group);
            var previous=reader.detail(place,"typed");
            var mixed=reader.visibleOrder();
            assertTrue(mixed.indexOf(text)>=0 && mixed.indexOf(text)<mixed.indexOf(place)
                    && mixed.indexOf(place)<mixed.indexOf(sound));
            if(group){
                UUID mediaId=media(a,b,c,viewer,sender,reader);
                var period=b.authority(room).period;
                var list=reader.detail(mediaId,"attachments");
                var first=reader.json(list).getAsJsonArray().get(0).getAsJsonObject();
                UUID file=id(first,"attachmentId");
                var stream=list.newBuilder().url(list.url().newBuilder().addPathSegment(file.toString()).build()).build();
                try(var response=b.http.newCall(stream).execute()){
                    assertEquals(200,response.code());
                    var source=response.body().source();
                    source.skip(65536);
                    a.request("DELETE",GROUPS+"/"+room+"/members/"+b.scope.account()+"/periods/"+period,null,204);
                    assertTrue(viewer.retire(b.frame("subscription.retired")));
                    // Discard buffered bytes without publishing a partial file.
                }
                Client.execute(b.http,stream,404);
                Client.execute(b.http,list,404);
                assertThrows(IllegalStateException.class,()->reader.download(mediaId,file));
                Log.i(TAG,"Retirement during stream and subsequent 404 PASS");
                Client.execute(b.http,previous,404);
                join(a,b,room);
                assertNotEquals(period,b.authority(room).period);
                Client.execute(b.http,previous,404);
                Client.execute(b.http,stream,404);
                assertThrows(IllegalStateException.class,reader::visibleOrder);
            }
            return text;
        }
    }

    private static UUID media(Client a,Client b,Client c,ServingPremium viewer,
                              ServingMessages sender,ServingMessages reader) throws Exception {
        var files=new LinkedHashMap<UUID,byte[]>();
        for(int i=0;i<8;i++){
            byte[] pdf=("%PDF-1.7\n"+"hello".repeat(i==0?500000:100+i)+"\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);
            UUID operation=randomUUID();
            var put=sender.stage(operation,pdf,"application/pdf");
            var dto=sender.json(put).getAsJsonObject();
            if(i==0) assertEquals(dto,sender.json(put));
            UUID attachment=id(dto,"attachmentId");
            assertNotEquals(operation,attachment);
            assertNull(files.put(attachment,pdf));
        }
        var ids=new ArrayList<>(files.keySet());
        var pending=new ArrayList<UUID>();
        for(int i=0;i<4;i++){
            UUID key=randomUUID();
            sender.json(sender.stage(key,files.get(ids.get(1)),"application/pdf"));
            pending.add(key);
        }
        var quota=Client.execute(a.http,sender.stage(randomUUID(),files.get(ids.get(1)),"application/pdf"),429);
        assertEquals("STORAGE_BUDGET",quota.getAsJsonObject().get("code").getAsString());
        for(UUID key:pending) Client.execute(a.http,sender.cancel(key,false),204);
        Log.i(TAG,"GROUP quota and cancellation PASS");
        var missing=new ArrayList<>(ids);
        missing.set(7,randomUUID());
        UUID key=randomUUID();
        var post=sender.media(key,ids,null);
        if("true".equals(InstrumentationRegistry.getArguments().getString("tv2Rollback"))){
            Client.execute(a.http,post,503);
            Log.i(TAG,"GROUP witnessed settlement HTTP 503");
        }
        Client.execute(a.http,sender.media(randomUUID(),missing,null),404);
        var sent=sender.send(post);
        assertEquals(sent,sender.send(post));
        UUID mid=canonical(b,viewer,reader,sent,"MEDIA",null);
        var reversed=new ArrayList<>(ids);
        Collections.reverse(reversed);
        Client.execute(a.http,sender.media(key,reversed,null),409);
        var meta=reader.detail(mid,"attachments");
        Client.execute(c.publisher,meta,404);
        var rows=reader.json(meta).getAsJsonArray();
        assertEquals(sent.get("attachments"),rows);
        assertEquals(8,rows.size());
        for(int i=0;i<ids.size();i++){
            assertEquals(ids.get(i),id(rows.get(i).getAsJsonObject(),"attachmentId"));
            assertArrayEquals(files.get(ids.get(i)),reader.download(mid,ids.get(i)));
        }
        Log.i(TAG,"GROUP 404 rollback, ordered settlement and stream PASS");
        return mid;
    }

    private static ServingPremium bind(Client c,UUID room,boolean group) throws Exception {
        var item=inboxItem(c,room);
        var admission=new ChatAdmission(c.scope,group?Type.GROUP:Type.DIRECT,room,
                id(item,group?"membershipPeriod":"directAuthorityId"),item.get("visibilityRevision").getAsLong());
        c.connect(true);
        UUID gen=c.generation;
        UUID subscription=directSubscribe(c,room);
        return new ServingPremium(admission,c.caps,c.handshake,gen,subscription,
                ()->gen.equals(c.generation) && c.socket!=null);
    }

    private static JsonObject readReaction(Client client,ServingPremium port,UUID mid) throws Exception {
        var result=port.refresh(client.http,client.origin,mid);
        assertNotNull(port.get(mid));
        return result;
    }

    private static void changed(Client c,ServingPremium port,UUID mid) throws Exception {
        var input=c.events.poll(12,TimeUnit.SECONDS);
        assertNotNull("summary timeout",input);
        var event=JsonParser.parseString(input).getAsJsonObject();
        assertFalse(port.invalidate(randomUUID(),event));
        assertTrue("invalid summary",port.invalidate(c.generation,event));
        assertFalse(port.invalidate(c.generation,event));
        assertNull(port.get(mid));
    }

    private static UUID premiumText(Client a,Client b,ServingPremium port,UUID room,boolean group) throws Exception {
        String path=(group?GROUPS:"/api/v1/conversations")+"/"+room+"/messages";
        UUID mid=group?id(Client.execute(a.http,a.authority(room).rest(a.origin,randomUUID(),"Premium control"),201)
                .getAsJsonObject(),"messageId"):sendText(a,inboxItem(a,room),path);
        var live=b.frame("timeline.live");
        int matches=0;
        for(var entry:b.get(path).getAsJsonArray("items")){
            var row=entry.getAsJsonObject();
            if(mid.equals(id(row,"messageId"))){
                assertTrue(port.metadata(live,mid,row.get("serverSequence").getAsString()));
                matches++;
            }
        }
        assertEquals(1,matches);
        return mid;
    }

    private static void premium(Client a,Client b,Client outsider,boolean group) throws Exception {
        UUID room;
        if(group){
            room=create(a);
            join(a,b,room);
            Client.execute(a.http,a.authority(room).rest(a.origin,randomUUID(),"Inbox control"),201);
        } else {
            room=id(a.request("POST","/api/v1/conversations/direct",json("peerUserId",b.scope.account()),200)
                    .getAsJsonObject(),"id");
        }
        UUID mid;
        try(var viewer=bind(b,room,group);var author=bind(a,room,group)){
            mid=premiumText(a,b,viewer,room,group);
            Log.i(TAG,"Premium metadata matched group="+group);
            var initial=readReaction(b,viewer,mid);
            assertEquals("0",initial.get("revision").getAsString());
            Client.execute(outsider.http,viewer.request(outsider.origin,mid,null,null,null),404);
            String revision="0";
            for(String emoji:new String[]{"👍","❤️","😆","😮","😢","😡",null}){
                var request=viewer.request(b.origin,mid,randomUUID(),revision,emoji);
                var dto=Client.execute(b.http,request,200).getAsJsonObject();
                changed(b,viewer,mid);
                assertEquals(dto,readReaction(b,viewer,mid));
                assertEquals(emoji,viewer.get(mid).mine);
                if("0".equals(revision)){
                    assertEquals(dto,Client.execute(b.http,request,200));
                    Client.execute(b.http,viewer.request(b.origin,mid,randomUUID(),revision,emoji),409);
                }
                revision=dto.get("revision").getAsString();
                var peer=readReaction(a,author,mid).getAsJsonObject("counts");
                assertEquals(group||emoji==null?json():json(emoji,"1"),peer);
            }
            Log.i(TAG,"Six emojis, removal, replay, conflict, outsider denied group="+group);
            var mutate=author.request(a.origin,mid,randomUUID(),"0","👍");
            Client.execute(a.http,mutate,200);
            if(!group) changed(b,viewer,mid);
            var updated=readReaction(b,viewer,mid);
            assertEquals(revision,updated.get("revision").getAsString());
            assertEquals(group?json():json("👍","1"),updated.getAsJsonObject("counts"));
            if(group) premiumText(a,b,viewer,room,true);
        }
        try(var again=bind(b,room,group)){
            readReaction(b,again,mid);
            assertEquals(group?0:1,again.get(mid).counts.size());
            premiumText(a,b,again,room,group);
            if(group){
                var period=b.authority(room).period;
                a.request("DELETE",GROUPS+"/"+room+"/members/"+b.scope.account()+"/periods/"+period,null,204);
                var retired=b.frame("subscription.retired");
                assertEquals(room,id(retired,"conversationId"));
                assertTrue(again.retire(retired));
                assertNull(again.get(mid));
            }
        }
        Log.i(TAG,"Premium reconnect and peer privacy PASS group="+group);
    }

    private static void revoked(Client c)throws Exception{
        c.request("GET","/api/v1/users/me",null,401);
        for(int i=0;i<250&&!c.lost;i++)Thread.sleep(50);
        assertTrue(c.lost);
    }
    private static volatile long confirmed;
    private static void trace(String message){
        Log.i("P2Phone","elapsedNs="+android.os.SystemClock.elapsedRealtimeNanos()+" "+message);
    }
    private static void proofs(OkHttpClient bare,JsonObject cfg,String release)throws Exception{
        var login=cfg.getAsJsonObject("c");
        String phone=login.get("phoneE164").getAsString();
        String replacement=randomUUID().toString();
        UUID actor;
        try(Client c=new Client(36444,bare,login,release)){
            c.connect(true);actor=c.scope.account();
            var current=new java.util.concurrent.atomic.AtomicReference<>(c.scope);
            var api=new com.nexa.chat.feature.messaging.v4.AccountHttp(c.origin,bare,c.http,c.scope,current::get,()->current.set(null));
            com.nexa.chat.feature.messaging.v4.ProofPipe.read(c.scope,false,()->api.requestRecovery(phone.toCharArray()),proof->{
                api.reset(proof.clone(),replacement.toCharArray());
                com.nexa.chat.feature.messaging.v4.Package2Device.denied(400,()->api.reset(proof.clone(),replacement.toCharArray()));
            });
            assertNull(current.get());revoked(c);
            Client.execute(bare,new Request.Builder().url(c.origin.resolve("/api/v1/auth/login")).post(body(login)).build(),401);
        }
        var changed=json("phoneE164",phone,"password",replacement);
        String next="+12025550158";
        boolean mixed="mixed".equals(InstrumentationRegistry.getArguments().getString("sub"));
        int port=mixed?36444:36445;
        confirmed=0;
        var race=new CyclicBarrier(2);
        var timed=bare.newBuilder().addNetworkInterceptor(chain->{
            String path=chain.request().url().encodedPath();
            boolean confirm=path.endsWith("/phone/confirm")&&chain.request().url().port()==port;
            boolean send=path.endsWith("/messages")&&chain.request().method().equals("POST");
            if(confirm||send){
                try{race.await(8,TimeUnit.SECONDS);}catch(Exception e){throw new IOException(e);}
                trace((confirm?"confirm":"send")+" start port="+chain.request().url().port());
            }
            var r=chain.proceed(chain.request());
            if(confirm&&r.code()==204)confirmed=android.os.SystemClock.elapsedRealtimeNanos();
            if(confirm||send)trace((confirm?"confirm":"send")+" status="+r.code());
            return r;
        }).build();
        try(Client c=new Client(port,timed,changed,release);Client other=new Client(72889-port,timed,changed,release)){
            assertEquals(actor,c.scope.account());
            c.connect(true);
            var current=new java.util.concurrent.atomic.AtomicReference<>(c.scope);
            var api=new com.nexa.chat.feature.messaging.v4.AccountHttp(c.origin,bare,c.http,c.scope,current::get,()->current.set(null));
            other.connect(true);
            UUID room=create(c);
            c.subscribe(c.authority(room),()->{});
            other.subscribe(other.authority(room),()->{});
            if(mixed)try(Client peer=new Client(36445,bare,cfg.getAsJsonObject("b"),release)){
                UUID op=randomUUID();
                String path="/api/v1/contacts/friend-requests";
                c.request("POST",path,json("recipientId",peer.scope.account(),"operationId",op),200);
                peer.request("POST",path+"/"+op+"/accept",null,200);
                UUID direct=id(c.request("POST","/api/v1/conversations/direct",json("peerUserId",peer.scope.account()),201).getAsJsonObject(),"id");
                directSubscribe(c,direct);
                directSubscribe(other,direct);
            }
            c.watch=other.watch=true;
            UUID operation=randomUUID();
            trace("mixed="+mixed+" sendId="+operation);
            var concurrent=other.authority(room).rest(other.origin,operation,"Concurrent retirement");
            var wrong=new com.nexa.chat.feature.messaging.v4.AccountHttp(other.origin,bare,other.http,other.scope,()->other.scope,()->fail());
            com.nexa.chat.feature.messaging.v4.ProofPipe.read(c.scope,true,
                ()->api.requestPhone(c.scope,next.toCharArray(),replacement.toCharArray()),proof->{
                    com.nexa.chat.feature.messaging.v4.Package2Device.denied(400,()->wrong.confirmPhone(other.scope,next.toCharArray(),proof.clone()));
                    var sending=other.http.newCall(concurrent);
                    var result=new CompletableFuture<Integer>();
                    sending.enqueue(new Callback(){
                        public void onFailure(Call call,IOException error){result.completeExceptionally(error);}
                        public void onResponse(Call call,Response r){try(r){result.complete(r.code());}}
                    });
                    api.confirmPhone(c.scope,next.toCharArray(),proof.clone());
                    int status=result.get(10,TimeUnit.SECONDS);
                    assertTrue(status==201||status==401);
                    try(Client fresh=new Client(36444,bare,json("phoneE164",next,"password",replacement),release)){
                        assertEquals(actor,fresh.scope.account());
                        var replay=new com.nexa.chat.feature.messaging.v4.AccountHttp(fresh.origin,bare,fresh.http,fresh.scope,()->fresh.scope,()->fail());
                        com.nexa.chat.feature.messaging.v4.Package2Device.denied(400,()->replay.confirmPhone(fresh.scope,next.toCharArray(),proof.clone()));
                    }
                });
            assertNull(current.get());revoked(c);
            assertTrue(confirmed>0);
            for(Client old:new Client[]{c,other}){
                assertTrue(old.done.await(13,TimeUnit.SECONDS));
                old.request("GET","/api/v1/users/me",null,401);
                Client.execute(bare,new Request.Builder().url(old.origin.resolve("/api/v1/auth/refresh"))
                    .post(body(json("refreshToken",old.refresh))).build(),401);
                trace("port="+old.origin.port()+" access=401 refresh=401 stale="+old.stale);
                assertEquals(1008,old.closing);
                assertEquals(1008,old.closed);
                assertFalse(old.stale);
            }
            try(Client fresh=new Client(port,bare,json("phoneE164",next,"password",replacement),release)){
                fresh.connect(true);
                fresh.subscribe(fresh.authority(room),()->{});
                var mid=id(Client.execute(fresh.http,fresh.authority(room).rest(fresh.origin,randomUUID(),"Fresh control"),201)
                        .getAsJsonObject(),"messageId");
                assertTrue(fresh.get(GROUPS+"/"+room+"/messages").getAsJsonArray("items").asList().stream()
                        .anyMatch(row->mid.equals(id(row.getAsJsonObject(),"messageId"))));
                assertFalse(c.stale||other.stale);
                trace("fresh send=201 history=verified stale=false");
            }
            Client.execute(bare,new Request.Builder().url(c.origin.resolve("/api/v1/auth/login")).post(body(changed)).build(),401);
        }
    }
    private static void recovery(Client c,UUID room,UUID call,UUID previous,UUID subscription)throws Exception{
        var grant=id(inboxItem(c,room),"directAuthorityId");
        c.connect(true);
        assertNotEquals(previous,c.generation);
        var scope=register(c,room,grant);
        assertNotEquals(subscription,id(scope,"subscriptionId"));
        var old=scope.deepCopy();
        old.addProperty("subscriptionId",subscription.toString());
        old.addProperty("connectionGeneration",previous.toString());
        var ice=signal(old,call,"ICE");
        ice.add("ice",json("mid","audio","index",0,"sdp","candidate:1"));
        sendCall(c,ice,"sync.error");
        var offer=signal(old,call,"OFFER");
        offer.addProperty("sdp","v=0");
        sendCall(c,offer,"sync.error");
        scope.addProperty("type","call.history");
        var rows=sendCall(c,scope,"call.history").getAsJsonArray("items");
        int count=0;
        for(var row:rows)if(call.equals(id(row.getAsJsonObject(),"callId"))){
            count++;
            assertTrue(row.getAsJsonObject().get("state").getAsString().matches("FAILED|ENDED"));
        }
        assertEquals(1,count);
    }
    private static JsonObject register(Client c,UUID room,UUID grant)throws Exception{
        var sub=directSubscribe(c,room);
        var scope=json("connectionGeneration",c.generation,"conversationId",room,"authorityId",grant,
                "subscriptionId",sub,"type","call.sync");
        assertTrue(c.socket.send(scope.toString()));
        var ready=c.frame("call.ready");
        assertEquals(sub,id(ready,"subscriptionId"));
        assertEquals(c.generation,id(ready,"connectionGeneration"));
        return scope;
    }
    private static JsonObject signal(JsonObject scope,UUID call,String kind){
        var o=scope.deepCopy();
        o.addProperty("type","call.signal");
        o.addProperty("mode","VOICE");
        o.addProperty("callId",call.toString());
        o.addProperty("operationId",randomUUID().toString());
        o.addProperty("kind",kind);
        o.add("sdp",com.google.gson.JsonNull.INSTANCE);
        o.add("ice",com.google.gson.JsonNull.INSTANCE);
        return o;
    }
    private static JsonObject sendCall(Client c,JsonObject o,String type)throws Exception{
        assertTrue(c.socket.send(o.toString()));
        return c.frame(type);
    }
    private static void negatives(Client a,Client b,Client c,UUID room,UUID left,UUID right)throws Exception{
        var x=register(a,room,left);
        var y=register(b,room,right);
        c.connect(true);
        Client.execute(c.http,new Request.Builder().url(c.origin.resolve("/realtime/subscriptions"))
                .header("X-Realtime-Connection",c.generation.toString()).header("X-Nexa-Retirement","1")
                .post(body(json("conversationId",room))).build(),404);
        UUID key=randomUUID();
        var invite=signal(x,key,"INVITE");
        var ack=sendCall(a,invite,"call.ack");
        assertEquals(ack,sendCall(a,invite,"call.ack"));
        assertEquals(key,id(b.frame("call.signal"),"callId"));
        sendCall(a,signal(x,randomUUID(),"INVITE"),"call.busy");
        Thread.sleep(31000);
        var history=y.deepCopy();
        history.addProperty("type","call.history");
        var missed=sendCall(b,history,"call.history").getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals(key,id(missed,"callId"));
        assertEquals("MISSED",missed.get("state").getAsString());
        b.connect(true);
        assertNotEquals(id(y,"connectionGeneration"),b.generation);
        var fresh=register(b,room,right);
        sendCall(b,history,"sync.error");
        var ice=signal(y,key,"ICE");
        ice.add("ice",json("mid","audio","index",0,"sdp","candidate:1"));
        sendCall(b,ice,"sync.error");
        var offer=signal(y,key,"OFFER");
        offer.addProperty("sdp","v=0");
        sendCall(b,offer,"sync.error");
        var current=fresh.deepCopy();current.addProperty("type","call.history");
        assertEquals("MISSED",sendCall(b,current,"call.history").getAsJsonArray("items").get(0)
                .getAsJsonObject().get("state").getAsString());
        UUID active=randomUUID();
        sendCall(a,signal(x,active,"INVITE"),"call.ack");b.frame("call.signal");
        sendCall(b,signal(fresh,active,"ACCEPT"),"call.ack");a.frame("call.signal");
        var end=signal(x,active,"HANGUP");
        var ended=sendCall(a,end,"call.ack");b.frame("call.signal");
        assertEquals(ended,sendCall(a,end,"call.ack"));
        sendCall(a,signal(x,active,"HANGUP"),"sync.error");
        assertEquals("ENDED",sendCall(b,current,"call.history").getAsJsonArray("items").get(0)
                .getAsJsonObject().get("state").getAsString());
        b.request("POST","/api/v1/auth/logout",json("refreshToken",b.refresh),204);
        b.request("GET","/api/v1/inbox",null,401);
    }
    private static UUID directSubscribe(Client client, UUID room) throws Exception {
        var response=Client.execute(client.http,new Request.Builder()
                .url(client.origin.resolve("/realtime/subscriptions"))
                .header("X-Realtime-Connection",client.generation.toString())
                .header("X-Nexa-Retirement","1")
                .post(body(json("conversationId",room))).build(),201).getAsJsonObject();
        assertEquals(client.generation,id(response,"connectionGeneration"));
        return id(response,"subscriptionId");
    }

    private static JsonObject inboxItem(Client c, UUID room) throws Exception {
        for(var item:c.get("/api/v1/inbox").getAsJsonArray("items"))
            if(room.equals(id(item.getAsJsonObject(),"conversationId"))) return item.getAsJsonObject();
        throw new AssertionError("Missing DIRECT");
    }

    private static JsonElement scoped(Client c, JsonObject item, String path, int status) throws Exception {
        var req=new Request.Builder().url(c.origin.resolve(path))
                .header("X-Direct-Authority",id(item,"directAuthorityId").toString())
                .header("X-Visibility-Revision",item.get("visibilityRevision").getAsString());
        if(path.endsWith("/delivery")) req.put(RequestBody.create(new byte[0],null));
        return Client.execute(c.http,req.build(),status);
    }

    private static UUID sendText(Client c, JsonObject item, String path) throws Exception {
        var data=json("clientMessageId",randomUUID(),"type","TEXT","body","Receipt acceptance",
                "attachmentIds",new JsonArray(),"replyToMessageId",JsonNull.INSTANCE);
        var req=new Request.Builder().url(c.origin.resolve(path))
                .header("X-Direct-Authority",id(item,"directAuthorityId").toString()).post(body(data));
        return id(Client.execute(c.http,req.build(),201).getAsJsonObject().getAsJsonObject("message"),"messageId");
    }

    private static JsonObject evidence(Client c, JsonObject item, String path, UUID mid,
                                       boolean delivered, boolean read) throws Exception {
        // Pace the fixture below the serving read quota. Never retry a failed request.
        Thread.sleep(11000);
        var dto=scoped(c,item,path+"/"+mid+"/receipt",200).getAsJsonObject();
        assertEquals(3,dto.size());
        assertEquals(mid,id(dto,"messageId"));
        assertEquals(delivered,!dto.get("deliveredAt").isJsonNull());
        assertEquals(read,!dto.get("readAt").isJsonNull());
        for(String field:List.of("deliveredAt","readAt"))
            if(!dto.get(field).isJsonNull()) java.time.Instant.parse(dto.get(field).getAsString());
        return dto;
    }

    private static void receipts(Client a, Client b) throws Exception {
        for(Client c:List.of(a,b))
            assertTrue(PremiumInboxWire.capabilities(c.get("/api/v1/capabilities").toString()).receipt);
        String open="/api/v1/conversations/direct";
        var left=a.request("POST",open,json("peerUserId",b.scope.account()),200).getAsJsonObject();
        var right=b.request("POST",open,json("peerUserId",a.scope.account()),200).getAsJsonObject();
        UUID room=id(left,"id");
        assertEquals(room,id(right,"id"));
        String base="/api/v1/conversations/"+room, path=base+"/messages";
        var sender=inboxItem(a,room);
        var reader=inboxItem(b,room);
        assertEquals(id(left,"directAuthorityId"),id(sender,"directAuthorityId"));
        assertEquals(id(right,"directAuthorityId"),id(reader,"directAuthorityId"));
        UUID first=sendText(a,sender,path);
        evidence(a,sender,path,first,false,false);
        scoped(b,reader,path+"/"+first+"/receipt",404);
        String delivery=path+"/"+first+"/delivery";
        scoped(a,sender,delivery,404);
        scoped(b,reader,delivery,204);
        var delivered=evidence(a,sender,path,first,true,false);
        scoped(b,reader,delivery,204);
        assertEquals(delivered,evidence(a,sender,path,first,true,false));
        UUID second=sendText(a,sender,path);
        // Only this disposable fixture explicitly observes the entire returned prefix.
        long start=reader.get("readThrough").isJsonNull()?0:reader.get("readThrough").getAsLong();
        var observed=new TreeMap<Long,UUID>();
        for(var entry:b.get(path+"?limit=100").getAsJsonArray("items")){
            var row=entry.getAsJsonObject();
            long seq=row.get("serverSequence").getAsLong();
            if(seq>start) assertNull(observed.put(seq,id(row,"messageId")));
        }
        assertEquals(second,observed.lastEntry().getValue());
        var cursor=json("throughMessageId",second,"visibilityRevision",reader.get("visibilityRevision").getAsString(),
                "observedMessageIds",new ArrayList<>(observed.values()));
        Client.execute(b.http,new Request.Builder().url(b.origin.resolve(base+"/read-cursor"))
                .header("X-Direct-Authority",id(reader,"directAuthorityId").toString()).put(body(cursor)).build(),200);
        var seen=evidence(a,sender,path,first,true,true);
        assertEquals(delivered.get("deliveredAt"),seen.get("deliveredAt"));
        var early=evidence(a,sender,path,second,false,true);
        var expected=Map.of(first,seen,second,early);
        UUID subscription=null;
        for(int round=0;round<3;round++){
            if(round==2){
                a.socket.cancel();
                File signal=new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(),"resume-replica");
                assertFalse(signal.exists());
                Log.i(TAG,"Await replica restart");
                for(int i=0;i<180 && !signal.exists();i++) Thread.sleep(1000);
                assertTrue(signal.delete());
            }
            a.connect();
            subscription=directSubscribe(a,room);
            if(round>0) assertEquals(seen,evidence(a,sender,path,first,true,true));
            if(round>0) assertEquals(early,evidence(a,sender,path,second,false,true));
            var remaining=new HashMap<>(expected);
            for(var entry:scoped(a,sender,path+"?limit=2",200).getAsJsonObject().getAsJsonArray("items")){
                var row=entry.getAsJsonObject();
                assertEquals(remaining.remove(id(row,"messageId")),row.getAsJsonObject("receipt"));
            }
            assertTrue(remaining.isEmpty());
            Log.i(TAG,"Receipt GET + scoped HISTORY matched round="+round);
        }
        b.request("POST","/api/v1/auth/logout",json("refreshToken",b.refresh),204);
        scoped(b,reader,path+"/"+second+"/delivery",401);
        evidence(a,sender,path,second,false,true);
        Client.execute(a.writer,new Request.Builder().url(a.app.resolve("/api/v1/users/me/blocks/"+b.scope.account()))
                .put(RequestBody.create(new byte[0],null)).build(),204);
        var retired=a.frame("subscription.retired");
        assertEquals(subscription,id(retired,"subscriptionId"));
        assertEquals(a.generation,id(retired,"connectionGeneration"));
        scoped(a,sender,path+"/"+first+"/receipt",404);
        scoped(a,sender,path+"?limit=2",404);
        Log.i(TAG,"Logout 401, block retirement and concealment PASS");
    }

    private static void concurrent(Client a, Client b, UUID room, UUID grant, UUID subscription) throws Exception {
        String path="/api/v1/conversations/"+room+"/messages";
        var pool=Executors.newFixedThreadPool(2);
        var gate=new CyclicBarrier(2);
        var writes=new ArrayList<Future<JsonObject>>();
        try {
            for(int i=0;i<2;i++) writes.add(pool.submit(()->{
                UUID key=randomUUID();
                var data=json("clientMessageId",key,"type","TEXT","body","Concurrent acceptance",
                        "attachmentIds",new JsonArray(),"replyToMessageId",JsonNull.INSTANCE);
                var request=new Request.Builder().url(a.origin.resolve(path))
                        .header("X-Direct-Authority",grant.toString()).post(body(data)).build();
                gate.await(5,TimeUnit.SECONDS);
                var result=Client.execute(a.http,request,201).getAsJsonObject();
                assertEquals(result,Client.execute(a.http,request,200).getAsJsonObject());
                var row=result.getAsJsonObject("message");
                assertEquals(key,id(row,"clientMessageId"));
                assertEquals(id(row,"messageId"),id(result.getAsJsonObject("acknowledgement"),"messageId"));
                return row;
            }));
            var expected=new HashMap<UUID,JsonElement>();
            var pending=new HashSet<UUID>();
            for(var write:writes){
                var row=write.get(12,TimeUnit.SECONDS);
                assertNull(expected.put(id(row,"messageId"),row.get("serverSequence")));
            }
            pending.addAll(expected.keySet());
            long last=0;
            for(int i=0;i<2;i++){
                var frame=b.frame("message.live");
                assertEquals(room,id(frame,"conversationId"));
                assertEquals(subscription,id(frame,"subscriptionId"));
                assertEquals(b.generation,id(frame,"connectionGeneration"));
                var live=frame.getAsJsonObject("payload");
                assertTrue(pending.remove(id(live,"messageId")));
                assertEquals(expected.get(id(live,"messageId")),live.get("serverSequence"));
                long sequence=live.get("serverSequence").getAsLong();
                assertTrue(sequence>last);
                last=sequence;
            }
            pending.addAll(expected.keySet());
            for(var entry:b.get(path).getAsJsonArray("items")){
                var row=entry.getAsJsonObject();
                var seq=expected.get(id(row,"messageId"));
                if(seq!=null){assertEquals(seq,row.get("serverSequence"));assertTrue(pending.remove(id(row,"messageId")));}
            }
            assertTrue(pending.isEmpty());
            assertNull("duplicate concurrent LIVE",b.events.poll(2200,TimeUnit.MILLISECONDS));
            Log.i(TAG,"Concurrent "+a.origin.port()+"->"+b.origin.port()+" 201/200, ordered LIVE and HISTORY PASS");
        } finally {pool.shutdownNow();}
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
            if(round==1) concurrent(a,b,room,id(left,"directAuthorityId"),subscription);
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
