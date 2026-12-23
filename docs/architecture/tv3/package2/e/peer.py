"""Real SDK participants with leases on stdin only. Linux livekit 1.0.20."""
import asyncio,gc,json,sys
from livekit import rtc

async def exercise():
    leases=json.loads(sys.stdin.readline())
    rooms=[rtc.Room() for _ in leases]
    a,b=rooms[:2]
    audio=[0]*len(rooms)
    video=[0]*len(rooms)
    sent=0
    tasks=[]
    cutoff=asyncio.Event()
    async def read(track,index):
        is_audio=track.kind==rtc.TrackKind.KIND_AUDIO
        stream=rtc.AudioStream(track) if is_audio else rtc.VideoStream(track)
        try:
            async for event in stream:
                if is_audio:audio[index]+=1
                else:
                    assert event.frame.width>0 and event.frame.height>0
                    video[index]+=1
        finally:
            await stream.aclose()
    for i,r in enumerate(rooms[1:],1):
        @r.on("track_subscribed")
        def subscribe(track,publication,participant,index=i):
            tasks.append(asyncio.create_task(read(track,index)))
    @b.on("disconnected")
    def removed(*args):
        cutoff.set()
    for room,lease in zip(rooms,leases,strict=True):
        await room.connect(lease["url"],lease["token"])
    source=rtc.AudioSource(48000,1)
    track=rtc.LocalAudioTrack.create_audio_track("test",source)
    await a.local_participant.publish_track(track)
    visual="--video" in sys.argv
    if visual:
        camera=rtc.VideoSource(160,120)
        cam=rtc.LocalVideoTrack.create_video_track("camera",camera)
        await a.local_participant.publish_track(cam)
    async def pump():
        nonlocal sent
        while True:
            await source.capture_frame(rtc.AudioFrame(bytearray(b"\x00\x04\x00\xfc"*240),48000,1,480))
            sent+=1
            if visual and sent%5==0:
                buf=bytearray([sent%220+16])*(160*120)+bytearray([128])*(160*60)
                camera.capture_frame(rtc.VideoFrame(160,120,rtc.VideoBufferType.I420,buf))
    task=asyncio.create_task(pump())
    while min(audio[1:])<30 or visual and min(video[1:])<5:await asyncio.sleep(.05)
    print("READY",flush=True)
    if "--outage" in sys.argv:
        assert (await asyncio.to_thread(sys.stdin.readline)).strip()=="STOP"
    else:
        await cutoff.wait()
        await asyncio.sleep(.4)
        before,frames,count=audio.copy(),video.copy(),sent
        await asyncio.sleep(1)
        assert audio[1]==before[1] and video[1]==frames[1] and sent>count+40 and a.isconnected()
        if len(rooms)>2:
            assert audio[2]>before[2]+20 and (not visual or video[2]>frames[2])
        print("CUTOFF",audio[1],sent-count,"video",video[1],"remaining",audio[2:],video[2:],flush=True)
    task.cancel()
    if "--outage" not in sys.argv:
        while any(r.isconnected() for r in rooms):await asyncio.sleep(.05)
    for reader in tasks:reader.cancel()
    await asyncio.gather(task,*tasks,return_exceptions=True)
    # livekit 1.0.20 Room.disconnect returns before unsubscribing on remote close.
    # Drain the SDK listener before detaching only this room's own queue.
    from livekit.rtc._ffi_client import FfiClient
    for room in rooms:
        if room.isconnected():
            await room.disconnect()
        else:
            if not room._task.done():room._task.cancel()
            try:await room._task
            except asyncio.CancelledError:pass
            FfiClient.instance.queue.unsubscribe(room._ffi_queue)
    assert not any(q is room._ffi_queue for q,_ in FfiClient.instance.queue._subscribers for room in rooms)
    await source.aclose()
    if visual:await camera.aclose()
    print("ROOM_CLOSED",flush=True)

async def main():
    try:
        await asyncio.wait_for(exercise(),50)
    finally:
        # Remote removal sets isconnected=False before Room.disconnect().
        # Release the SDK's reference cycles and FFI subscriptions on the live loop.
        await asyncio.sleep(0)
        gc.collect()
        await asyncio.sleep(.25)
        gc.collect()
asyncio.run(main())
