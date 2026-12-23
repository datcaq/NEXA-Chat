"""Two independent verified TLS connections; check both linearization orders."""
from pathlib import Path
import http.client
from threading import Barrier
exec(Path(__file__).with_name("closure.py").read_text().split("legacy.request")[0])

def race(*operations):
    start=Barrier(2,timeout=10)
    def send(op):
        node,verb,path,token,headers,body=op
        with contextlib.closing(http.client.HTTPSConnection(node.origin.hostname,node.origin.port)) as conn:
            conn.sock=node.tls()
            start.wait()
            conn.request(verb,path,None if body is None else json.dumps(body),
                         {"Authorization":"Bearer "+token,"Content-Type":"application/json",**headers})
            response=conn.getresponse()
            response.read()
            return response.status
    with ThreadPoolExecutor(2) as pool:
        return tuple(pool.map(send,operations))

result=race((one,"DELETE",url,a,owner,None),
            (two,"POST","/api/v1/group-invitations/"+pending+"/accept",b,{},None))
state=sql(f"select status from group_invitations where id='{pending}'")
print("cancel/accept",result,state)
assert (result,state) in [((204,409),"CANCELLED"),((409,200),"ACCEPTED")]
count=sql(f"select count(*) from group_candidate_membership_periods where conversation_id='{gid}' and ended_at is null")
assert count==("1" if state=="CANCELLED" else "2")
if state=="CANCELLED": join()
period=group(two,b)["membershipPeriod"]
msg={"membershipPeriodId":period,"clientMessageId":str(uuid4()),"messageType":"TEXT","body":"race"}
result=race((one,"PUT",room+"/disband/"+str(uuid4()),a,owner,None),
            (two,"POST",room+"/messages",b,{},msg))
count=sql(f"select count(*) from group_candidate_text_messages where conversation_id='{gid}'")
print("disband/send",result,count)
assert (result,count) in [((204,201),"1"),((204,404),"0")]
assert sql(f"select count(*) from group_candidate_membership_periods where conversation_id='{gid}' and ended_at is null")=="0"
two.request("POST",room+"/messages",404,b,dict(msg,clientMessageId=str(uuid4())))
print("PASS cancel/accept and disband/send database consistency")
