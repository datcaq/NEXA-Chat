"""After public_receipts.py, reconcile on one negotiated socket per node."""
import websocket
from pathlib import Path
src=Path(__file__).with_name("public_receipts.py").read_text()
exec(src.split("mid=send(one)")[0])
for node in (one,two):
    with contextlib.closing(websocket.create_connection("wss://"+node.origin.netloc+"/realtime",socket=node.tls(),
            timeout=12,subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+b})) as ws:
        require(ws.getsubprotocol()=="nexa.premium.v1","protocol")
        gen=node.frame(ws,"connection.ready")["connectionGeneration"]
        sub=node.request("POST","/realtime/subscriptions",201,b,{"conversationId":cid},{"X-Realtime-Connection":gen})
        scopeFields=dict(conversationId=cid,lineage=reader["X-Direct-Authority"],visibilityRevision=reader["X-Visibility-Revision"])
        seen=set()
        for attempt in (0,1):
            ws.send(json.dumps(dict(scopeFields,type="premium.sync",afterRead="0",afterDelivery="0")))
            ws.send(json.dumps(dict(scopeFields,type="timeline.sync",afterSequence="0")))
            kinds=set()
            for _ in range(15):
                data=json.loads(ws.recv())
                require(all(data[k]==v for k,v in scopeFields.items()),"wrong authority")
                if data.get("type")=="timeline.page":
                    require(data["subscriptionId"]==sub["subscriptionId"] and data["connectionGeneration"]==gen,"generation")
                    break
                require(data["eventId"] not in seen,"duplicate")
                seen.add(data["eventId"])
                kinds.add(data["kind"])
            else: raise AssertionError("no replay")
            require(kinds==(set() if attempt else {"READ_ADVANCED","SUMMARY_CHANGED","DELIVERY_CONFIRMED"}),"receipt event reconciliation")
        print("PASS",node.origin.port,"negotiated receipt, read and summary reconciliation, repeat deduplication")
