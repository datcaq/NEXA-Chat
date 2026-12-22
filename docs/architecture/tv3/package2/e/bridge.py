"""Authenticated SDP over /realtime. No SDP, ICE or credential output."""
from pathlib import Path
import subprocess
exec(Path(__file__).with_name('recovery.py').read_text().split("call=start()")[0])
A.ws.close();B.ws.close()
class Fresh(Side):
    def send(self,name,**fields):
        if name=="call.sync":fields["freshNegotiationV1"]=True
        super().send(name,**fields)
A=Fresh(one,a,left["directAuthorityId"])
B=Fresh(two,b,right["directAuthorityId"])
key=start()
cmdline=['docker','run','--rm','--network',project+'_relay','-i',
    '-v',str(root/'ca.pem')+':/ca.pem:ro','-v',str(Path(__file__).with_name('turn_client.py').resolve())+':/client.py:ro',
    '-v',str(Path(sys.argv[2]).resolve(strict=True))+':/deps:ro','-e','PYTHONPATH=/deps','-e','SSL_CERT_FILE=/ca.pem',
    'python:3.12-slim','python','-u','/client.py','--bridge']
cut="--cut-proxy" in sys.argv
def interrupt():
    assert __debug__ and config["services"]["app"]["environment"]["NEXA_PACKAGE2_ISOLATED"]=="true"
    import re,os,ssl
    if os.getenv("DOCKER_HOST") or not re.fullmatch("nexa-day7-p0serv-[a-f0-9]{12}",project):
        raise RuntimeError("local lab required")
    name=project+"-proxy-1"
    assert subprocess.check_output(["docker","inspect","-f",'{{index .Config.Labels "com.docker.compose.project"}}',name],text=True).strip()==project
    subprocess.run(["docker","restart","-t","0",name],check=True,stdout=subprocess.DEVNULL)
    end=time.monotonic()+6
    for node in (one,two):
        while True:
            try:
                node.tls().close()
                break
            except (ConnectionError,TimeoutError,ssl.SSLEOFError):
                if time.monotonic()>=end:raise
    print("proxy restarted, TLS verified")
previous=None
for attempt in range(2):
    if attempt:
        old=(A,B)
        A=Fresh(two,a,left["directAuthorityId"]);B=Fresh(one,b,right["directAuthorityId"])
        check(A,key,"ACCEPTED")
        if cut:
            for prev,current in zip(old,(A,B)):
                assert prev.scope["connectionGeneration"]!=current.scope["connectionGeneration"]
                prev.lease(key,404)
                prev.ws.close()
            print("old generation denied, current call ACCEPTED")
            # A binding change does not reset the durable per-participant cooldown.
            for side,field in ((A,"caller_lease"),(B,"peer_lease")):
                def age():
                    return float(sql(f"select extract(epoch from clock_timestamp()-{field}) from p2_call_route where call_id='{key}'"))
                elapsed=age()
                print("lease age seconds",field,elapsed)
                assert elapsed>=0
                if elapsed<3 and "--early-check" in sys.argv:
                    side.lease(key,404)
                    print("early fresh renewal denied")
                until=time.monotonic()+6
                while age()<=5:
                    assert time.monotonic()<until
                    time.sleep(.1)
        if previous: A.op("OFFER",key,previous,expected="sync.error")
    leases=[]
    for side in (A,B):
        item=side.node.request("POST","/api/v1/calls/"+key+"/turn-lease",200,side.user,{},
            {"X-Realtime-Connection":side.scope["connectionGeneration"],"X-Direct-Authority":side.scope["authorityId"],"X-Conversation-Id":cid})
        leases.append(item)
    with subprocess.Popen(cmdline,stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True) as proc:
        def give(obj):
            proc.stdin.write(json.dumps(obj)+"\n")
            proc.stdin.flush()
        give(leases)
        for src,dst,kind in ((A,B,"OFFER"),(B,A,"ANSWER")):
            line=proc.stdout.readline()
            assert line.startswith("SDP ")
            sdp=json.loads(line[4:])
            op=str(uuid4())
            if kind=="OFFER":previous=op
            src.send("call.signal",callId=key,operationId=op,kind=kind,mode="VIDEO",sdp=sdp,ice=None)
            src.recv("call.ack")
            frame=dst.receive(kind,key)
            assert frame["sdp"]==sdp
            give(frame["sdp"])
        assert proc.stdout.readline().strip()=="MEDIA"
        if not attempt:
            if cut:
                # Mirror Android renewing just before transport loss.
                for side in (A,B):
                    side.lease(key)
                interrupt()
            else:leave(A);leave(B)
        give("close")
        assert proc.wait(timeout=15)==0
        print("PASS real WSS SDP, relay-only decoded A/V both ways, epoch",attempt+1)
A.op("HANGUP",key);B.receive("HANGUP",key)
A.ws.close();B.ws.close()
