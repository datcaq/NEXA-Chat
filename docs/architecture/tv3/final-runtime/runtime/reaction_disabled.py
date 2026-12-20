"""Verify real disabled legacy routes on the same database as scoped serving."""
from pathlib import Path
exec(Path(__file__).with_name("serving_probe.py").read_text().split("def transmit():")[0])
for grouped in (False,True):
    row=next(x for x in one.request("GET",inbox,200,a)["items"] if x["conversationId"]==cid) if not grouped else next(x for x in one.request("GET",inbox,200,a)["items"] if x["conversationId"]==json.loads((root/"typed-room.json").read_text()))
    path=("/api/v1/groups/" if grouped else DIRECT+"/")+row["conversationId"]+"/messages/"+row["lastVisibleMessage"]["id"]+"/reactions"
    headers={"X-Visibility-Revision":str(row["visibilityRevision"]),("X-Membership-Period" if grouped else "X-Direct-Authority"):row["membershipPeriod" if grouped else "directAuthorityId"]}
    value=one.request("GET",path,200,a,headers=headers)
    legacy.request("GET",path,404,a,headers=headers)
    legacy.request("PUT",path,404,a,dict(operationId=str(uuid4()),expectedRevision=value["revision"],emoji="👍"),headers)
    require(two.request("GET",path,200,a,headers=headers)==value,"disabled mutation")
    print("PASS disabled GET and PUT, unchanged",value["scope"])
    rootpath=path.split("/messages/")[0]
    history_capacity(8)
    current=one.request("GET",rootpath+"/messages",200,a,headers=headers)["items"]
    for kind in ("LOCATION","VOICE","MEDIA"):
        if kind=="MEDIA" and not grouped:continue
        message=next(x for x in current if x.get("messageType" if grouped else "type")==kind)
        item=rootpath+"/messages/"+message["messageId"]
        suffix="/attachments" if kind=="MEDIA" else "/typed"
        one.request("GET",item+suffix,200,a,headers=headers)
        legacy.request("GET",item+suffix,404,a,headers=headers)
        if kind=="VOICE":
            legacy.request("GET",item+"/audio",404,a,headers=headers)
    denied=dict(clientMessageId=str(uuid4()),replyToMessageId=current[0]["messageId"],body="disabled")
    denied["messageType" if grouped else "type"]="TEXT"
    legacy.request("POST",rootpath+"/messages",400,a,denied,headers)
    history_capacity(1)
    check=two.request("GET",rootpath+"/messages",200,a,headers=headers)["items"]
    require([x["messageId"] for x in check]==[x["messageId"] for x in current],"legacy route mutation")
    print("PASS disabled reply, audio, typed and media routes",grouped)
