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
