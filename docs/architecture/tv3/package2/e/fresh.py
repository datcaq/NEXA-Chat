"""Exclusive disposable lab. No request can set a clock."""
from pathlib import Path
exec(Path(__file__).with_name("recovery.py").read_text().split("call=start()")[0])
assert config['services']['app']['environment']['NEXA_PACKAGE2_CALLS_BOUNDARY']=='true'
assert not config["services"]["db"].get("ports")
key=start()
A.op("OFFER",key); B.receive("OFFER",key)
B.op("ANSWER",key); A.receive("ANSWER",key)
sql("create table public.p2_probe_age(operation uuid primary key,age_us bigint not null check(age_us between 59999999 and 60000001))")
try:
    for src,dst in ((A,B),(B,A)):
        ops=[str(uuid4()) for _ in range(4)]
        for op,age in zip(ops,(60000000,60000001,59999999)):
            sql(f"insert into public.p2_probe_age values('{op}',{age})")
            src.op("ICE",key,op)
        assert dst.receive("ICE",key)["operationId"]==ops[2]
        src.op("ICE",key,ops[2])
        src.op("ICE",key,ops[3])
        assert dst.receive("ICE",key)["operationId"]==ops[3]
        print("PASS authenticated WSS",src.node.origin.port,"59999999us delivered once, 60000000us and 60000001us excluded")
finally:
    sql("drop table public.p2_probe_age")
A.op("HANGUP",key);B.receive("HANGUP",key)
A.ws.close();B.ws.close()
class Fresh(Side):
    def send(self,name,**fields):
        if name=="call.sync":fields["freshNegotiationV1"]=True
        super().send(name,**fields)
def pair():
    return Fresh(one,a,left["directAuthorityId"]),Fresh(two,b,right["directAuthorityId"])
A,B=pair()
for last in ("OFFER","ANSWER","ICE"):
    key=start()
    old=A.scope
    for x,y,kind in ((A,B,"OFFER"),(B,A,"ANSWER"),(A,B,"ICE")):
        x.op(kind,key); previous=y.receive(kind,key)
        if kind==last:break
    leave(A);leave(B)
    A=Fresh(two,a,left["directAuthorityId"])
    A.lease(key,404)
    B=Fresh(one,b,right["directAuthorityId"])
    check(B,key,"ACCEPTED")
    A.ws.send(json.dumps(dict(old,type="call.history")));A.recv("sync.error")
    A.op("ICE",key,expected="sync.error")
    A.op("OFFER",key)
    assert B.receive("OFFER",key)["revision"]>previous["revision"]
    B.op("ANSWER",key); A.receive("ANSWER",key)
    A.op("ICE",key); B.receive("ICE",key)
    B.op("HANGUP",key);A.receive("HANGUP",key)
    check(A,key,"ENDED")
    print("PASS bilateral fresh negotiation after",last,"no old generation or media events")
A.ws.close();B.ws.close()
