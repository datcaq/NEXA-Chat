"""Bounded local cross-node check. Run after cross_node.py in the same disposable stack."""
from pathlib import Path
exec(Path(__file__).with_name("lifecycle.py").read_text().split("owner=active(one,a)")[0])
import websocket
# Supply an offer manually to observe the actual response headers without requiring an echo.
for node in (one,two):
    with contextlib.closing(websocket.create_connection("wss://"+node.origin.netloc+"/realtime",
            socket=node.tls(),timeout=10,suppress_origin=True,
            header={"Authorization":"Bearer "+a,"Sec-WebSocket-Protocol":"nexa.premium.v1"})) as check:
        require(not check.getheaders().get("sec-websocket-protocol"),"unapproved protocol selected")
        require(node.frame(check,"connection.ready")["authenticatedUserId"]==ids[0],"legacy fallback")
print("PASS official protocol not echoed, authenticated legacy fallback on both nodes")
join()
primary=gid
owner=active(one,a)["membershipPeriodId"]
peer=active(two,b)["membershipPeriodId"]
other=one.request("POST",groups,201,a,{"name":"Relay second","inviteeUserIds":[]},
                  {"Idempotency-Key":str(uuid4())})["group"]["conversation"]["id"]
other_room=groups+"/"+other
inv=one.request("POST",other_room+"/invitations",200,a,{"inviteeUserIds":[ids[1]]})[0]["id"]
respond(inv)
other_owner=one.request("GET",other_room+"/membership-authority",200,a)["membershipPeriodId"]

def subscribe(room_id,gen):
    return two.request("POST","/realtime/subscriptions",201,b,{"conversationId":room_id},
        {"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})["subscriptionId"]

with contextlib.closing(two.connect(b)) as socket:
    generation=two.frame(socket,"connection.ready")["connectionGeneration"]
    socket.settimeout(15)
    first=subscribe(primary,generation)
    second=subscribe(other,generation)
    started=time.monotonic()
    packets=[payload(owner) for _ in range(20)]
    with ThreadPoolExecutor(3) as pool:
        batch=list(pool.map(lambda data:one.request("POST",messages,201,a,data),packets))
    one.request("POST",messages,200,a,packets[0])
    extra=one.request("POST",other_room+"/messages",201,a,payload(other_owner))
    received={first:[],second:[]}
    for _ in range(21):
        event=two.frame(socket,"group.message.live")
        require(event["connectionGeneration"]==generation,"generation")
        received[event["subscriptionId"]].append(event["payload"]["messageId"])
    require(received[first]==[x["messageId"] for x in sorted(batch,key=lambda x:int(x["serverSequence"]))],"ordered unique")
    require(received[second]==[extra["messageId"]],"other room")
    print("PASS two subscriptions, 20 ordered unique messages + replay + second room, elapsed ms",round((time.monotonic()-started)*1000))
    one.request("DELETE",remove(peer),204,a)
    require(two.frame(socket,"subscription.retired")["subscriptionId"]==first,"retired only primary")
    extra=one.request("POST",other_room+"/messages",201,a,payload(other_owner))
    require(two.frame(socket,"group.message.live")["payload"]["messageId"]==extra["messageId"],"second remains")
with contextlib.closing(two.connect(b)) as socket:
    fresh=two.frame(socket,"connection.ready")["connectionGeneration"]
    require(fresh!=generation,"generation replacement")
    latest=subscribe(other,fresh)
    extra=one.request("POST",other_room+"/messages",201,a,payload(other_owner))
    socket.settimeout(12)
    event=two.frame(socket,"group.message.live")
    require(event["subscriptionId"]==latest and event["payload"]["messageId"]==extra["messageId"],"new binding")
    print("PASS independent retirement, generation replacement and delivery")
