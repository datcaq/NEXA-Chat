"""Run with Docker, OpenSSL and an isolated directory of aiortc 1.14.0 dependencies."""
import asyncio,base64,hmac,secrets,subprocess,sys,tempfile,time
from pathlib import Path

async def check():
    from aioice import Connection,TransportPolicy
    import ssl
    ctx=ssl.create_default_context(cafile="/lab/ca.pem")
    for attempt in range(60):
        try:
            _,writer=await asyncio.open_connection("relay",5349,ssl=ctx)
            writer.close()
            break
        except ssl.SSLCertVerificationError as error:
            if error.verify_code!=9 or attempt==59: raise
            await asyncio.sleep(0.25)
        except ConnectionRefusedError:
            if attempt==59: raise
            await asyncio.sleep(0.2)
    secret=Path("/lab/key").read_bytes()
    def client(side,relay,expired=False):
        name=str(int(time.time())+(-600 if expired else 90))+":"+secrets.token_hex(12)
        password=base64.b64encode(hmac.digest(secret,name.encode(),"sha1")).decode()
        opts=dict(turn_server=("relay",5349),turn_ssl=ctx,turn_transport="tcp",
                  turn_username=name,turn_password=password,transport_policy=TransportPolicy.RELAY)
        return Connection(ice_controlling=side,use_ipv6=False,**(opts if relay else {}))
    import logging
    logging.basicConfig(level=logging.WARNING)
    from aiortc import (RTCPeerConnection, RTCConfiguration, RTCBundlePolicy, RTCIceServer,
                        AudioStreamTrack, VideoStreamTrack, RTCSessionDescription)
    async def media(relayed):
        def new():
            username=str(int(time.time())+90)+":"+secrets.token_hex(10)
            password=base64.b64encode(hmac.digest(secret,username.encode(),"sha1")).decode()
            servers=[RTCIceServer("turns:relay:5349?transport=tcp", username,password)] if relayed else []
            pc=RTCPeerConnection(RTCConfiguration(iceServers=servers,bundlePolicy=RTCBundlePolicy.MAX_BUNDLE))
            pc.addTrack(AudioStreamTrack())
            pc.addTrack(VideoStreamTrack())
            return pc
        left,right=new(),new()
        async def signal(sender,recipient,desc):
            await sender.setLocalDescription(desc)
            lines=sender.localDescription.sdp.splitlines()
            if relayed:
                lines=[l for l in lines if not l.startswith("a=candidate:") or " typ relay " in l]
                assert any(" typ relay " in l for l in lines)
            await recipient.setRemoteDescription(RTCSessionDescription(sdp="\r\n".join(lines)+"\r\n",type=desc.type))
        async def decode(track):
            first=await track.recv()
            second=await track.recv()
            print('decode',track.kind,file=sys.stderr)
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
                await asyncio.wait_for(asyncio.gather(*(decode(t) for t in received)),30)
            finally:
                print("peer status",relayed,left.connectionState,right.connectionState,file=sys.stderr)
            assert left.connectionState==right.connectionState=="connected"
            if relayed:
                for pc in (left,right):
                    ice=pc.getTransceivers()[0].sender.transport.transport._connection
                    assert ice._nominated and all(pair.local_candidate.type==pair.remote_candidate.type=="relay" for pair in ice._nominated.values())
        finally:
            for pc in (left,right):
                for endpoint in [*pc.getSenders(),*pc.getReceivers()]:
                    if endpoint.track is not None: endpoint.track.stop()
            await asyncio.gather(left.close(),right.close())
        assert left.connectionState==right.connectionState=="closed"
        assert all(t.readyState=="ended" for t in received)
        print("PASS WebRTC", "TLS relay" if relayed else "host","audio and video both directions, clients closed")
    await media(False)
    await media(True)
    old=client(True,True,True)
    try:
        await old.gather_candidates()
        assert not old.local_candidates
        print("Expired lease produced no candidates")
    finally: await old.close()

def run(*cmd):
    return subprocess.run(cmd,check=True,timeout=110,stdout=subprocess.PIPE).stdout.decode().strip()

def lab(libs):
    network="nexa-ice-"+secrets.token_hex(6)
    with tempfile.TemporaryDirectory() as directory:
        root=Path(directory)
        secret=secrets.token_hex(32)
        (root/"key").write_text(secret)
        (root/"client.py").write_bytes(Path(__file__).read_bytes())
        (root/"openssl.cnf").write_text("[req]\ndistinguished_name=dn\n[dn]\n")
        run("openssl","req","-config",str(root/"openssl.cnf"),"-x509","-newkey","rsa:2048","-nodes","-days","1","-subj","/CN=relay",
            "-addext","subjectAltName=DNS:relay","-keyout",str(root/"tls.key"),"-out",str(root/"ca.pem"))
        (root/"turn.conf").write_text("realm=relay\nuse-auth-secret\nstatic-auth-secret="+secret+
            "\ncert=/lab/ca.pem\npkey=/lab/tls.key\nno-cli\nno-multicast-peers\nno-dtls\nno-tcp-relay\nmin-port=49500\nmax-port=49520\nuser-quota=2\ntotal-quota=6\nlog-file=stdout\n")
        run("docker","network","create","--internal",network)
        container=None
        mount=str(root)+":/lab:ro"
        try:
            container=run("docker","run","-d","--network",network,"--network-alias","relay","-v",mount,
                          "coturn/coturn:4.6.3","-c","/lab/turn.conf")
            print(run("docker","run","--rm","--cpus","2","--network",network,"-v",mount,"-v",str(libs)+":/deps:ro",
                "-e","SSL_CERT_FILE=/lab/ca.pem","-e","PYTHONPATH=/deps","python:3.12-slim","python","-B","/lab/client.py"))
        finally:
            if container:run("docker","rm","-f",container)
            run("docker","network","rm",network)

if __name__=="__main__":
    if Path(__file__).as_posix()=="/lab/client.py": asyncio.run(asyncio.wait_for(check(),75))
    else:lab(Path(sys.argv[1]).resolve(strict=True))
