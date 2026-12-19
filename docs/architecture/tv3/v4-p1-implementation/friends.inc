
base="/api/v1/users/me/"
domains=[("archive","archived"),("work-classification","work")]
def opened():
    return one.request("POST",DIRECT+"/direct",200,a,{"peerUserId":ids[1]})
if "--before" in sys.argv:
    direct=opened()
    for domain,kind in domains:
        path=base+domain
        snap=one.request("GET",path,200,a)
        one.request("PUT",path+"/"+direct["id"],200,a,{"operationId":str(uuid4()),
                    "authorityId":direct["directAuthorityId"],kind:True,"expectedRevision":snap["revision"]})
    (root/"before.json").write_text(json.dumps(direct))
    print("PASS marked before unfriend")
else:
    direct=json.loads((root/"before.json").read_text())
    for phase in ("unfriend","refriend"):
        if phase=="refriend":
            rid=str(uuid4())
            one.request("POST",CONTACTS+"/friend-requests",200,a,{"recipientId":ids[1],"operationId":rid})
            two.request("POST",CONTACTS+"/friend-requests/"+rid+"/accept",200,b)
            require(opened()["directAuthorityId"]!=direct["directAuthorityId"],"new authority")
        for domain,kind in domains:
            snap=two.request("GET",base+domain,200,a)
            require(direct["id"] not in snap["conversations"],"retired DIRECT")
        print("PASS",phase,"both preferences hidden")
