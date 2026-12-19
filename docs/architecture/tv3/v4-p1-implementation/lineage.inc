
from uuid import UUID
base="/api/v1/users/me/"
domains=[("archive","archived"),("work-classification","work")]
direct=one.request("POST",DIRECT+"/direct",200,a,{"peerUserId":ids[1]})
for domain,kind in domains:
    snap=two.request("GET",base+domain,200,a)
    require(direct["id"] not in snap["conversations"],"new grant")
print("PASS fresh DIRECT after block")
inbox="/api/v1/inbox"
room=one.request("POST","/api/v1/groups",201,a,{"name":"period test","inviteeUserIds":[]},
                 {"Idempotency-Key":str(uuid4())})["group"]["conversation"]["id"]
def join():
    inv=one.request("POST","/api/v1/groups/"+room+"/invitations",200,a,{"inviteeUserIds":[ids[1]]})[0]
    two.request("POST","/api/v1/group-invitations/"+inv["id"]+"/accept",200,b)
    return next(row["membershipPeriod"] for row in two.request("GET",inbox,200,b)["items"] if row["conversationId"]==room)
period=join()
ops={}
page=one.request("GET",inbox+"?archived=false&limit=1",200,b)
for domain,kind in domains:
    path=base+domain
    snap=two.request("GET",path,200,b)
    ops[domain]={"operationId":str(uuid4()),"authorityId":period,kind:True,"expectedRevision":snap["revision"]}
    one.request("PUT",path+"/"+room,200,b,ops[domain])
if page["nextCursor"]:
    two.request("GET",inbox+"?archived=false&limit=1&cursor="+page["nextCursor"],409,b)
    print("PASS stale partition cursor")
sql("update conversation_members set status='LEFT',left_at=clock_timestamp() where role='MEMBER' and conversation_id='"+str(UUID(room))+"' and user_id='"+str(UUID(ids[1]))+"'")
for phase in ("left","rejoined"):
    if phase=="rejoined": require(join()!=period,"new period")
    for domain,kind in domains:
        path=base+domain
        require(room not in one.request("GET",path,200,b)["conversations"],"retired group")
        two.request("PUT",path+"/"+room,404,b,ops[domain])
    print("PASS GROUP",phase,"including exact operation replay")
