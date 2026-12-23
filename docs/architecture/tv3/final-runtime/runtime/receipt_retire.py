from pathlib import Path
src=Path(__file__).with_name("public_receipts.py").read_text()
exec(src.split("mid=send(one)")[0])
mid=send(one)
url=messages+"/"+mid
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[1]["refreshToken"]})
two.request("PUT",url+"/delivery",401,b,headers=reader)
require(state(one,mid)["deliveredAt"] is None,"retired delivery")
with contextlib.closing(two.connect(a)) as ws:
    ready=two.frame(ws,"connection.ready")
    sub=two.request("POST","/realtime/subscriptions",201,a,{"conversationId":cid},
        {"X-Realtime-Connection":ready["connectionGeneration"],"X-Nexa-Retirement":"1"})
    one.request("PUT","/api/v1/users/me/blocks/"+ids[1],204,a)
    ws.settimeout(8)
    event=two.frame(ws,"subscription.retired")
    require(event["subscriptionId"]==sub["subscriptionId"],"wrong retirement")
    two.request("GET",url+"/receipt",404,a,headers=sender)
    one.request("GET",messages,404,a,headers=sender)
print("PASS logout rejects ACK, block retires remote subscription and conceals evidence")
