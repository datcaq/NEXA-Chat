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

/** TEST ONLY. Two authenticated disposable principals. Local signaling, no call endpoints. */
public final class LocalMediaPair {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final String TAG="P2LocalMedia";

    private static class Side {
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

        Side(CallAdmission admission,int shade) {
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

            dispatch=new CallSignalingDispatcher((owner,op,kind,sdp,ice)->{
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
        boolean received(){return audio.get()>=5 && video.get()>=5;}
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

    private static void exercise(ChatAdmission a,ChatAdmission b,boolean retire) throws Exception {
        var live=new AtomicBoolean(true);
        var participants=new HashSet<>(Arrays.asList(a.session.account(),b.session.account()));
        var id=UUID.randomUUID();
        Side[] sides=new Side[2];
        var test=InstrumentationRegistry.getInstrumentation();
        var ready=new AtomicBoolean();
        try {
            test.runOnMainSync(()->{
                sides[0]=new Side(new CallAdmission(a,()->live.get()?a:null,id,a.session.account(),participants,true,true),50);
                sides[1]=new Side(new CallAdmission(b,()->live.get()?b:null,id,a.session.account(),participants,true,true),190);
                sides[0].other=sides[1];sides[1].other=sides[0];
                assertTrue(sides[0].call.start());
            });
            test.runOnMainSync(()->assertTrue(sides[1].call.accept()));
            for(int i=0;i<200 && !ready.get();i++){
                Thread.sleep(100);
                test.runOnMainSync(()->ready.set(sides[0].connected() && sides[1].connected()));
            }
            test.runOnMainSync(()->{for(var side:sides) side.report();});
            assertTrue("ICE did not connect",ready.get());
            test.runOnMainSync(()->{for(var side:sides) side.sinks();});
            for(int i=0;i<120 && !(sides[0].received()&&sides[1].received());i++){
                test.runOnMainSync(()->{for(var side:sides) side.frame();});
                Thread.sleep(100);
            }
            test.runOnMainSync(()->{
                for(var side:sides) side.report();
                for(var side:sides){
                    side.call.foreground(false);
                    assertTrue(side.call.muted());
                    side.call.foreground(true);
                    assertTrue(side.call.muted());
                }
                if(retire){
                    for(var side:sides) side.renewLocalSignaling();
                    live.set(false);
                    for(var side:sides) assertEquals(CallStateMachine.State.ENDED,side.call.state());
                } else sides[0].call.hangup();
            });
            test.runOnMainSync(()->{
                for(var side:sides){
                    assertTrue(side.peer.released());
                    assertEquals(CallStateMachine.State.ENDED,side.call.state());
                }
                Log.i(TAG,"Both ended and released, local generation renewal + revoke="+retire);
            });
            for(var side:sides) assertTrue("Decoded peer tone and video required",side.received());
        } finally {
            test.runOnMainSync(()->{for(var side:sides) if(side!=null){side.channel.close();side.engine.close();}});
        }
    }
}
