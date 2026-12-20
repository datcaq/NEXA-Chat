"""Two real SDK participants. Only opaque leases arrive over stdin."""
import asyncio,json,sys
from livekit import rtc

async def exercise():
    a,b=rtc.Room(),rtc.Room()
    received=sent=0
    tasks=[]
    cutoff=asyncio.Event()
    async def read(track):
        nonlocal received
        stream=rtc.AudioStream(track)
        try:
            async for _ in stream:received+=1
        finally:
            await stream.aclose()
    @b.on("track_subscribed")
    def subscribe(track,publication,participant):
        tasks.append(asyncio.create_task(read(track)))
    @b.on("disconnected")
    def removed(*args):
        cutoff.set()
    for room,lease in zip((a,b),json.loads(sys.stdin.readline()),strict=True):
        await room.connect(lease["url"],lease["token"])
    source=rtc.AudioSource(48000,1)
    track=rtc.LocalAudioTrack.create_audio_track("test",source)
    await a.local_participant.publish_track(track)
    async def pump():
        nonlocal sent
        while True:
            await source.capture_frame(rtc.AudioFrame(bytearray(b"\x00\x04\x00\xfc"*240),48000,1,480))
            sent+=1
    task=asyncio.create_task(pump())
    while received<30:await asyncio.sleep(.05)
    print("READY",flush=True)
    await cutoff.wait()
    await asyncio.sleep(.4)
    before,count=received,sent
    await asyncio.sleep(1)
    assert received==before and sent>count+40 and a.isconnected()
    print("CUTOFF",received,sent-count,flush=True)
    task.cancel()
    while a.isconnected():await asyncio.sleep(.05)
    await asyncio.gather(a.disconnect(),b.disconnect())
    await source.aclose()
    for reader in tasks:reader.cancel()
    await asyncio.gather(task,*tasks,return_exceptions=True)
    print("ROOM_CLOSED",flush=True)

asyncio.run(asyncio.wait_for(exercise(),45))
