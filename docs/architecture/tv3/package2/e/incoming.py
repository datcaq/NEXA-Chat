"""Real TLS two-node foreground acceptance. Existing subscription is required only after incoming."""
from pathlib import Path
import json,jsonschema
schema=json.loads(Path(__file__).with_name('signaling.schema.json').read_text())
validator=jsonschema.Draft202012Validator(schema,format_checker=jsonschema.FormatChecker())
exec(Path(__file__).with_name("relay.py").read_text().split("A=Side(one")[0])
def fg(node,user):
    ws=websocket.create_connection("wss://"+node.origin.netloc+"/realtime",socket=node.tls(),
        timeout=10,subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+user})
    gen=node.frame(ws,"connection.ready")["connectionGeneration"]
    return ws,gen

def bind(node,user,grant,ws,gen):
    ch=object.__new__(Side)
    ch.node,ch.user,ch.ws=node,user,ws
    sid=node.request("POST","/realtime/subscriptions",201,user,{"conversationId":cid},
         {"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})["subscriptionId"]
    ch.scope=dict(conversationId=cid,authorityId=grant,connectionGeneration=gen,subscriptionId=sid)
    ch.send("call.sync")
    ch.recv("call.ready")
    return ch

def silent(ws):
    ws.settimeout(2)
    try:
        ws.recv()
        raise AssertionError("unexpected frame")
    except websocket.WebSocketTimeoutException:
        pass
    finally:ws.settimeout(10)

def start(node,other,action,group=False):
    A=Side(node,a,left["directAuthorityId"])
    C,_=fg(other,c)
    B,gen=fg(other,b)
    if group:
        other.request("POST","/realtime/subscriptions",201,b,{"conversationId":gid},
             {"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})
    key,op=str(uuid4()),str(uuid4())
    ack=A.op("INVITE",key,op)
    assert A.op("INVITE",key,op)==ack
    event=json.loads(B.recv())
    assert event["type"]=="call.incoming" and event["kind"]=="INVITE" and event["callId"]==key
    assert event["sender"]==ids[0] and event["operationId"]==op and event["conversationId"]==cid
    assert event["connectionGeneration"]==gen and event["authorityId"]==right["directAuthorityId"]
    validator.validate(event)
    assert event["revision"]==1 and datetime.fromisoformat(event["expiresAt"]).timestamp()>time.time()
    assert sql(f"select count(*) from p2_call_event where call_id='{key}' and kind='INVITE'")=="1"
    silent(C);silent(B)
    C.close()
    if action=="CANCEL":
        A.op("CANCEL",key)
        terminal=json.loads(B.recv())
        validator.validate(terminal)
        assert terminal["revision"]==2 and terminal["expiresAt"]==event["expiresAt"]
        assert terminal["kind"]=="CANCEL" and terminal["callId"]==key
        (root/"incoming.json").write_text(json.dumps([event,terminal],indent=2))
    else:
        target=bind(other,b,right["directAuthorityId"],B,gen)
        target.op(action,key)
        A.receive(action,key)
        if action=="ACCEPT":
            A.op("OFFER",key)
            target.receive("OFFER",key)
            target.op("ANSWER",key)
            A.receive("ANSWER",key)
            A.op("ICE",key)
            target.receive("ICE",key)
            A.lease(key)
            A.op("HANGUP",key)
            target.receive("HANGUP",key)
    B.close(); A.ws.close()
    print("PASS",node.origin.port,other.origin.port,action,"other GROUP",group,"retry, C denied")

exec(src[src.index('groups="/api/v1/groups"'):src.index('\njoin()')])
join()
start(one,two,"ACCEPT",True)
start(two,one,"REJECT")
start(one,one,"CANCEL")
