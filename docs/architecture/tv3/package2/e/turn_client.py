"""Linux probe side. No shared secrets mounted. Lease material arrives over stdin."""
import asyncio,json,ssl,sys,time
from aioice import Connection,TransportPolicy,stun
from aiortc import (RTCPeerConnection, RTCConfiguration, RTCBundlePolicy, RTCIceServer,
                    AudioStreamTrack, VideoStreamTrack, RTCSessionDescription)

async def check():
    leases=json.loads(sys.stdin.readline())
    host="nexa-stage.test"
    ctx=ssl.create_default_context(cafile="/ca.pem")
    _,writer=await asyncio.open_connection(host,5349,ssl=ctx)
    writer.close()
    import socket
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as sock:
        sock.settimeout(5)
        query=stun.Message(stun.Method.BINDING,stun.Class.REQUEST)
        sock.sendto(bytes(query),(host,3478))
        result=stun.parse_message(sock.recv(2048))
        assert result.transaction_id==query.transaction_id and "XOR-MAPPED-ADDRESS" in result.attributes
        if "--bridge" not in sys.argv:print("PASS STUN UDP and authenticated TLS channel")
    def client():
        item=leases[0]
        return Connection(ice_controlling=True,use_ipv6=False,turn_server=(host,5349),turn_ssl=ctx,
            turn_transport="tcp",turn_username=item["username"],turn_password=item["password"],
            transport_policy=TransportPolicy.RELAY)
    bridge="--bridge" in sys.argv
    if not bridge:
        pool=[client() for _ in range(3)]
        try:
            for c in pool:await c.gather_candidates()
            assert [len(c.local_candidates) for c in pool]==[1,1,0]
            print("PASS two allocations, third denied")
        finally:await asyncio.gather(*(c.close() for c in pool))
    async def media(relayed):
        source=iter(leases)
        def new():
            item=next(source)
            servers=[RTCIceServer("turns:nexa-stage.test:5349?transport=tcp",item["username"],item["password"])]
            pc=RTCPeerConnection(RTCConfiguration(iceServers=servers,bundlePolicy=RTCBundlePolicy.MAX_BUNDLE))
            pc.addTrack(AudioStreamTrack())
            pc.addTrack(VideoStreamTrack())
            if relayed:
                # Remote SDP filtering alone leaves host sockets in aioice's local
                # checklist. Gather TURN transports only for this peer instance.
                ice=pc.getTransceivers()[0].sender.transport.transport._connection
                assert ice.turn_server and not ice.local_candidates
                gather=ice.get_component_candidates
                async def relay_candidates(component,addresses,timeout=5):
                    candidates=await gather(component=component,addresses=[],timeout=timeout)
                    assert candidates and all(c.type=="relay" for c in candidates)
                    return candidates
                ice.get_component_candidates=relay_candidates
            return pc
        left,right=new(),new()
        async def signal(sender,recipient,desc):
            await sender.setLocalDescription(desc)
            lines=sender.localDescription.sdp.splitlines()
            if relayed:
                lines=[l for l in lines if not l.startswith("a=candidate:") or " typ relay " in l]
                assert any(" typ relay " in l for l in lines)
            if bridge:
                print("SDP "+json.dumps("\r\n".join(lines)+"\r\n"),flush=True)
                lines=json.loads(sys.stdin.readline()).splitlines()
            await recipient.setRemoteDescription(RTCSessionDescription(sdp="\r\n".join(lines)+"\r\n",type=desc.type))
        async def decode(index,track):
            first=await track.recv()
            second=await track.recv()
            print('decoded',index,track.kind,'frames',2,'samples' if track.kind=='audio' else 'pixels',
                  first.samples+second.samples if track.kind=='audio' else first.width*first.height,file=sys.stderr)
            assert second.pts>first.pts
            if track.kind=="audio": assert first.samples>0
            else: assert first.width>0 and first.height>0
        try:
            print("starting",relayed,file=sys.stderr)
            await signal(left,right,await left.createOffer())
            await signal(right,left,await right.createAnswer())
            received=[r.track for pc in (left,right) for r in pc.getReceivers()]
            assert sorted(t.kind for t in received)==["audio","audio","video","video"]
            try:
                await asyncio.wait_for(asyncio.gather(*(decode(i,t) for i,t in enumerate(received))),30)
            finally:
                print("peer status",relayed,left.connectionState,right.connectionState,file=sys.stderr)
            assert left.connectionState==right.connectionState=="connected"
            if relayed:
                for pc in (left,right):
                    dtls=pc.getTransceivers()[0].sender.transport
                    assert dtls.state=="connected"
                    ice=dtls.transport._connection
                    assert ice._nominated and all(pair.local_candidate.type==pair.remote_candidate.type=="relay" for pair in ice._nominated.values())
                    print("DTLS connected, selected relay/relay",file=sys.stderr)
            if bridge:
                print("MEDIA",flush=True)
                assert json.loads(await asyncio.to_thread(sys.stdin.readline))=="close"
                return
            print("PASS selected relay/relay both directions",flush=True)
            remaining=max(x["expires"]/1000 for x in leases)-time.time()
            assert 0<remaining<100
            await asyncio.sleep(remaining+12)
            delta=time.time()-max(x["expires"]/1000 for x in leases)
            assert delta>0
            print("New allocation at expiry delta, seconds",delta)
            expired=client()
            try:
                await expired.gather_candidates()
                assert not expired.local_candidates
                _,tls=await asyncio.open_connection(host,5349,ssl=ctx)
                tls.close()
                print("PASS no new allocation after lease expiration; listener healthy")
            finally:await expired.close()
            async def count():
                return sum(s.packetsReceived for s in (await left.getStats()).values() if s.type=="inbound-rtp")
            n=await count()
            await asyncio.sleep(1)
            print("Post-expiry existing connection inbound RTP delta",await count()-n)
        finally:
            for pc in (left,right):
                for endpoint in [*pc.getSenders(),*pc.getReceivers()]:
                    if endpoint.track is not None:endpoint.track.stop()
            await asyncio.gather(left.close(),right.close())
        assert left.connectionState==right.connectionState=="closed"
        print("PASS peers closed",file=sys.stderr if bridge else sys.stdout)
    await media(True)

asyncio.run(asyncio.wait_for(check(),155))
