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
previous=None
for attempt in range(2):
    if attempt:
        A=Fresh(two,a,left["directAuthorityId"]);B=Fresh(one,b,right["directAuthorityId"])
        check(A,key,"ACCEPTED")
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
            leave(A);leave(B)
        give("close")
        assert proc.wait(timeout=15)==0
        print("PASS real WSS SDP, relay-only decoded A/V both ways, epoch",attempt+1)
A.op("HANGUP",key);B.receive("HANGUP",key)
A.ws.close();B.ws.close()
