"""Addressed GROUP QR. Run on disposable package2 only. --restart cycles replica only."""
from pathlib import Path
from threading import Barrier
assert __debug__
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
import sys
if "--after-block" in sys.argv:
    exec(src.split('caps="/api/v1/capabilities"')[0])
    assert not config["services"]["db"].get("ports")
    pending=sql(f"""select q.opaque from p2_group_qr q join group_invitations i on i.id=q.invitation_id
      where i.inviter_user_id='{ids[0]}' and i.invitee_user_id='{ids[1]}' and i.status='PENDING'
      and not q.retired and q.issued_at+interval '300 seconds'>clock_timestamp()
      order by q.issued_at desc limit 1""")
    assert pending
    for node,action in [(one,"preview"),(two,"confirm")]:
        node.request("POST","/api/v1/group-invitations/qr/"+action,404,b,{"opaque":pending})
    assert sql(f"""select count(*) from p2_group_qr q join group_invitations i on i.id=q.invitation_id
      where q.opaque='{pending}' and i.status='PENDING' and not q.retired
      and q.issued_at+interval '300 seconds'>clock_timestamp()""")=="1"
    print("PASS live pending QR denied after relationship block")
    sys.exit(0)
exec(src.split("first=row(legacy)")[0])
assert not config["services"]["db"].get("ports")
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_GROUP_QR_ENABLED"]=="true"
registry=json.loads(Path(__file__).parents[1].joinpath("registry.json").read_text())
for node in (legacy,one,two):
    assert node.request("GET",caps,200,a)["capabilities"]==registry["discovered"][node.origin.netloc]
for flag in ("NEXA_PACKAGE2_GROUP_QR_ENABLED","NEXA_PACKAGE2_AVATARS_ENABLED"):
    for service in ("app","replica"):
        assert config["services"][service]["environment"][flag]=="true"
    assert flag not in config["services"]["legacy"]["environment"]
assert sql("select count(*) from package2_history where version like '%519' and success")=="1"
print("PASS discovery unchanged, isolated runtime flags and migration 519")
setup=src[src.index('groups="/api/v1/groups"'):src.index('\njoin()')]
scan="/api/v1/group-invitations/qr/"
def issue():
    return {"operationId":str(uuid4())}

def prepare():
    global h,admin,inv
    exec(setup,globals())
    h={"X-Membership-Period":group(one,a)["membershipPeriod"]}
    inv=one.request("POST",room+"/invitations",200,a,{"inviteeUserIds":[ids[1]]})[0]["id"]
    admin=room+"/invitations/"+inv+"/qr/"
    op=issue()
    two.request("POST",admin+"issue",404,c,op,h)
    ticket=one.request("POST",admin+"issue",200,a,op,h)
    assert two.request("POST",admin+"issue",200,a,op,h)==ticket
    assert set(ticket)=={"opaque","expiresAt"}
    assert 260 < datetime.fromisoformat(ticket["expiresAt"]).timestamp()-time.time()<=301
    return {"opaque":ticket["opaque"]}

def count():
    return int(sql(f"select count(*) from conversation_members where conversation_id='{gid}' and user_id='{ids[1]}' and status='ACTIVE'"))

first=prepare()
if "--restart" in sys.argv:
    assert project.startswith("nexa-day7-p0serv-") and config["services"]["replica"]
    docker("restart","replica")
    for _ in range(90):
        if b"healthy"==docker("ps","--format","{{.Health}}","replica").strip():break
        time.sleep(2)
    else:raise AssertionError("replica failed readiness")
for user in [a,c]:
    two.request("POST",scan+"preview",404,user,first)
    one.request("POST",scan+"confirm",404,user,first)
two.request("POST",scan+"preview",404,b,{"opaque":str(uuid4())})
preview=two.request("POST",scan+"preview",200,b,first)
assert preview["groupId"]==gid and preview["title"]=="Premium QA" and count()==0
print("PASS authorized preview, no side effect, unauthorized and tampered token denied", "after replica restart" if "--restart" in sys.argv else "")
rotate=dict(**first,**issue())
fresh=two.request("POST",admin+"refresh",200,a,rotate,h)
assert fresh==one.request("POST",admin+"refresh",200,a,rotate,h)
one.request("POST",scan+"confirm",404,b,first)
new={"opaque":fresh["opaque"]}
for node in (one,two):node.request("POST",admin+"revoke",204,a,new,h)
two.request("POST",scan+"confirm",404,b,new)
assert count()==0
print("PASS refresh, old token denial, repeated revoke")
valid={"opaque":one.request("POST",admin+"issue",200,a,issue(),h)["opaque"]}
barrier=Barrier(2)
def accept(node):
    barrier.wait(10)
    return node.request("POST",scan+"confirm",200,b,valid)
with ThreadPoolExecutor(2) as pool:
    assert list(pool.map(accept,[one,two]))==[{"groupId":gid,"invitationId":inv}]*2
assert count()==1
one.request("POST",scan+"preview",404,b,valid)
print("PASS cross-replica explicit concurrent confirm, one membership")
second=prepare()
one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=h)
two.request("POST",scan+"confirm",404,b,second)
assert count()==0
print("PASS disband before confirm")
third=prepare()
barrier=Barrier(2)
def compete(revoke):
    barrier.wait(10)
    node,path,user,headers=(one,admin+"revoke",a,h) if revoke else (two,scan+"confirm",b,{})
    with contextlib.closing(http.client.HTTPSConnection(node.origin.hostname,node.origin.port)) as conn:
        conn.sock=node.tls()
        conn.request("POST",path,json.dumps(third),{"Authorization":"Bearer "+user,"Content-Type":"application/json",**headers})
        res=conn.getresponse()
        res.read()
        return res.status
import http.client
with ThreadPoolExecutor(2) as pool:
    outcome=list(pool.map(compete,[True,False]))
assert (outcome,count()) in [([204,404],0),([404,200],1)]
print("PASS revoke/confirm serialized",outcome)
if "--before-block" in sys.argv:
    pending=prepare()
    assert one.request("POST",scan+"preview",200,b,pending)["groupId"]==gid
    print("PASS pending QR authorized before block")
