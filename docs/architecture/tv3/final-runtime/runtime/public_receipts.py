"""Opt-in isolated serving only. Run after DIRECT relay."""
from pathlib import Path
src=Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
exec(src[src.index("def boundary():"):src.index("\nboundary()")])
boundary()
def scope(node,user):
    item=next(i for i in node.request("GET",inbox,200,user)["items"] if i["conversationId"]==cid)
    return {"X-Direct-Authority":item["directAuthorityId"],"X-Visibility-Revision":str(item["visibilityRevision"])}
sender,reader=scope(one,a),scope(two,b)
def send(node):
    row=node.request("POST",messages,201,a,dict(type="TEXT",body="receipt",
        clientMessageId=str(uuid4()),attachmentIds=[],replyToMessageId=None),
        {"X-Direct-Authority":sender["X-Direct-Authority"]})["message"]
    return row["messageId"]
def state(node,mid):
    result=node.request("GET",messages+"/"+mid+"/receipt",200,a,headers=sender)
    require(set(result)=={"messageId","deliveredAt","readAt"} and result["messageId"]==mid,"receipt shape")
    return result
mid=send(one)
url=messages+"/"+mid
require(state(two,mid)==dict(messageId=mid,deliveredAt=None,readAt=None),"not UNKNOWN")
one.request("PUT",url+"/delivery",404,a,headers=sender)
two.request("PUT",url+"/delivery",404,c,headers=reader)
one.request("GET",url+"/receipt",404,b,headers=reader)
two.request("GET",url+"/receipt",404,c,headers=sender)
two.request("PUT",url+"/delivery",204,b,headers=reader)
delivered=state(one,mid)
require(delivered["deliveredAt"] and delivered["readAt"] is None,"delivery evidence")
one.request("PUT",url+"/delivery",204,b,headers=reader)
require(state(two,mid)==delivered,"duplicate timestamp changed")
print("PASS UNKNOWN, explicit delivery, owner and C denial, cross-node replay")
other=send(two)
rows=one.request("GET",messages+"?limit=100",200,b)["items"]
start=int(next(x for x in one.request("GET",inbox,200,b)["items"] if x["conversationId"]==cid)["readThrough"] or 0)
observed=[x["messageId"] for x in sorted(rows,key=lambda x:int(x["serverSequence"])) if int(x["serverSequence"])>start]
one.request("PUT",DIRECT+"/"+cid+"/read-cursor",200,b,dict(throughMessageId=other,
    visibilityRevision=reader["X-Visibility-Revision"],observedMessageIds=observed),
    {"X-Direct-Authority":reader["X-Direct-Authority"]})
seen=state(two,other)
require(seen["readAt"] and seen["deliveredAt"] is None,"read before ACK")
def verify(node):
    page=node.request("GET",messages+"?limit=2",200,a,headers=sender)
    by_id={x["messageId"]:x["receipt"] for x in page["items"]}
    require(by_id[other]==seen and by_id[mid]["readAt"] and by_id[mid]["deliveredAt"]==delivered["deliveredAt"],"sender HISTORY")
boundary()
verify(one)
print("PASS SEEN before delivery, scoped sender HISTORY")
docker("restart","replica")
docker("up","-d","--wait","--wait-timeout","200")
require(two.recover(inbox,a),"recovery")
verify(two)
print("PASS sender HISTORY after replica restart")
