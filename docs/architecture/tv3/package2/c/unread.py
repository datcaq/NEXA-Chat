"""Check per-room and global unread independently on populated installations."""
from pathlib import Path
__file__="docs/architecture/tv3/final-runtime/runtime/lifecycle.py"
src=Path(__file__).read_text()
exec(src.split('owner=active(one,a)')[0])
def unrelated():
    rows=[]
    url=inbox
    while True:
        page=two.request("GET",url,200,b)
        rows.extend((x["conversationId"],x["readThrough"],x["unreadCount"]) for x in page["items"] if x["conversationId"]!=gid)
        if not page["nextCursor"]:return sorted(rows)
        from urllib.parse import quote
        url=inbox+"?cursor="+quote(page["nextCursor"],safe="")
base=badge()
other=unrelated()
print("baseline",base,"unrelated",len(other),"unknown",sum(n is None for _,_,n in other))
def delta(n):
    actual=badge()
    expected=None if base is None else base+n
    print("global",actual,"expected",expected,"room delta",n)
    require(actual==expected and unrelated()==other,"unrelated unread drift")
owner=active(one,a)["membershipPeriodId"]
respond(invite())
period=active(two,b)["membershipPeriodId"]
send(one,a,owner)
item=group(two,b)
mid=item["lastVisibleMessage"]["id"]
body={"membershipPeriodId":period,"throughMessageId":mid,"visibilityRevision":item["visibilityRevision"],"observedMessageIds":[mid]}
two.request("PUT",room+"/read-cursor",200,b,body)
require(group(one,b)["unreadCount"]==0,"cursor reset")
delta(0)
send(one,a,owner)
require(group(two,b)["unreadCount"]==1,"one incoming")
delta(1)
for domain,key in [("work-classification","work"),("archive","archived")]:
    path="/api/v1/users/me/"+domain+"/"+gid
    op={"operationId":str(uuid4()),"authorityId":period,key:True,"expectedRevision":pref(domain)["revision"]}
    result=one.request("PUT",path,200,b,op)
    require(two.request("PUT",path,200,b,op)==result and gid not in pref(domain,a)["conversations"],"preference retry")
    delta(int(key=="work"))
send(one,a,owner)
require(group(two,b)["unreadCount"]==2,"archived count")
delta(0)
one.request("POST",leave(period),204,b)
two.request("GET",messages,404,b)
two.request("PUT",room+"/read-cursor",404,b,body)
for domain in ("archive","work-classification"):
    require(gid not in pref(domain)["conversations"],"retired preferences")
require(gid not in [x["conversationId"] for x in one.request("GET",inbox,200,b)["items"]],"retired inbox")
delta(0)
print("PASS populated global, per-room, archive, work, retirement and unrelated cursors")
