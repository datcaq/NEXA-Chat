package com.nexa.chat.feature.calling

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import io.livekit.android.*
import io.livekit.android.audio.NoAudioHandler

import io.livekit.android.room.track.RemoteAudioTrack
import io.livekit.android.room.track.RemoteVideoTrack
import io.livekit.android.room.track.video.VideoFrameCapturer
import kotlinx.coroutines.*
import livekit.org.webrtc.*
import livekit.org.webrtc.audio.JavaAudioDeviceModule
import okhttp3.OkHttpClient
import java.nio.*
import java.util.concurrent.atomic.AtomicInteger

object NativeGroup {
    @JvmStatic fun hostFlow(bare: OkHttpClient, a: GroupSfuHttp, b: GroupSfuHttp) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk_gphone"))
        val transport = bare.newBuilder().dns(object : okhttp3.Dns {
            override fun lookup(name: String): List<java.net.InetAddress> {
                check(name == "nexa-stage.test")
                return listOf(java.net.InetAddress.getByAddress(byteArrayOf(10,0,2,2)))
            }
        }).build()
        fun endpoint(api: GroupSfuHttp) = GroupCalling(ctx, api, GroupSfuHttp.Mode.VIDEO) {
            LiveKit.create(it, overrides = LiveKitOverrides(okHttpClient = transport,
                audioOptions = AudioOptions(audioHandler = NoAudioHandler())))
        }
        runBlocking(Dispatchers.Main) {
            val x = endpoint(a)
            val y = endpoint(b)
            try {
                val id = x.invite()
                val invitation = checkNotNull(y.currentCall())
                check(invitation.state == "RINGING" && invitation.mode == GroupSfuHttp.Mode.VIDEO)
                check(invitation.call == id)
                val guest = y.accept(invitation.call)
                val joined = checkNotNull(x.currentCall())
                check(joined.call == id && joined.state == "ACCEPTED" && joined.revision > invitation.revision)
                Log.i("NativeGroup", "authenticated invitation and JOIN reconciled")
                val host = x.enter()
                withTimeout(12000) {
                    while (host.remoteParticipants.size != 1 || guest.remoteParticipants.size != 1) delay(100)
                }
                Log.i("NativeGroup", "host joined")
                x.microphone(true)
                y.microphone(true)
                x.camera(true)
                withTimeout(15000) {
                    fun tracks(room: io.livekit.android.room.Room) = room.remoteParticipants.values
                        .flatMap { it.trackPublications.values }.mapNotNull { it.track }
                    while (tracks(host).none { it is RemoteAudioTrack } ||
                        tracks(guest).none { it is RemoteAudioTrack } ||
                        tracks(guest).none { it is RemoteVideoTrack }) delay(100)
                }
                Log.i("NativeGroup", "host subscribed")
                x.microphone(false)
                x.camera(false)
                val resumed = y.enter()
                withTimeout(15000) {
                    while (host.remoteParticipants.size != 1 || resumed.remoteParticipants.size != 1) delay(100)
                }
                y.microphone(true)
                withTimeout(15000) {
                    while (host.remoteParticipants.values.none { participant ->
                            participant.trackPublications.values.any { it.track is RemoteAudioTrack }
                        }) delay(100)
                }
                Log.i("NativeGroup", "host rejoined")
                y.end()
                withTimeout(8000) { while (host.remoteParticipants.isNotEmpty()) delay(100) }
                x.end()
                Log.i("NativeGroup", "host ended")
            } finally { y.close(); x.close() }
        }
    }

    @JvmStatic fun run(bare:OkHttpClient, host:GroupSfuHttp.Lease, guest:GroupSfuHttp.Lease, cut:Runnable) {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk_gphone"))
        val generated=AtomicInteger()
        val modules=List(2){JavaAudioDeviceModule.builder(ctx).setAudioBufferCallback { buffer,_,_,rate,_,time ->
            val b=buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            b.clear()
            repeat(b.capacity()/2){b.putShort((9000*kotlin.math.sin(2*Math.PI*500*it/rate)).toInt().toShort())}
            generated.incrementAndGet()
            time
        }.createAudioDeviceModule().apply{
            setMicrophoneMute(true)
            setSpeakerMute(true)
        }}
        val rooms=modules.map { adm ->
            LiveKit.create(ctx,options=RoomOptions(videoTrackPublishDefaults=io.livekit.android.room.participant.VideoTrackPublishDefaults(simulcast=false),
                audioTrackCaptureDefaults=io.livekit.android.room.track.LocalAudioTrackOptions(noiseSuppression=false,echoCancellation=false,autoGainControl=false)),overrides=LiveKitOverrides(peerConnectionFactoryOptions=PeerConnectionFactory.Options().apply{disableNetworkMonitor=true},okHttpClient=bare.newBuilder().connectTimeout(4,java.util.concurrent.TimeUnit.SECONDS).readTimeout(5,java.util.concurrent.TimeUnit.SECONDS).dns(object:okhttp3.Dns { override fun lookup(hostName:String):List<java.net.InetAddress>{
                    check(hostName=="nexa-stage.test")
                    if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("tv2AvdDns") == "true"
                        && android.os.Build.MODEL.contains("sdk_gphone"))
                        return listOf(java.net.InetAddress.getByAddress(byteArrayOf(10,0,2,2)))
                    return bare.dns.lookup(hostName).filter { it.hostAddress=="10.0.2.2" }.also{Log.i("NativeGroup","DNS count="+it.size)}
                }}).eventListener(object:okhttp3.EventListener(){
                    override fun responseHeadersEnd(call:okhttp3.Call,response:okhttp3.Response){
                        Log.i("NativeGroup","handshake "+response.code)
                    }
                    override fun callFailed(call:okhttp3.Call,ioe:java.io.IOException){
                        Log.i("NativeGroup","connection "+ioe.javaClass.simpleName)
                    }
                }).addInterceptor { chain ->
                    Log.i("NativeGroup","request "+chain.request().url.encodedPath.take(18))
                    val response=try{chain.proceed(chain.request())}catch(e:Exception){
                        Log.i("NativeGroup","request failed "+e.javaClass.simpleName+" "+e.stackTrace.take(5).map{it.methodName})
                        throw e
                    }
                    Log.i("NativeGroup","TLS HTTP "+response.code)
                    response
                }.build(),
                audioOptions=AudioOptions(audioHandler=NoAudioHandler(),audioDeviceModule=adm)))
        }
        val audio=AtomicInteger()
        val video=AtomicInteger()
        try {
            listOf(host,guest).forEachIndexed { i,lease ->
                lease.consume { url,token,_ ->
                    runBlocking { withTimeout(15000){rooms[i].connect(url,token,ConnectOptions(singlePeerConnection=false,autoSubscribe=false))} }
                }
                Log.i("NativeGroup","connected "+i)
            }
            runBlocking {
                val pub=rooms[0].localParticipant
                val returnAudio=rooms[1].localParticipant.createAudioTrack()
                check(rooms[1].localParticipant.publishAudioTrack(returnAudio))
                val mic=pub.createAudioTrack()
                val cap=VideoFrameCapturer()
                val cam=pub.createVideoTrack(capturer=cap)
                cam.startCapture()
                check(pub.publishAudioTrack(mic))
                check(pub.publishVideoTrack(cam))
                val viewer=rooms[1]
                val subscribed=mutableSetOf<String>()
                val first=System.nanoTime()
                var a:RemoteAudioTrack?=null
                var v:RemoteVideoTrack?=null
                val sink=VideoSink { frame ->
                    val buf=frame.buffer.toI420()
                    if(buf!=null){
                        if((buf.dataY.get(0).toInt() and 255) in 70..110)video.incrementAndGet()
                        buf.release()
                    }
                }
                val decoded=AtomicInteger()
                val frames=AtomicInteger()
                val samples=AudioTrackSink { data,_,_,_,_,_ ->
                    decoded.incrementAndGet()
                    val b=data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                    b.clear()
                    b.rewind()
                    while(b.remaining()>=2)if(kotlin.math.abs(b.short.toInt())>100){audio.incrementAndGet();break}
                }
                try{
                    withTimeout(20000){
                        while(audio.get()<5||video.get()<5){
                            if(frames.incrementAndGet()%40==0){
                                Log.i("NativeGroup","publications="+subscribed.size+" subscribed="+(a!=null)+"/"+(v!=null)+" generated="+generated+" decoded="+decoded)
                                viewer.getSubscriberRTCStats { report ->
                                    for(stat in report.statsMap.values)if(stat.type=="inbound-rtp")Log.i("NativeGroup","received="+stat.members["packetsReceived"]+" frames="+stat.members["framesDecoded"])
                                }
                                rooms[0].getPublisherRTCStats { report ->
                                    for(stat in report.statsMap.values)if(stat.type=="outbound-rtp")Log.i("NativeGroup","sent="+stat.members["packetsSent"])
                                }
                            }
                            for(remote in viewer.remoteParticipants.values)for(p in remote.trackPublications.values){
                                if(p is io.livekit.android.room.track.RemoteTrackPublication && subscribed.add(p.sid))p.setSubscribed(true)
                                val t=p.track
                                if(t is RemoteAudioTrack && a==null){a=t;t.addSink(samples)}
                                if(t is RemoteVideoTrack && v==null){v=t;t.addRenderer(sink)}
                            }
                            val buf=JavaI420Buffer.allocate(160,120)
                            listOf(buf.dataY,buf.dataU,buf.dataV).forEachIndexed{i,b->
                                while(b.hasRemaining())b.put(if(i==0)90 else 128.toByte())
                                b.rewind()
                            }
                            val frame=VideoFrame(buf,0,System.nanoTime())
                            try{cap.pushVideoFrame(frame)}finally{frame.release()}
                            delay(80)
                        }
                    }
                    Log.i("NativeGroup","decoded ms="+(System.nanoTime()-first)/1000000+" audio="+audio+" video="+video)
                    cut.run()
                    withTimeout(15000){
                        while(viewer.state!=io.livekit.android.room.Room.State.DISCONNECTED)delay(50)
                    }
                    val ac=audio.get()
                    val vc=video.get()
                    delay(500)
                    check(ac==audio.get()&&vc==video.get())
                    Log.i("NativeGroup","remote disconnected and sinks stopped")
                }finally{
                    a?.removeSink(samples);v?.removeRenderer(sink)
                    cam.stopCapture()
                }
            }
        }catch(e:Exception){
            Log.i("NativeGroup","failed "+e.javaClass.simpleName+" cause="+e.cause?.javaClass?.simpleName+" audio="+audio+" video="+video)
            throw AssertionError("Native SFU failed")
        }finally{
            rooms.forEach{it.disconnect();it.release()}
            modules.forEach{it.release()}
        }
    }
}
