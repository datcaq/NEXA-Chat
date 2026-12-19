base="/api/v1/users/me/"
def check(p,method,path,status,token,body=None):
    result=p.request(method,path,status,token,body)
    print(json.dumps([p.origin.port,method,path,body,status,result or None]))
    return result
check(one,"GET",caps,200,a)
second=two.request("POST","/api/v1/auth/login",200,body=dict(zip(("phoneE164","password"),next(iter(credentials.items())))))
device=second["accessToken"]
sessions=base+"sessions"
check(one,"GET",sessions,200,a)
target=sessions+"/"+second["sessionId"]
check(one,"DELETE",target,404,c)
with contextlib.closing(two.connect(device)) as ws:
    ready=two.frame(ws,"connection.ready")
    two.request("POST","/realtime/subscriptions",201,device,{"conversationId":cid},
                {"X-Realtime-Connection":ready["connectionGeneration"]})
    check(one,"DELETE",target,204,a)
    ws.settimeout(20)
    require(ws.recv() in ("",b""),"retired socket")
    print("PASS revoked WSS closed")
check(one,"DELETE",target,204,a)
check(two,"GET",sessions,401,device)
two.request("POST","/api/v1/auth/refresh",401,body={"refreshToken":second["refreshToken"]})
for domain,kind in (("archive","archived"),("work-classification","work")):
    path=base+domain
    url=path+"/"+cid
    rev=check(one,"GET",path,200,a)["revision"]
    payload={"operationId":str(uuid4()),"authorityId":left["directAuthorityId"],kind:True,"expectedRevision":rev}
    result=check(one,"PUT",url,200,a,payload)
    assert check(two,"PUT",url,200,a,payload)==result
    assert cid in check(two,"GET",path,200,a)["conversations"]
    assert cid not in check(two,"GET",path,200,b)["conversations"]
    check(two,"PUT",url,404,c,payload)
    check(two,"PUT",url,409,a,{**payload,kind:False})
    if kind=="archived":
        assert cid in [item["conversationId"] for item in one.request("GET",inbox+"?archived=true",200,a)["items"]]
    rev=result["revision"]
    same={**payload,"operationId":str(uuid4()),"expectedRevision":rev}
    assert check(two,"PUT",url,200,a,same)["revision"]==rev
    check(one,"PUT",url,404,a,{**same,"authorityId":str(uuid4())})
    check(one,"PUT",url,400,a,{**same,"expectedRevision":9223372036854775808})
    def change(p):
        return p.request("PUT",url,200,a,{**same,"operationId":str(uuid4()),kind:False})
    with ThreadPoolExecutor(2) as pool:
        tasks=[pool.submit(change,p) for p in (one,two)]
        ok=conflict=0
        for task in tasks:
            try:
                assert task.result()["revision"]==rev+1
                ok+=1
            except Exception as err:
                if "received 409" not in str(err): raise
                conflict+=1
        assert ok==conflict==1
    check(two,"PUT",url,409,a,{**same,"operationId":str(uuid4())})
    check(one,"PUT",url,200,a,{**same,"operationId":str(uuid4()),"expectedRevision":rev+1})
print("PASS two replicas")
