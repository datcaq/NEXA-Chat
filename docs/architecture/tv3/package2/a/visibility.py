"""One fresh private Package 2 lab, before any relationships or other probes."""
from pathlib import Path
import sys
if not __debug__ or len(sys.argv)!=2:
    raise RuntimeError("expected disposable lab directory and enabled assertions")
exec(Path(__file__).with_name("requests.py").read_text().split('if "--alternate"')[0])
base="/api/v1/message-requests"
assert sql("select count(*) from p2_message_requests")=="0"
def discover(i):
    return sql(f"select exists(select from nexa_relationship_candidate.user_discovery_settings where user_id='{ids[i]}' and discoverable)")=="t"
assert [discover(i) for i in range(3)]==[False,True,False]
def grants():
    return sql("select count(*) from nexa_relationship_candidate.direct_authority_grants")
initial=grants()
def page(node,user,direction):
    return {r["id"] for r in node.request("GET",base+"?direction="+direction+"&limit=20",200,user)["items"]}
for i,sender,other in [(0,a,c),(2,c,a)]:
    req=dict(operationId=str(uuid4()),recipientId=ids[1])
    sent=one.request("POST",base,200,sender,req)
    assert sent==two.request("POST",base,200,sender,req) and sent["status"]=="PENDING"
    rid=sent["id"]
    url=base+"/"+rid
    assert rid in page(one,sender,"OUTGOING")
    assert rid not in page(two,b,"INCOMING")
    one.request("GET",url,404,b)
    two.request("GET",url,404,other)
    def reverse(status):
        two.request("POST",base,status,b,dict(operationId=str(uuid4()),recipientId=ids[i]))
    reverse(404)
    sql(f"insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable) values('{ids[i]}',true) on conflict(user_id) do update set discoverable=true")
    reverse(409)
    assert rid in page(one,b,"INCOMING") and rid in page(two,b,"INCOMING")
    assert rid not in page(two,b,"OUTGOING")
    two.request("POST",url+"/accept",409,b,dict(operationId=str(uuid4()),expectedRevision=sent["revision"]+1))
    assert grants()==initial
    one.request("PUT","/api/v1/users/me/blocks/"+ids[1],204,sender)
    reverse(404)
    assert rid not in page(two,b,"INCOMING")
    two.request("GET",url,404,b)
    print("PASS", "AB" if i==0 else "CB", "hidden 404, visible 409, block 404")
