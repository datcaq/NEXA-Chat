
from uuid import UUID
actor=str(UUID(ids[0]))
base="/api/v1/users/me/"
inbox="/api/v1/inbox?archived=false&limit=1"
page=one.request("GET",inbox,200,a)
require(page["nextCursor"],"multiple eligible conversations")
row=page["items"][0]
cid=row["conversationId"]
authority=row["directAuthorityId"] or row["membershipPeriod"]
def put(domain,key,desired,rev,status):
    return one.request("PUT",base+domain+"/"+cid,status,a,{"operationId":str(uuid4()),"authorityId":authority,
                                                          key:desired,"expectedRevision":rev})
rev=two.request("GET",base+"archive",200,a)["revision"]
put("archive","archived",True,rev,200)
two.request("GET",inbox+"&cursor="+page["nextCursor"],409,a)
put("archive","archived",False,rev+1,200)
print("PASS stale partition cursor")
where=" where actor='"+actor+"' and kind='work'"
table="v4_revision"
start=one.request("GET",base+"work-classification",200,a)
limit=9223372036854775807
def setrev(n): sql("update v4_revision set revision="+str(n)+where)
try:
    setrev(limit)
    require(two.request("GET",base+"work-classification",200,a)["revision"]==limit,"max long")
    put("work-classification","work",cid not in start["conversations"],limit,409)
    require(two.request("GET",base+"work-classification",200,a)["conversations"]==start["conversations"],"rollback")
finally:
    setrev(start["revision"])
print("PASS signed long ceiling and atomic rollback")
for table in ("v4_preference","v4_operation","v4_revision"):
    sql("do $$ begin insert into "+table+" select * from "+table+where+" limit 1; raise exception 'duplicate allowed'; exception when unique_violation then null; end $$;")
print("PASS three uniqueness constraints")
