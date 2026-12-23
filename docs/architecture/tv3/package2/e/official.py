"""Two-node disposable acceptance. Never record JWTs, actual SDP/ICE or TURN credentials."""
from pathlib import Path
import jsonschema
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier

assert __debug__
exec(Path(__file__).with_name("relay.py").read_text().split("for x,y in [(A,B)")[0])
exec(src[src.index('groups="/api/v1/groups"'):src.index('\njoin()')])
join()
registry=json.loads(Path(__file__).parents[1].joinpath("registry.json").read_text())
for node in (legacy,one,two):
    assert node.request("GET",caps,200,a)["capabilities"]==registry["discovered"][node.origin.netloc]
for node in ("app","replica"):
    env=config["services"][node]["environment"]
    assert env["NEXA_PACKAGE2_ISOLATED"]=="true"
    assert all(env[key]=="true" for key in registry["isolatedOptIn"]["modules"].values())
print("PASS capability registry, isolated module configuration")
evidence = []
me = "/api/v1/users/me"
for name in ("First Peer", "Current Peer"):
    old = one.request("GET", me, 200, b)
    one.request("PATCH", me, 200, b, dict(displayName=name, expectedVersion=old["version"]))
    event = json.loads(A.ws.recv())
    assert event["kind"]=="SUMMARY_CHANGED" and event["payload"]=={}
    assert event["conversationId"]==cid and event["lineage"]==left["directAuthorityId"]
    assert name not in json.dumps(event)
    friends = two.request("GET", CONTACTS+"/friends", 200, a)
    assert next(x for x in friends if x["id"] == ids[1])["displayName"] == name
    assert two.request("GET", DIRECT+"/"+cid, 200, a)["title"] == name
    assert two.request("GET", DIRECT+"?type=DIRECT", 200, a)["items"][0]["title"] == name
    item = next(x for x in two.request("GET", inbox, 200, a)["items"] if x["conversationId"] == cid)
    assert item["title"] == name and item["avatarRef"] is None
print("PASS two profile revisions across Contacts, Inbox and DIRECT detail/list")
path = room+"/calls"
def scope(node, user):
    row = group(node, user)
    return {"X-Membership-Period":row["membershipPeriod"],"X-Visibility-Revision":str(row["visibilityRevision"])}
ha,hb = scope(one,a),scope(two,b)
def change(node,user,h,action,call=None,status=200,op=None):
    body = dict(operationId=op or str(uuid4()),callId=call,action=action,mode="VOICE")
    v = node.request("POST",path,status,user,body,h)
    evidence.append(dict(method="POST",headers=h,request=body,status=status,response=v if not isinstance(v,bytes) else None))
    return v
def current(node,user,h,status=200):
    v = node.request("GET",path,status,user,headers=h)
    evidence.append(dict(method="GET",headers=h,status=status,response=v if not isinstance(v,bytes) else None))
    return v
def history(side,call,expected):
    side.send("call.history")
    item = next(x for x in side.recv("call.history")["items"] if x["callId"]==call)
    assert item["state"]==expected and item["ended"] is not None
    return item
def terminal(action,expected):
    key = str(uuid4())
    A.op("INVITE",key)
    B.receive("INVITE",key)
    if action:
        u,v = (A,B) if action=="CANCEL" else (B,A)
        op = str(uuid4())
        ack = u.op(action,key,op)
        assert u.op(action,key,op)==ack
        v.receive(action,key)
    else:
        time.sleep(31)
    assert history(A,key,expected)==history(B,key,expected)
    if not action:
        B.op("ACCEPT",key,expected="sync.error")
        history(B,key,expected)
    print("PASS terminal",expected)
terminal("CANCEL","CANCELLED")
terminal("REJECT","REJECTED")
terminal(None,"MISSED")
barrier=Barrier(2)
def invite(side):
    key=str(uuid4())
    barrier.wait(timeout=5)
    side.send("call.signal",callId=key,operationId=str(uuid4()),kind="INVITE",mode="VIDEO",sdp=None,ice=None)
    for _ in range(2):
        f=json.loads(side.ws.recv())
        vectors.append(f)
        if f["type"]=="call.signal":
            assert f["kind"]=="INVITE"
            continue
        assert f["callId"]==key
        return (f["type"],key)
with ThreadPoolExecutor(2) as pool:
    result=list(pool.map(invite,(A,B)))
assert sorted(v[0] for v in result)==["call.ack","call.busy"]
i=next(i for i,v in enumerate(result) if v[0]=="call.ack")
winner=(A,B)[i]
key=result[i][1]
winner.op("CANCEL",key)
print("PASS concurrent invitations, one winner")
op=str(uuid4())
first=change(one,a,ha,"INVITE",op=op)
call=first["callId"]
assert change(two,a,ha,"INVITE",op=op)==first
assert current(two,b,hb)==dict(first,mode="VOICE")
# A occupies a GROUP room. B's new DIRECT attempt must not terminate the GROUP.
A.ws.close()
B.ws.close()
A=Side(one,a,left["directAuthorityId"])
B=Side(two,b,right["directAuthorityId"])
key,operation=str(uuid4()),str(uuid4())
busy=B.op("INVITE",key,operation,"call.busy")
assert B.op("INVITE",key,operation,"call.busy")==busy
assert sql(f"select count(*) from p2_call where id='{key}'")=="0"
assert current(one,b,hb)["state"]=="RINGING"
A.ws.close()
B.ws.close()
print("PASS busy recipient in GROUP, duplicate DIRECT refusal without side effects")
current(two,c,hb,404)
current(two,b,dict(hb,**{"X-Membership-Period":str(uuid4())}),404)
two.request("POST",path+"/"+call+"/admission",404,b,headers=hb)
change(two,b,hb,"INVITE",status=409)
assert change(two,b,hb,"JOIN",call)["state"]=="ACCEPTED"
assert current(one,a,ha)["state"]=="ACCEPTED"
assert change(two,b,hb,"LEAVE",call)["state"]=="ACCEPTED"
current(two,b,hb,404)
assert change(one,a,ha,"HANGUP",call)["state"]=="ENDED"
current(two,a,ha,404)
print("PASS GROUP duplicate, invitation, outsider, stale period, join, leave and host hangup")
call=change(one,a,ha,"INVITE")["callId"]
one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers={"X-Membership-Period":ha["X-Membership-Period"]})
current(two,b,hb,404)
change(two,b,hb,"JOIN",call,404)
print("PASS disband retires invitation")
schema=json.loads(Path(__file__).with_name("signaling.schema.json").read_text())
for frame in vectors:
    if frame["type"].startswith("call."): jsonschema.validate(frame,schema)
result={"group":evidence,"direct":[v for v in vectors if v["type"].startswith("call.")]}
assert all(k not in json.dumps(result) for k in ("Bearer ","password","credential","accessToken"))
(root/"official-vectors.json").write_text(json.dumps(result,indent=2))
print("PASS isolated contract vectors")
