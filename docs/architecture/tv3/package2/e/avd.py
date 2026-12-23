"""One AVD, two synthetic native peers. Run on an exclusive fresh local lab."""
import os,re,subprocess,sys,json,hashlib,ssl,socket,http.client,contextlib
from pathlib import Path
import yaml
root=Path(sys.argv[1]).resolve()
serial=sys.argv[2]
assert __debug__ and re.fullmatch(r"emulator-\d+",serial)
assert not any(os.environ.get(k) for k in ("ADB_SERVER_SOCKET","ANDROID_ADB_SERVER_ADDRESS","DOCKER_HOST"))
cfg=yaml.safe_load((root/"compose.yaml").read_text())
assert cfg["name"].startswith("nexa-day7-p0serv-")
assert cfg["services"]["sfu"]["ports"]==["127.0.0.1:37881:37881/tcp","127.0.0.1:37882:37882/udp"]
assert "127.0.0.1:446:447" in cfg["services"]["proxy"]["ports"]
adb=["adb","-s",serial]
def shell(*args):
    return subprocess.check_output(adb+["shell","-T",*args],timeout=12)
assert shell("getprop","ro.kernel.qemu").strip()==b"1"
assert b"10.0.2.2" in shell("ping","-c","1","-W","2","nexa-stage.test")
peer_path="/data/local/tmp/nexa-p2/"
assert shell("sha256sum",peer_path+"avdpeer").decode().split()[0]==hashlib.sha256(Path(sys.argv[3]).read_bytes()).hexdigest()
subprocess.run(adb+["push",str(root/"ca.pem"),peer_path+"ca.pem"],check=True,stdout=subprocess.PIPE)
with contextlib.closing(http.client.HTTPSConnection("nexa-stage.test",446)) as conn:
    ctx=ssl.create_default_context(cafile=str(root/"ca.pem"))
    conn.sock=ctx.wrap_socket(socket.create_connection(("127.0.0.1",446),timeout=6),server_hostname="nexa-stage.test")
    conn.request("POST","/twirp/livekit.RoomService/ListRooms")
    assert conn.getresponse().status==404
print("PASS AVD DNS, CA and SAN, external admin path concealed")
avd_probe=Path(__file__).with_name("automatic.py").read_text()
exec(avd_probe.split('if "--three"')[0])
peer_cmd=adb+["shell","-T",peer_path+"avdpeer"]
try:
    exec(avd_probe[avd_probe.index("with subprocess.Popen"):].replace('assert proc.stdout.readline().strip()=="READY"', 'ready=proc.stdout.readline().strip();assert ready=="READY",ready if ready in ("FAIL signal","FAIL deadline","FAIL early-disconnect") else "peer readiness"'))
except Exception:
    # Only disband the group created by this disposable run.
    if sql(f"select count(*) from p2_group_closures where conversation_id='{gid}'")=="0":
        one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=owner)
    raise
