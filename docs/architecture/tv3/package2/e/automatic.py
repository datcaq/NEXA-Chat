"""Use only on the isolated stack with a Linux LiveKit SDK directory."""
from pathlib import Path
exec(Path(__file__).parents[1].joinpath("c/closure.py").read_text().split("pending=one.request")[0])
join()
def scope(node,user):
    g=group(node,user)
    return {"X-Membership-Period":g["membershipPeriod"],"X-Visibility-Revision":str(g["visibilityRevision"])}
ha,hb=scope(one,a),scope(two,b)
path=room+"/calls"
invite=dict(operationId=str(uuid4()),callId=None,action="INVITE",mode="VIDEO" if "--video" in sys.argv else "VOICE")
call=one.request("POST",path,200,a,invite,ha)["callId"]
assert two.request("POST",path,200,a,invite,ha)["callId"]==call
two.request("POST",path,200,b,dict(operationId=str(uuid4()),callId=call,action="JOIN",mode="VIDEO" if "--video" in sys.argv else "VOICE"),hb)
path+="/"+call+"/admission"
two.request("POST",path,404,c,headers=hb)
leases=[node.request("POST",path,200,user,headers=h) for node,user,h in [(one,a,ha),(two,b,hb)]]
if "--three" in sys.argv:
    # Dedicated instance only. A/C consent changes the default isolation fixture.
    assert not config["services"]["db"].get("ports")
    sql(f"""insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
        values('{ids[2]}',true) on conflict(user_id) do update set discoverable=true""")
    rid=str(uuid4())
    legacy.request("POST",CONTACTS+"/friend-requests",200,a,{"recipientId":ids[2],"operationId":rid})
    legacy.request("POST",CONTACTS+"/friend-requests/"+rid+"/accept",200,c)
    invitation=one.request("POST",room+"/invitations",200,a,{"inviteeUserIds":[ids[2]]})[0]["id"]
    two.request("POST","/api/v1/group-invitations/"+invitation+"/accept",200,c)
    hc=scope(two,c)
    two.request("POST",room+"/calls",200,c,dict(operationId=str(uuid4()),callId=call,action="JOIN",mode=invite["mode"]),hc)
    leases.append(two.request("POST",path,200,c,headers=hc))
peer_cmd=["docker","run","--rm","-i","--network",project+"_ingress","-v",str(Path(sys.argv[2]).resolve())+":/sdk:ro","-v",str(root/"ca.pem")+":/ca.pem:ro","-v",str(Path(__file__).with_name("peer.py").resolve())+":/peer.py:ro","-e","PYTHONPATH=/sdk","-e","SSL_CERT_FILE=/ca.pem","python:3.12-slim","python","-u","/peer.py"]
if "--video" in sys.argv:peer_cmd.append("--video")
with subprocess.Popen(peer_cmd,stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True) as proc:
    proc.stdin.write(json.dumps(leases)+"\n")
    proc.stdin.close()
    assert proc.stdout.readline().strip()=="READY"
    if "--logout" in sys.argv:
        one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[1]["refreshToken"]})
        two.request("POST",path,401,b,headers=hb)
    else:
        one.request("DELETE",room+"/members/"+ids[1]+"/periods/"+hb["X-Membership-Period"],204,a)
        two.request("POST",path,404,b,headers=hb)
    line=proc.stdout.readline().strip()
    assert line.startswith("CUTOFF ")
    print(line)
    one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=owner)
    assert proc.stdout.readline().strip()=="ROOM_CLOSED"
    assert proc.wait(timeout=10)==0
deadline=time.monotonic()+12
while sql(f"select count(*) from p2_sfu_admission where call_id='{call}' and last_ok")!=str(len(leases)):
    assert time.monotonic()<deadline, "SFU control confirmation missing"
    time.sleep(.2)
print("PASS SFU participant removal, no further frames and room shutdown")
