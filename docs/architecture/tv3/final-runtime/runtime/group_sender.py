"""Destructive fixture checks. Only use the isolated serving --package2 stack with sender opt-in."""
from pathlib import Path
src=Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
for node in (one,two):
    require(node.request("GET",caps,200,a)["capabilities"].get("group-inbox-sender.v1"),"sender gate")
    require(config["services"]["app"]["environment"].get("NEXA_PACKAGE2_GROUPS_ENABLED")=="true","closure required")
src=Path(__file__).with_name("probe.py").read_text()
exec(src[src.index('groups="/api/v1/groups"'):src.index('period=group(one,a)')])
me="/api/v1/users/me"
def rename(name):
    version=one.request("GET",me,200,b)["version"]
    one.request("PATCH",me,200,b,{"expectedVersion":version,"displayName":name})
def send():
    two.request("POST",room+"/messages",201,b,{"membershipPeriodId":group(two,b)["membershipPeriod"],
        "clientMessageId":str(uuid4()),"messageType":"TEXT","body":"ping582"})
def preview(node=two):
    return group(node,a)["lastVisibleMessage"]
def absent(actor):
    return all(x["conversationId"]!=gid for x in one.request("GET",inbox,200,actor)["items"])
def snapshot():
    return two.request("GET",inbox+"?filter=GROUP",200,a)["snapshotRevision"]
rename("CqDat")
send()
first=group(one,a)
initial=first["lastVisibleMessage"]["id"]
two.request("PUT",room+"/read-cursor",200,a,{"membershipPeriodId":first["membershipPeriod"],
    "visibilityRevision":first["visibilityRevision"],"observedMessageIds":[initial],"throughMessageId":initial})
send()
mid=preview()["id"]
require(preview()["senderDisplayName"]=="CqDat" and absent(c),"name and isolation")
require(group(legacy,a)["lastVisibleMessage"]["senderDisplayName"] is None,"dark default")
before=snapshot()
rename("Phuc")
require(preview()["senderDisplayName"]=="Phuc" and snapshot()!=before,"cross-node rename")
print("PASS private sender, legacy null, outsider isolation, rename and snapshot")
docker("restart","replica")
docker("up","-d","--wait","--wait-timeout","200")
require(two.recover(inbox,a) and preview()["senderDisplayName"]=="Phuc","restart")
owner=group(one,a)
require(owner["unreadCount"]==1,"unread")
two.request("PUT",room+"/read-cursor",200,a,{"membershipPeriodId":owner["membershipPeriod"],
    "visibilityRevision":owner["visibilityRevision"],"observedMessageIds":[mid],"throughMessageId":mid})
require(group(one,a)["unreadCount"]==0,"cursor")
for domain,key in [("work-classification","work"),("archive","archived")]:
    url=me+"/"+domain
    rev=one.request("GET",url,200,a)["revision"]
    two.request("PUT",url+"/"+gid,200,a,{"operationId":str(uuid4()),"authorityId":owner["membershipPeriod"],
                                        key:True,"expectedRevision":rev})
    require(gid not in one.request("GET",url,200,b)["conversations"],"private preference")
require(any(x["conversationId"]==gid and x["lastVisibleMessage"]["senderDisplayName"]=="Phuc"
            for x in one.request("GET",inbox+"?archived=true",200,a)["items"]),"archive")
print("PASS restart, unread, read cursor, work and archive")
for voluntary in (True,False):
    period=group(two,b)["membershipPeriod"]
    if voluntary:
        two.request("POST",room+"/membership-periods/"+period+"/leave",204,b)
    else:
        two.request("DELETE",room+"/members/"+ids[1]+"/periods/"+period,204,a)
    require(absent(b) and preview()["id"]==mid and preview()["senderDisplayName"] is None,"retired")
    join()
    require(preview()["senderDisplayName"] is None,"old sender period")
    send()
    mid=preview()["id"]
    require(preview()["senderDisplayName"]=="Phuc","fresh membership")
print("PASS leave, removal, historical name withheld after rejoin")
one.request("PUT",me+"/blocks/"+ids[1],204,a)
require(preview()["senderDisplayName"] is None,"blocked")
one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers={"X-Membership-Period":owner["membershipPeriod"]})
require(absent(a) and absent(b),"closed")
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[1]["refreshToken"]})
two.request("GET",inbox,401,b)
print("PASS block, disband, logout")
