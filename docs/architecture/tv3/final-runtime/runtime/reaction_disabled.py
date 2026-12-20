"""Verify real disabled legacy routes on the same database as scoped serving."""
from pathlib import Path
exec(Path(__file__).with_name("serving_probe.py").read_text().split("def transmit():")[0])
for grouped in (False,True):
    row=next(x for x in one.request("GET",inbox,200,a)["items"] if x["conversationId"]==cid) if not grouped else next(x for x in one.request("GET",inbox,200,a)["items"] if x.get("membershipPeriod") and x["lastVisibleMessage"])
    path=("/api/v1/groups/" if grouped else DIRECT+"/")+row["conversationId"]+"/messages/"+row["lastVisibleMessage"]["id"]+"/reactions"
    headers={"X-Visibility-Revision":str(row["visibilityRevision"]),("X-Membership-Period" if grouped else "X-Direct-Authority"):row["membershipPeriod" if grouped else "directAuthorityId"]}
    value=one.request("GET",path,200,a,headers=headers)
    legacy.request("GET",path,404,a,headers=headers)
    legacy.request("PUT",path,404,a,dict(operationId=str(uuid4()),expectedRevision=value["revision"],emoji="👍"),headers)
    require(two.request("GET",path,200,a,headers=headers)==value,"disabled mutation")
    print("PASS disabled GET and PUT, unchanged",value["scope"])
