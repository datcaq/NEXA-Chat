from pathlib import Path
import http.client
src=Path('docs/architecture/tv3/final-runtime/runtime/serving_probe.py').read_text()
exec(src.split('if not (root/"opened")')[0])
exec(src[src.index('groups="/api/v1/groups"'):src.index('period=group(one,a)')])
one.request("GET",room,200,b)
one.request("GET",room+"/members",200,b)
period=group(two,b)["membershipPeriod"]
def state():
    return sql("select status,revision,visibility_revision,ended_at is null from conversation_members m join group_candidate_membership_periods p on p.conversation_id=m.conversation_id and p.user_id=m.user_id where p.id='"+period+"'")
two.request("POST",room+"/messages",201,b,{"membershipPeriodId":period,"clientMessageId":str(uuid4()),"messageType":"TEXT","body":"baseline"})
before=state()
print("B details 200 members 200 SEND 201",before)
with contextlib.closing(http.client.HTTPSConnection(one.origin.hostname,one.origin.port)) as conn:
    conn.sock=one.tls()
    conn.request("POST",room+"/membership-periods/"+period+"/leave",headers={"Authorization":"Bearer "+b})
    res=conn.getresponse()
    data=res.read()
    val=json.loads(data) if data else {}
    print("Leave",res.status,"requestId",val.get("requestId") or res.getheader("X-Request-ID"),"keys",list(val))
    require(res.status==404 and before==state(),"baseline")
    print("after",state())
