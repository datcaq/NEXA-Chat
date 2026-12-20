"""Run with Docker, OpenSSL and an isolated directory of aioice 0.10.1 dependencies."""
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
    for relay in (False,True):
        a,b=client(True,relay),client(False,relay)
        try:
            await asyncio.gather(a.gather_candidates(),b.gather_candidates())
            for src,dst in ((a,b),(b,a)):
                assert src.local_candidates and all(x.type==("relay" if relay else "host") for x in src.local_candidates)
                dst.remote_username=src.local_username
                dst.remote_password=src.local_password
                for candidate in src.local_candidates: await dst.add_remote_candidate(candidate)
                await dst.add_remote_candidate(None)
            await asyncio.gather(a.connect(),b.connect())
            for src,dst in ((a,b),(b,a)):
                data=secrets.token_bytes(128)
                await src.send(data)
                assert await dst.recv()==data
            print("PASS","TURN TLS relay-only" if relay else "host ICE","two local peers, 128 bytes each direction",flush=True)
        finally:
            await asyncio.gather(a.close(),b.close())
    old=client(True,True,True)
    try:
        await old.gather_candidates()
        assert not old.local_candidates
        print("Expired lease produced no candidates")
    finally: await old.close()

def run(*cmd):
    return subprocess.run(cmd,check=True,timeout=90,stdout=subprocess.PIPE).stdout.decode().strip()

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
            print(run("docker","run","--rm","--network",network,"-v",mount,"-v",str(libs)+":/deps:ro",
                "-e","SSL_CERT_FILE=/lab/ca.pem","-e","PYTHONPATH=/deps","python:3.12-alpine","python","-B","/lab/client.py"))
        finally:
            if container:run("docker","rm","-f",container)
            run("docker","network","rm",network)

if __name__=="__main__":
    if Path(__file__).as_posix()=="/lab/client.py": asyncio.run(asyncio.wait_for(check(),45))
    else:lab(Path(sys.argv[1]).resolve(strict=True))
