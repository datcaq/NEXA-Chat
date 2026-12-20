"""Exclusive disposable SFU lab only, before block and account probes."""
from pathlib import Path
import sys,yaml
cfg=Path(sys.argv[1])/"compose.yaml"
config=yaml.safe_load(cfg.read_text())
assert config["name"].startswith("nexa-day7-p0serv-")
assert config["name"]==sys.argv[3] and not config["services"]["db"].get("ports")
assert config["services"]["sfu"]["image"]=="livekit/livekit-server:v1.8.4"
assert not config["services"]["sfu"].get("ports")
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_ISOLATED"]=="true"
exec(Path(__file__).with_name("automatic.py").read_text().split("with subprocess.Popen")[0])
def pending(condition,n,seconds):
    end=time.monotonic()+seconds
    while sql(f"select count(*) from p2_sfu_admission where call_id='{call}' and {condition}")!=str(n):
        assert time.monotonic()<end,condition
        time.sleep(.3)
try:
    with subprocess.Popen(peer_cmd+["--outage"],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True) as proc:
        proc.stdin.write(json.dumps(leases)+"\n")
        proc.stdin.flush()
        assert proc.stdout.readline().strip()=="READY"
        docker("stop","-t","2","sfu")
        proc.stdin.write("STOP\n")
        proc.stdin.close()
        assert proc.stdout.readline().strip()=="ROOM_CLOSED"
        assert proc.wait(timeout=15)==0
    one.request("POST",path,503,a,headers=ha)
    one.request("DELETE",room+"/members/"+ids[1]+"/periods/"+hb["X-Membership-Period"],204,a)
    two.request("POST",path,404,b,headers=hb)
    pending("attempts>0 and last_ok=false and not done",1,20)
    one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=owner)
    pending("attempts>0 and last_ok=false and not done",2,20)
    print("PASS live audio before outage, admission unavailable, removal and disband durable")
    docker("restart","app","replica")
    docker("up","-d","--wait","--wait-timeout","140","app","replica")
    pending("attempts>=2 and last_ok=false and not done",2,30)
finally:
    docker("start","sfu")
pending("attempts>=3 and last_ok and done",2,65)
one.request("POST",path,404,a,headers=ha)
two.request("POST",path,404,b,headers=hb)
print("PASS both JVMs restarted, pending controls retried after SFU recovery, terminal scopes denied")
