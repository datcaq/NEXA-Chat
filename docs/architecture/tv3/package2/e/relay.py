"""Loopback-only Package 2 relay. Never print frames, SDP, ICE, leases or bearer values."""
from pathlib import Path
import websocket,time,json,base64,hashlib,hmac
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("first=row(legacy)")[0])
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_CALLS_ENABLED"]=="true"
vectors=[]
class Side:
    def __init__(self,node,user,grant):
        self.node,self.user=node,user
        self.ws=websocket.create_connection("wss://"+node.origin.netloc+"/realtime",socket=node.tls(),
            timeout=10,subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+user})
        assert self.ws.getsubprotocol()=="nexa.premium.v1"
        gen=node.frame(self.ws,"connection.ready")["connectionGeneration"]
        sid=node.request("POST","/realtime/subscriptions",201,user,{"conversationId":cid},
               {"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})["subscriptionId"]
        self.scope=dict(conversationId=cid,authorityId=grant,connectionGeneration=gen,subscriptionId=sid)
        self.send("call.sync")
        self.recv("call.ready")
    def send(self,name,**data):
        frame=dict(self.scope,type=name,**data)
        vectors.append(frame)
        self.ws.send(json.dumps(frame))
    def recv(self,name):
        value=json.loads(self.ws.recv())
        assert value["type"]==name,(name,value["type"],value.get("payload",{}).get("code"))
        if name.startswith("call."): vectors.append(value)
        return value
    def op(self,kind,call,op=None,expected="call.ack"):
        self.send("call.signal",callId=call,operationId=op or str(uuid4()),kind=kind,mode="VIDEO",
            sdp="v=0" if kind in ("OFFER","ANSWER") else None,
            ice=dict(mid="audio",index=0,sdp="candidate:1") if kind=="ICE" else None)
        return self.recv(expected)
    def receive(self,kind,call):
        f=self.recv("call.signal")
        assert all(f[k]==v for k,v in self.scope.items())
        assert f["kind"]==kind and f["callId"]==call
        return f
    def lease(self,call,code=200,user=None):
        r=self.node.request("POST","/api/v1/calls/"+call+"/turn-lease",code,user or self.user,{},
           {"X-Realtime-Connection":self.scope["connectionGeneration"],"X-Direct-Authority":self.scope["authorityId"],"X-Conversation-Id":cid})
        if code==200:
            assert 0<r["expires"]-r["issued"]<=90000 and r["turns"].startswith("turns:")
            assert int(r["username"].split(":")[0])*1000==r["expires"]
            assert hmac.compare_digest(base64.b64decode(r["password"]),hmac.digest((root/"turn-key").read_bytes(),r["username"].encode(),"sha1"))
            print("LEASE",self.node.origin.port,r["issued"],r["expires"])
            return r["username"]
A=Side(one,a,left["directAuthorityId"])
B=Side(two,b,right["directAuthorityId"])
for x,y in [(A,B),(B,A)]:
    call=str(uuid4())
    op=str(uuid4())
    ack=x.op("INVITE",call,op)
    assert x.op("INVITE",call,op)==ack
    y.receive("INVITE",call)
    x.op("INVITE",str(uuid4()),expected="call.busy")
    y.op("ACCEPT",call)
    x.receive("ACCEPT",call)
    start=x.lease(call)
    y.lease(call)
    x.lease(call,404,c)
    for i,(u,v,k) in enumerate([(x,y,"OFFER"),(y,x,"ANSWER"),(x,y,"ICE"),(y,x,"ICE")],3):
        u.op(k,call)
        f=v.receive(k,call)
        assert f["revision"]==i
        if k=="ICE":assert f["ice"]["sdp"]=="candidate:1"
        else:assert f["sdp"]=="v=0"
    print("PASS cross-node",x.node.origin.port,"INVITE retry busy ACCEPT OFFER ANSWER ICE and both leases")
    x.op("HANGUP",call)
    y.receive("HANGUP",call)
    y.lease(call,404)
    x.op("ICE",call,expected="sync.error")
    y.send("call.history")
    assert y.recv("call.history")["items"][0]["state"]=="ENDED"
    print("PASS hangup, terminal ICE and lease denial, current history")
for k in ("REJECT","CANCEL"):
    call=str(uuid4())
    A.op("INVITE",call)
    B.receive("INVITE",call)
    u,v=(B,A) if k=="REJECT" else (A,B)
    u.op(k,call)
    v.receive(k,call)
    print("PASS",k)
call=str(uuid4())
A.op("INVITE",call)
B.receive("INVITE",call)
time.sleep(31)
B.send("call.history")
missed=B.recv("call.history")["items"][0]
assert missed["callId"]==call and missed["state"]=="MISSED"
print("PASS 30s ring timeout and recipient missed history")
def connect():
    key=str(uuid4())
    A.op("INVITE",key)
    B.receive("INVITE",key)
    B.op("ACCEPT",key)
    A.receive("ACCEPT",key)
    return key

from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
def race(key,leftKind,rightKind):
    barrier=Barrier(2)
    def worker(side,kind):
        barrier.wait(timeout=5)
        side.send("call.signal",callId=key,operationId=str(uuid4()),kind=kind,mode="VIDEO",sdp=None,ice=None)
        for _ in range(3):
            reply=json.loads(side.ws.recv())
            if reply["type"]!="call.signal":return reply["type"]
    with ThreadPoolExecutor(2) as workers:
        first=workers.submit(worker,A,leftKind)
        second=workers.submit(worker,B,rightKind)
        assert sorted([first.result(),second.result()])==["call.ack","sync.error"]
    state=sql(f"select state from p2_call where id='{key}'")
    assert state in ({"CANCELLED","ACCEPTED"} if leftKind=="CANCEL" else {"ENDED"})
    print("PASS concurrent",leftKind,rightKind,state)
    return state
key=connect()
race(key,"HANGUP","HANGUP")
A.ws.close();B.ws.close()
A=Side(one,a,left["directAuthorityId"])
B=Side(two,b,right["directAuthorityId"])
key=str(uuid4())
A.op("INVITE",key); B.receive("INVITE",key)
race(key,"CANCEL","ACCEPT")
old=A.scope
A.ws.close();B.ws.close()
A=Side(one,a,left["directAuthorityId"])
B=Side(two,b,right["directAuthorityId"])
A.ws.send(json.dumps(dict(old,type="call.history")))
A.recv("sync.error")
key=connect()
before=A.lease(key)
B.lease(key)
def witness():
    # Only predicates and clocks, never session identifiers, grants or credentials.
    fact=sql(f"""select json_build_object('db',clock_timestamp(),'tx',transaction_timestamp(),
      'state',c.state,'revision',c.revision,'route_xmin',r.xmin::text,
      'caller_current',h.generation='{A.scope["connectionGeneration"]}' and h.subscription='{A.scope["subscriptionId"]}',
      'session',s.revoked_at is null and s.absolute_expires_at>clock_timestamp(),
      'period',h.lineage=r.caller_grant and h.visibility=r.caller_rev,
      'previous',caller_lease,'renewable',caller_lease<clock_timestamp()-interval '5 seconds')
      from p2_call_route r join p2_call c on c.id=r.call_id
      join p2_call_channel h on h.actor=r.caller and h.room=c.room
      join nexa_auth_candidate.sessions s on s.id=r.caller_sid
      where r.call_id='{key}'""")
    print("WITNESS",one.origin.port, time.time_ns(),fact)
A.lease(key,404)
witness()
time.sleep(6)
try:
    assert A.lease(key)!=before
finally:
    witness()
previous=B
B=Side(two,b,right["directAuthorityId"])
assert previous.scope["connectionGeneration"]!=B.scope["connectionGeneration"]
A.lease(key,404)
A.op("ICE",key,expected="sync.error")
assert sql(f"select state from p2_call where id='{key}'")=="FAILED"
print("PASS renewal, lease throttle, reconnect, stale generation and retired session binding")
key=connect()
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[1]["refreshToken"]})
B.lease(key,401)
A.lease(key,404)
A.op("OFFER",key,expected="sync.error")
print("PASS revoked peer denies both leases and fresh signaling")
A.ws.close()
B.ws.close()

if "--vectors" in sys.argv:
    import jsonschema
    schema=json.loads(Path(__file__).with_name("signaling.schema.json").read_text())
    validator=jsonschema.Draft202012Validator(schema,format_checker=jsonschema.FormatChecker())
    for frame in vectors:
        validator.validate(frame)
    assert all("password" not in str(v) and "Bearer " not in str(v) for v in vectors)
    (root/"call-vectors.json").write_text(json.dumps(vectors,indent=2))
    print("PASS verified signaling vectors",len(vectors))
