"""Exercise both directions after the lifecycle and rejoin regression."""
from pathlib import Path
import sys
sys.argv.append("--cross")
exec(Path(__file__).with_name("lifecycle.py").read_text())
for sender,receiver,user,peer,period in [(two,one,b,a,p3),(one,two,a,b,owner)]:
    with contextlib.closing(receiver.connect(peer)) as ws:
        gen=receiver.frame(ws,"connection.ready")["connectionGeneration"]
        sid=sub(receiver,peer,gen)["subscriptionId"]
        ws.settimeout(10)
        receiver.request("GET",messages,200,peer)
        packets=[payload(period) for _ in range(4)]
        committed=[sender.request("POST",messages,201,user,item) for item in packets]
        sender.request("POST",messages,200,user,packets[0])
        for ack in committed:
            event=receiver.frame(ws,"group.message.live")
            require(event["subscriptionId"]==sid and event["connectionGeneration"]==gen,"binding")
            for key in ("messageId","serverSequence"):
                require(event["payload"][key]==ack[key],"ordered LIVE "+key)
        history=receiver.request("GET",messages,200,peer)["items"]
        for ack in committed:
            require(sum(x["messageId"]==ack["messageId"] and x["serverSequence"]==ack["serverSequence"]
                        for x in history)==1,"canonical HISTORY")
        print("PASS cross-node burst", "B>A" if user==b else "A>B", [x["serverSequence"] for x in committed])

with contextlib.closing(two.connect(b)) as ws:
    generation=two.frame(ws,"connection.ready")["connectionGeneration"]
    sub(two,b,generation)
    ws.settimeout(12)
    with ThreadPoolExecutor(2) as pool:
        results=list(pool.map(lambda node:send(node,a,owner),[one,two]))
    expected=sorted(results,key=lambda x:int(x["serverSequence"]))
    for ack in expected:
        live=two.frame(ws,"group.message.live")["payload"]
        require(live["messageId"]==ack["messageId"] and live["serverSequence"]==ack["serverSequence"],"race")
    print("PASS concurrent two-publisher order", [x["serverSequence"] for x in expected])
docker("restart","db")
docker("restart","app","replica","legacy")
docker("up","-d","--wait","--wait-timeout","200")
require(two.recover(inbox,b),"session recovery")
with contextlib.closing(two.connect(b)) as ws:
    new=two.frame(ws,"connection.ready")["connectionGeneration"]
    require(new!=generation,"fresh socket")
    sub(two,b,new)
    history=two.request("GET",messages,200,b)["items"]
    require(all(any(row["messageId"]==ack["messageId"] for row in history) for ack in expected),"restart catch-up")
    ack=send(one,a,owner)
    ws.settimeout(10)
    require(two.frame(ws,"group.message.live")["payload"]["messageId"]==ack["messageId"],"post restart LIVE")
    print("PASS restart, history reconciliation, new generation LIVE")
