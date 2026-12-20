"""Run after the isolated message-request probe has made C discoverable."""
from pathlib import Path
exec(Path(__file__).with_name("closure.py").read_text().split("legacy.request")[0])
require(config["services"]["app"]["environment"].get("NEXA_PACKAGE2_ISOLATED")=="true","isolated only")
two.request("POST","/api/v1/group-invitations/"+pending+"/accept",200,b)
one.request("DELETE",url,409,a,headers=owner)
peer={"X-Membership-Period":group(two,b)["membershipPeriod"]}
req=one.request("POST",CONTACTS+"/friend-requests",200,a,{"recipientId":ids[2],"operationId":str(uuid4())})
two.request("POST",CONTACTS+"/friend-requests/"+req["id"]+"/accept",200,c)
inv=one.request("POST",room+"/invitations",200,a,{"inviteeUserIds":[ids[2]]})[0]["id"]
url=room+"/invitations/"+inv
one.request("PUT",room+"/ownership/"+str(uuid4()),204,a,{"targetUserId":ids[1],"targetPeriodId":peer["X-Membership-Period"]})
one.request("DELETE",url,404,a,headers=owner)
two.request("DELETE",url,404,b,headers=owner)
for node in (two,one):
    node.request("DELETE",url,204,b,headers=peer)
one.request("DELETE",url,404,a,headers=owner)
two.request("POST","/api/v1/group-invitations/"+inv+"/accept",409,c)
assert sql(f"select status from group_invitations where id='{inv}'")=="CANCELLED"
print("PASS current OWNER cancels former OWNER invitation, cross-node retry, stale and accepted denial")
