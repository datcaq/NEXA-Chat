"""Last probe only. Retires A/B authority in the disposable lab."""
from pathlib import Path
exec(Path(__file__).with_name("relay.py").read_text().split("for x,y in [(A,B)")[0])
one.request("POST","/realtime/subscriptions",404,c,{"conversationId":cid},
    {"X-Realtime-Connection":A.scope["connectionGeneration"]})
key=str(uuid4())
A.op("INVITE",key)
B.receive("INVITE",key)
B.op("ACCEPT",key)
A.receive("ACCEPT",key)
A.lease(key)
one.request("PUT","/api/v1/users/me/blocks/"+ids[1],204,a)
for side in (A,B):
    print("checking retirement on",side.node.origin.port)
    side.lease(key,404)
    retired=side.recv("subscription.retired")
    assert retired["subscriptionId"]==side.scope["subscriptionId"]
    side.ws.close()
deadline=time.monotonic()+18
while sql(f"select state from p2_call where id='{key}'")!="FAILED":
    assert time.monotonic()<deadline
    time.sleep(.25)
print("PASS unauthorized C, block retires both subscriptions, denies both leases and releases call")
