"""Only pre-offer reconciliation on a new authenticated channel, never media replay."""
from pathlib import Path
exec(Path(__file__).with_name("relay.py").read_text().split("for x,y in [(A,B)")[0])
def start():
    key=str(uuid4())
    A.op("INVITE",key)
    B.receive("INVITE",key)
    B.op("ACCEPT",key)
    A.receive("ACCEPT",key)
    return key
def leave(side):
    gen=side.scope["connectionGeneration"]
    side.ws.close()
    end=time.monotonic()+6
    while sql(f"select count(*) from p2_call_channel where generation='{gen}' and disconnected_at is not null")!="1":
        assert time.monotonic()<end
        time.sleep(.15)
def check(side,key,state):
    side.send("call.history")
    data=side.recv("call.history")["items"]
    assert [(row["callId"],row["state"]) for row in data if row["callId"]==key]==[(key,state)]
call=start()
old=A.scope
leave(A)
if "--restart" in sys.argv:
    assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_ISOLATED"]=="true"
    assert not config["services"]["db"].get("ports")
    docker("restart","app")
A=Side(two,a,left["directAuthorityId"])
A.ws.send(json.dumps(dict(old,type="call.history")))
A.recv("sync.error")
check(A,call,"ACCEPTED")
A.op("OFFER",call)
B.receive("OFFER",call)
leave(A)
if "--restart" in sys.argv:
    docker("up","-d","--wait","--wait-timeout","150","app")
    print("PASS original replica restarted and healthy")
A=Side(one,a,left["directAuthorityId"])
check(A,call,"FAILED")
A.lease(call,404)
A.op("OFFER",call,expected="sync.error")
print("PASS cross-node same-session recovery before OFFER, old generation denied, media negotiation retired")
key=start()
leave(B)
assert sql(f"""update p2_call_channel set disconnected_at=clock_timestamp()-interval '61 seconds'
    where generation='{B.scope["connectionGeneration"]}' returning 1""")=="1"
B=Side(two,b,right["directAuthorityId"])
check(B,key,"FAILED")
B.lease(key,404)
assert sql("select count(*) from p2_call where ended is null")=="0"
print("PASS recovery deadline, no duplicate or active call")
A.ws.close();B.ws.close()
