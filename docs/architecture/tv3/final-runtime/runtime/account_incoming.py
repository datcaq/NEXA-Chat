"""Disposable two-node serving test. No room subscriptions or sync requests."""
from pathlib import Path
import sys, websocket
port = int(sys.argv[2])
assert 1024 <= port <= 65533
src = Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split("def transmit():")[0].replace("36443,36444,36445", f"{port},{port+1},{port+2}"))
require(all(config["services"][node]["environment"].get("NEXA_PREMIUM_MESSAGE_INCOMING_ENABLED")=="true"
            for node in ("app","replica")), "dedicated incoming test stack only")
exec(src[src.index('groups="/api/v1/groups"'):src.index('period=group(one,a)')])
period=group(one,a)["membershipPeriod"]
def direct(key,status):
    one.request("POST",messages,status,a,dict(type="TEXT",clientMessageId=key,body="hint",
        replyToMessageId=None,attachmentIds=[]),{"X-Direct-Authority":left["directAuthorityId"]})
direct(str(uuid4()),201)
with contextlib.ExitStack() as stack:
    def connect(token):
        ws=websocket.create_connection("wss://"+two.origin.netloc+"/realtime",socket=two.tls(),
            timeout=9,subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+token})
        stack.callback(ws.close,timeout=1)
        require(ws.getsubprotocol()=="nexa.premium.v1","premium")
        return ws,two.frame(ws,"connection.ready")["connectionGeneration"]
    def silent(ws):
        ws.settimeout(1.6)
        try:
            ws.recv()
            raise AssertionError("unexpected event")
        except websocket.WebSocketTimeoutException:
            pass
        finally:
            ws.settimeout(9)
    sender,_=connect(a)
    outsider,_=connect(c)
    receiver,gen=connect(b)
    def expect(room_id):
        frame=two.frame(receiver,"message.incoming")
        require(frame==dict(type="message.incoming",schemaVersion=1,connectionGeneration=gen,
            recipientId=ids[1],senderId=ids[0],conversationId=room_id),"exact TV2 hint")
        rows=two.request("GET",inbox+"?filter=ALL&limit=100",200,b)["items"]
        require(any(row["conversationId"]==room_id and row["lastVisibleMessage"] for row in rows),"refetch")
    silent(receiver)
    key=str(uuid4())
    direct(key,201)
    expect(cid)
    print("PASS DIRECT cross-node hint and authorized Inbox")
    direct(key,200)
    silent(receiver)
    print("PASS no history replay or retry duplicate")
    one.request("POST",room+"/messages",201,a,{"membershipPeriodId":period,"clientMessageId":str(uuid4()),
                "messageType":"TEXT","body":"observed"})
    expect(gid)
    print("PASS GROUP cross-node hint and authorized Inbox")
    silent(sender)
    silent(outsider)
    print("PASS sender and unrelated account silent")
