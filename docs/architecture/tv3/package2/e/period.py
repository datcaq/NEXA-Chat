"""Only on the upgraded private instance with no other calls."""
from pathlib import Path
from threading import Barrier
exec(Path(__file__).with_name("automatic.py").read_text().split('if "--three"')[0])
period=hb["X-Membership-Period"]
one.request("PUT",room+"/ownership/"+str(uuid4()),204,a,{"targetUserId":ids[1],"targetPeriodId":period})
two.request("POST",room+"/membership-periods/"+period+"/leave",409,b)
two.request("PUT",room+"/ownership/"+str(uuid4()),204,b,{"targetUserId":ids[0],"targetPeriodId":ha["X-Membership-Period"]})
assert scope(two,b)==hb and scope(one,a)==ha
gate=Barrier(2)
def grant():
    gate.wait(timeout=6)
    try:
        x=one.request("POST",path,200,b,headers=hb)
        assert x["participant"]==leases[1]["participant"]
        return "admitted before leave"
    except RuntimeError as e:
        assert str(e).endswith("expected 200, received 404")
        return "concealed after leave"
def leave():
    gate.wait(timeout=6)
    two.request("POST",room+"/membership-periods/"+period+"/leave",204,b)
with ThreadPoolExecutor(2) as pool:
    x=pool.submit(grant)
    pool.submit(leave).result()
    print("WITNESS",x.result())
two.request("POST",path,404,b,headers=hb)
join()
fresh=scope(two,b)
assert fresh["X-Membership-Period"]!=period
for headers in (hb,fresh):
    one.request("POST",path,404,b,headers=headers)
one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=owner)
print("PASS owner guard, transfer both ways, concurrent leave, previous and new membership cannot inherit old call")
