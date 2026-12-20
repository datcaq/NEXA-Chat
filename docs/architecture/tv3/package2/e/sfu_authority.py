"""Local authority reconciliation only. No client tokens or public admission."""
from pathlib import Path
exec(Path(__file__).parents[1].joinpath("c/closure.py").read_text().split("pending=one.request")[0])
join()
authority=room+"/membership-authority"
def participant(node,user):
    node.request("GET",authority,200,user)
    return group(node,user)["membershipPeriod"]
two.request("GET",authority,404,c)
def exercise(cli,containers):
    def add(node,user):
        key=participant(node,user)
        containers.append(run("docker","run","-d",*cli[3:],"room","join","--identity",key,gid))
        wait(key,True)
        return key
    def wait(key,present):
        for _ in range(10):
            data=run(*cli,"room","participants","list",gid)
            if (key in data)==present:return
            time.sleep(.25)
        raise RuntimeError("participant reconciliation failed")
    def retire(key):
        two.request("GET",authority,404,b)
        run(*cli,"room","participants","remove","--room",gid,key)
        wait(key,False)
    akey=add(one,a)
    first=add(two,b)
    two.request("POST",room+"/membership-periods/"+first+"/leave",204,b)
    retire(first)
    join()
    second=add(two,b)
    assert second!=first
    one.request("DELETE",room+"/members/"+ids[1]+"/periods/"+second,204,a)
    retire(second)
    join()
    third=add(two,b)
    assert third not in (first,second)
    one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=owner)
    for node,user in [(one,a),(two,b)]:node.request("GET",authority,404,user)
    run(*cli,"room","delete",gid)
    assert gid not in run(*cli,"room","list")
    print("PASS SFU local server eviction for leave/remove, period rotation and room deletion after disband")
# Reuse the internal TLS lab, substituting only the scenario. The CLI runner must not receive application tokens.
source=Path(__file__).with_name("sfu_probe.py").read_text()
source=source[:source.index('        data=run(*cli,"perf"')]+'        exercise(cli,ids)\n'+source[source.index('    finally:'):]
exec(source)
