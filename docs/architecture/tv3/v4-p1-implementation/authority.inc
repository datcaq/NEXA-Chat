
base="/api/v1/users/me/"
sessions=base+"sessions"
one.request("DELETE",sessions+"/"+str(uuid4()),404,a)
number,pw=next(iter(credentials.items()))
other=two.request("POST","/api/v1/auth/login",200,body={"phoneE164":number,"password":pw})
def rotate():
    try:
        return two.request("POST","/api/v1/auth/refresh",200,body={"refreshToken":other["refreshToken"]})
    except RuntimeError as exc:
        if "received 401" not in str(exc): raise
with ThreadPoolExecutor(2) as pool:
    task=pool.submit(rotate)
    one.request("DELETE",sessions+"/"+other["sessionId"],204,a)
    successor=task.result()
if successor:
    two.request("GET",sessions,401,successor["accessToken"])
    two.request("POST","/api/v1/auth/refresh",401,body={"refreshToken":successor["refreshToken"]})
two.request("GET",sessions,401,other["accessToken"])
print("PASS refresh race")
inbox="/api/v1/inbox"
direct=next(x for x in one.request("GET",inbox,200,a)["items"] if x["type"]=="DIRECT")
gid=one.request("POST","/api/v1/groups",201,a,{"name":"V4 test","inviteeUserIds":[]},
                {"Idempotency-Key":str(uuid4())})["group"]["conversation"]["id"]
before=one.request("GET",inbox,200,a)
group=next(x for x in before["items"] if x["conversationId"]==gid)
domains=[("archive","archived"),("work-classification","work")]
for domain,kind in domains:
    path=base+domain
    snapshot=one.request("GET",path,200,a)
    change={"operationId":str(uuid4()),"authorityId":group["membershipPeriod"],kind:True,"expectedRevision":snapshot["revision"]}
    one.request("PUT",path+"/"+gid,200,a,change)
    require(gid in two.request("GET",path,200,a)["conversations"],"GROUP preference")
    two.request("PUT",path+"/"+gid,404,b,change)
require(before==two.request("GET",inbox,200,a),"unchanged Inbox")
print("PASS GROUP both domains and unchanged Inbox")
for method in ("PUT","DELETE"):
    two.request(method,base+"blocks/"+ids[0],204,b)
    for domain,kind in domains:
        path=base+domain
        snapshot=one.request("GET",path,200,a)
        require(direct["conversationId"] not in snapshot["conversations"],"retired DIRECT")
        one.request("PUT",path+"/"+direct["conversationId"],404,a,{"operationId":str(uuid4()),
            "authorityId":direct["directAuthorityId"],kind:True,"expectedRevision":snapshot["revision"]})
    print("PASS block boundary",method)
