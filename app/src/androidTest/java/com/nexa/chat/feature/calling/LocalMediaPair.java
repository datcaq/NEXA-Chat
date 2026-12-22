package com.nexa.chat.feature.calling;

import android.os.*;
import android.util.Log;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import java.nio.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.webrtc.*;
import static org.junit.Assert.*;

/** TEST ONLY. Two authenticated disposable principals. Local loopback or isolated authenticated signaling. */
public final class LocalMediaPair {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final String TAG="P2LocalMedia";

    public interface Cut {void run(UUID call,Runnable local,Runnable remote)throws Exception;}
    public static final class Link {
        private long deadline;
        public void inheritTiming(Link previous){
            if(previous.deadline<=0)throw new IllegalStateException();
            deadline=previous.deadline;
        }
        public Cut cut;
        public boolean fresh;
        public javax.net.ssl.X509TrustManager trust;
        public UUID resume;
        public UUID previous;
        public UUID oldSub;
        final UUID gen,sub;
        final okhttp3.WebSocket socket;
        final java.util.concurrent.BlockingQueue<String> queue;
        final okhttp3.OkHttpClient client;
        final okhttp3.HttpUrl origin;
        public Link(UUID gen,UUID sub,okhttp3.WebSocket socket,java.util.concurrent.BlockingQueue<String> queue,
                    okhttp3.OkHttpClient client,okhttp3.HttpUrl origin){
            this.gen=gen;this.sub=sub;this.socket=socket;this.queue=queue;this.client=client;this.origin=origin;
        }
    }
    static Runnable stop(Side side,long cut){
        return ()->InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            side.codec.retire();side.wire.close();
            assertTrue(side.peer.released());
            assertEquals(CallStateMachine.State.ENDED,side.call.state());
            Log.i(TAG,"retired "+side.shade+" ms="+(SystemClock.elapsedRealtime()-cut));
        });
    }
    private static void assertRelay(Side side)throws Exception{
        var result=new java.util.concurrent.CompletableFuture<Boolean>();
        side.peer.connectionForTest().getStats(report->{
            var all=report.getStatsMap();
            for(var stat:all.values())if("transport".equals(stat.getType())){
                var selected=all.get(stat.getMembers().get("selectedCandidatePairId"));
                if(selected==null)continue;
                var local=all.get(selected.getMembers().get("localCandidateId"));
                var remote=all.get(selected.getMembers().get("remoteCandidateId"));
                result.complete(local!=null&&remote!=null&&"relay".equals(local.getMembers().get("candidateType"))
                    &&"relay".equals(remote.getMembers().get("candidateType")));
                return;
            }
            result.complete(false);
        });
        assertTrue(result.get(5,java.util.concurrent.TimeUnit.SECONDS));
        Log.i(TAG,"selected relay to relay");
    }
    static void pump(Side side){
        String raw;
        while((raw=side.link.queue.poll())!=null){
            String frame=raw;
            var obj=com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
            String type=obj.get("type").getAsString();
            if(type.startsWith("call.")){
                InstrumentationRegistry.getInstrumentation().runOnMainSync(()->assertTrue(side.wire.route(frame)));
                if(type.equals("call.ready"))side.synced=true;
                if(type.equals("call.history"))side.history=true;
                if(type.equals("call.signal"))Log.i(TAG,"received "+obj.get("kind").getAsString()+" rev="+obj.get("revision").getAsLong()+" t="+SystemClock.elapsedRealtime());
            }else if(type.equals("sync.error")||type.contains("retired"))fail(type);
        }
    }
    private static class Side {
        Link link;
        CandidateCalls codec;
        RealtimeCalling wire;
        boolean synced,history;
        final CallAdmission admission;
        final RtcEngine engine;
        final RtcPeer peer;
        final DirectCall call;
        UUID generation=UUID.randomUUID();
        int candidates;
        final CallChannel channel;
        final CallSignalingDispatcher dispatch;
        final AtomicInteger audio=new AtomicInteger(),video=new AtomicInteger(),sent=new AtomicInteger();
        final int shade;
        long revision;
        Side other;

        Side(CallAdmission admission,int shade,Link link) {
            this.link=link;
            this.admission=admission;
            this.shade=shade;
            var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
            engine=new RtcEngine(context,(buffer,format,channels,rate,length,time)->{
                // Replace every muted input sample. No physical microphone or speaker in this AVD.
                var pcm=buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                pcm.clear();
                int hz=shade<100?500:1000;
                for(int i=0;i<pcm.capacity()/2;i++)
                    pcm.putShort((short)(9000*Math.sin(2*Math.PI*hz*i/rate)));
                sent.incrementAndGet();
                return time;
            });

            if(link!=null){
                generation=link.gen;
                codec=new CandidateCalls(admission,generation,link.sub);
                codec.inheritDeadline(link.deadline);
                wire=new RealtimeCalling(admission,generation,"nexa.premium.v1",codec,admission::valid,link.socket::send);
                dispatch=wire.dispatcher();
                assertTrue(link.socket.send(link.fresh?codec.freshSync():codec.sync()));
            }else dispatch=new CallSignalingDispatcher((owner,op,kind,sdp,ice)->{
                if(kind==CallSignalingPort.Kind.ICE) candidates++;
                var dst=other;
                var signal=new CallSignalingDispatcher.Signal(owner.id,owner.chat.conversation,
                        dst.admission.chat.lineage,op,UUID.randomUUID(),++revision,kind,sdp,ice);
                var envelope=new CallChannel.Frame(dst.admission,dst.generation,owner.chat.session.account(),signal);
                MAIN.post(()->dst.channel.receive(envelope));
                return true;
            });
            channel=new CallChannel(admission,generation,dispatch,SystemClock::elapsedRealtime);
            call=engine.createCall(admission,dispatch,null,false,null);
            peer=engine.ownedPeer();
        }

        void sinks(){
            for(var receiver:peer.connectionForTest().getReceivers()){
                var track=receiver.track();
                if(track instanceof VideoTrack) ((VideoTrack)track).addSink(frame->{
                    var yuv=frame.getBuffer().toI420();
                    if(yuv!=null) try{
                        if(Math.abs((yuv.getDataY().get(0)&255)-other.shade)<25) video.incrementAndGet();
                    } finally { yuv.release(); }
                });
                if(track instanceof AudioTrack) ((AudioTrack)track).addSink((data,bits,rate,channels,frames,ts)->{
                    var bytes=data.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                    bytes.rewind();
                    int count=Math.min(frames,bytes.remaining()/(2*channels));
                    if(bits!=16 || count<40) return;
                    int hz=other.shade<100?500:1000;
                    double x=0,y=0;
                    for(int i=0;i<count;i++){
                        double sample=bytes.getShort(i*channels*2);
                        x+=sample*Math.cos(2*Math.PI*i*hz/rate);
                        y+=sample*Math.sin(2*Math.PI*i*hz/rate);
                    }
                    if(Math.hypot(x,y)>count*200) audio.incrementAndGet();
                });
            }
            assertTrue(call.microphone(true));
        }

        void frame(){
            var yuv=JavaI420Buffer.allocate(160,120);
            for(var plane:Arrays.asList(yuv.getDataY(),yuv.getDataU(),yuv.getDataV())){
                int value=plane.capacity()>=160*120?shade:128;
                while(plane.hasRemaining()) plane.put((byte)value);
            }
            var frame=new VideoFrame(yuv,0,System.nanoTime());
            try { peer.injectForTest(frame); } finally { frame.release(); }
        }

        void renewLocalSignaling(){
            assertTrue(candidates>0);
            UUID prior=generation;
            channel.disconnected(prior);
            assertEquals(CallStateMachine.State.RECONNECTING,call.state());
            generation=UUID.randomUUID();
            assertTrue(channel.resume(admission,generation));
            var stale=new CallSignalingDispatcher.Signal(admission.id,admission.chat.conversation,
                    admission.chat.lineage,UUID.randomUUID(),UUID.randomUUID(),999,
                    CallSignalingPort.Kind.HANGUP,null,null);
            assertFalse(channel.receive(new CallChannel.Frame(admission,prior,other.admission.chat.session.account(),stale)));
            assertTrue(peer.reconcileConnected());
            assertTrue(connected());
            assertTrue(call.muted());
        }

        boolean connected(){return call.state()==CallStateMachine.State.CONNECTED;}
        boolean received(){return audio.get()>=5 && (!admission.video||video.get()>=5);}
        void report(){ Log.i(TAG,"state="+call.state()+" input="+sent+" remoteTone="+audio+" remoteFrames="+video); }
    }

    public static void run(ChatAdmission a,ChatAdmission b) throws Exception {
        assertTrue(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone"));
        assertEquals(a.conversation,b.conversation);
        assertNotEquals(a.session.account(),b.session.account());
        assertNotEquals(a.session.sessionId(),b.session.sessionId());
        exercise(a,b,false);
        exercise(a,b,true);
    }

    // Accept before creating either native peer so both legs start relay-only.
    private static void signalBeforeMedia(Side from,Side to,CallSignalingPort.Kind kind)throws Exception{
        UUID op=UUID.randomUUID();
        assertTrue(from.link.socket.send(from.codec.encode(from.generation,from.admission,op,kind,null,null)));
        var ack=com.google.gson.JsonParser.parseString(from.link.queue.poll(8,java.util.concurrent.TimeUnit.SECONDS)).getAsJsonObject();
        assertEquals("call.ack",ack.get("type").getAsString());
        assertEquals(from.admission.id.toString(),ack.get("callId").getAsString());
        assertEquals(op.toString(),ack.get("operationId").getAsString());
        assertEquals(from.generation.toString(),ack.get("connectionGeneration").getAsString());
        var frame=com.google.gson.JsonParser.parseString(to.link.queue.poll(8,java.util.concurrent.TimeUnit.SECONDS)).getAsJsonObject();
        assertEquals("call.signal",frame.get("type").getAsString());
        assertEquals(to.admission.chat.conversation.toString(),frame.get("conversationId").getAsString());
        assertEquals("VIDEO",frame.get("mode").getAsString());
        assertEquals(op.toString(),frame.get("operationId").getAsString());
        assertEquals(kind.name(),frame.get("kind").getAsString());
        assertEquals(to.admission.id.toString(),frame.get("callId").getAsString());
        assertEquals(to.generation.toString(),frame.get("connectionGeneration").getAsString());
        assertEquals(to.link.sub.toString(),frame.get("subscriptionId").getAsString());
        assertEquals(to.admission.chat.lineage.toString(),frame.get("authorityId").getAsString());
        assertEquals(from.admission.chat.session.account().toString(),frame.get("sender").getAsString());
    }

    public static void exercise(ChatAdmission a,ChatAdmission b,boolean retire,Link... links) throws Exception {
        long started=SystemClock.elapsedRealtime();
        boolean video=links.length==0||!"p2Voice".equals(InstrumentationRegistry.getArguments().getString("tv2Mode"));
        var live=new AtomicBoolean(true);
        var participants=new HashSet<>(Arrays.asList(a.session.account(),b.session.account()));
        boolean resume=links.length>0&&links[0].resume!=null;
        var id=resume?links[0].resume:UUID.randomUUID();
        Side[] sides=new Side[2];
        var test=InstrumentationRegistry.getInstrumentation();
        var ready=new AtomicBoolean();
        try {
            test.runOnMainSync(()->{
                sides[0]=new Side(new CallAdmission(a,()->live.get()?a:null,id,a.session.account(),participants,video,true),50,links.length==0?null:links[0]);
                sides[1]=new Side(new CallAdmission(b,()->live.get()?b:null,id,a.session.account(),participants,video,true),190,links.length==0?null:links[1]);
                sides[0].other=sides[1];sides[1].other=sides[0];
            });
            if(links.length>0)for(var side:sides){
                for(int i=0;i<100&&!side.synced;i++){pump(side);Thread.sleep(50);}
                assertTrue(side.synced);
            }
            boolean relay=links.length>0&&links[0].trust!=null;
            if(relay&&!resume){
                signalBeforeMedia(sides[0],sides[1],CallSignalingPort.Kind.INVITE);
                signalBeforeMedia(sides[1],sides[0],CallSignalingPort.Kind.ACCEPT);
            }
            if(resume||relay){
                if(resume)for(var side:sides){
                    assertNotEquals(side.link.previous,side.link.gen);
                    assertNotEquals(side.link.oldSub,side.link.sub);
                    var stale=com.google.gson.JsonParser.parseString(side.codec.history()).getAsJsonObject();
                    stale.addProperty("connectionGeneration",side.link.previous.toString());
                    stale.addProperty("subscriptionId",side.link.oldSub.toString());
                    assertTrue(side.link.socket.send(stale.toString()));
                    String denied=side.link.queue.poll(5,java.util.concurrent.TimeUnit.SECONDS);
                    assertNotNull(denied);
                    assertEquals("sync.error",com.google.gson.JsonParser.parseString(denied).getAsJsonObject().get("type").getAsString());
                }
                for(var side:sides){
                    assertTrue(side.link.socket.send(side.codec.history()));
                    for(int i=0;i<100&&!side.history;i++){pump(side);Thread.sleep(50);}
                    assertTrue(side.history);
                    assertTrue(side.codec.reconciledHistory());
                }
                Log.i(TAG,"both histories accepted resume="+resume+" t="+SystemClock.elapsedRealtime());
                if(relay){
                    long deadline=Math.max(sides[0].codec.nextLeaseAt(),sides[1].codec.nextLeaseAt());
                    Log.i(TAG,"lease deadline="+deadline);
                    while(SystemClock.elapsedRealtime()<deadline){
                        for(var side:sides)pump(side);
                        Thread.sleep(40);
                    }
                    for(var side:sides){
                        var lease=side.codec.lease(side.link.client,side.link.origin,()->side.codec.reconciledHistory()&&side.other.codec.reconciledHistory());
                        test.runOnMainSync(()->side.peer.relayForTest(lease,side.link.trust));
                        Log.i(TAG,"relay only configured");
                    }
                }
                test.runOnMainSync(()->{
                    assertTrue(sides[1].codec.beginReconciled(sides[1].call));
                    assertTrue(sides[0].codec.beginReconciled(sides[0].call));
                });
            }else{
            test.runOnMainSync(()->assertTrue(sides[0].call.start()));
            if(links.length>0)for(int i=0;i<100;i++){
                pump(sides[0]);pump(sides[1]);
                if(sides[1].call.state()==CallStateMachine.State.INCOMING)break;
                Thread.sleep(50);
            }
            test.runOnMainSync(()->assertTrue(sides[1].call.accept()));
            }
            for(int i=0;i<200 && !ready.get();i++){
                Thread.sleep(100);
                if(links.length>0)for(var side:sides)pump(side);
                test.runOnMainSync(()->ready.set(sides[0].connected() && sides[1].connected()));
            }
            test.runOnMainSync(()->{for(var side:sides) side.report();});
            if(!ready.get()){
                test.runOnMainSync(()->sides[0].call.hangup());
                fail("ICE did not connect");
            }
            if(links.length>0)for(var side:sides){
                if(side.link.trust!=null){assertRelay(side);continue;}
                assertNotNull(side.codec.lease(side.link.client,side.link.origin,()->side.generation.equals(side.link.gen)&&side.connected()));
                Log.i(TAG,"Lease PASS");
                if(side.link.fresh&&side.link.cut!=null){
                    try{side.codec.lease(side.link.client,side.link.origin,()->side.connected());fail("unthrottled");}
                    catch(IllegalArgumentException expected){assertTrue(side.connected());}
                }
            }
            long renewAt=SystemClock.elapsedRealtime()+5100;
            test.runOnMainSync(()->{for(var side:sides){side.sinks();Log.i(TAG,"ICE="+side.peer.connectionForTest().iceConnectionState()+" ms="+(SystemClock.elapsedRealtime()-started));}});
            for(int i=0;i<120 && !(sides[0].received()&&sides[1].received());i++){
                test.runOnMainSync(()->{if(video)for(var side:sides) side.frame();});
                Thread.sleep(100);
            }
            if(links.length>0&&links[0].fresh&&!resume){
                while(SystemClock.elapsedRealtime()<renewAt){
                    for(var side:sides)pump(side);
                    test.runOnMainSync(()->{for(var side:sides)side.frame();});
                    Thread.sleep(80);
                }
                for(var side:sides){
                    assertNotNull(side.codec.lease(side.link.client,side.link.origin,side::connected));
                    side.link.deadline=side.codec.nextLeaseAt();
                    Log.i(TAG,"Renewed lease deadline="+side.link.deadline);
                }
            }
            test.runOnMainSync(()->{
                for(var side:sides) side.report();
                if(links.length>0&&links[0].cut!=null)return;
                for(var side:sides){
                    side.call.foreground(false);
                    assertTrue(side.call.muted());
                    side.call.foreground(true);
                    assertTrue(side.call.muted());
                }
                if(retire&&links.length>0)return;
                if(retire){
                    for(var side:sides) side.renewLocalSignaling();
                    live.set(false);
                    for(var side:sides) assertEquals(CallStateMachine.State.ENDED,side.call.state());
                } else sides[0].call.hangup();
            });
            if(links.length>0&&links[0].cut!=null){
                for(var side:sides)assertTrue(side.received());
                long cut=SystemClock.elapsedRealtime();
                links[0].cut.run(id,stop(sides[0],cut),stop(sides[1],cut));
            }else if(retire&&links.length>0){
                var request=new okhttp3.Request.Builder().url(links[0].origin.resolve("/api/v1/users/me/blocks/"+b.session.account()))
                    .put(okhttp3.RequestBody.create(new byte[0],null)).build();
                try(var response=links[0].client.newCall(request).execute()){assertEquals(204,response.code());}
                for(var side:sides){
                    boolean retired=false;
                    for(int i=0;i<30&&!retired;i++){
                        var raw=side.link.queue.poll(1,java.util.concurrent.TimeUnit.SECONDS);
                        if(raw==null)continue;
                        var frame=com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
                        if(!"subscription.retired".equals(frame.get("type").getAsString()))continue;
                        assertEquals(side.link.sub.toString(),frame.get("subscriptionId").getAsString());
                        assertEquals(side.link.gen.toString(),frame.get("connectionGeneration").getAsString());
                        assertEquals(a.conversation.toString(),frame.get("conversationId").getAsString());
                        test.runOnMainSync(()->{side.codec.retire();side.wire.close();});
                        retired=true;
                    }
                    assertTrue(retired);
                }
            }
            if(links.length>0)for(int i=0;i<100&&!sides[1].peer.released();i++){pump(sides[1]);Thread.sleep(50);}
            test.runOnMainSync(()->{
                for(var side:sides){
                    assertTrue(side.peer.released());
                    assertEquals(CallStateMachine.State.ENDED,side.call.state());
                }
                Log.i(TAG,"Both ended and released, local generation renewal + revoke="+retire);
            });
            if(links.length>0)Log.i(TAG,"released ms="+(SystemClock.elapsedRealtime()-started));
            for(var side:sides) assertTrue("Decoded peer tone and video required",side.received());
        } finally {
            test.runOnMainSync(()->{for(var side:sides) if(side!=null){side.channel.close();side.engine.close();}});
        }
    }
}
