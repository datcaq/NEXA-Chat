"""Contend on a separate HTTP-created room. Accept only legal serialized outcomes."""
from pathlib import Path
import threading
exec(Path(__file__).with_name("lifecycle.py").read_text().split("owner=active(one,a)")[0])
def request(p,method,path,actor,expected,body=None):
    try:
        p.request(method,path,expected[0],actor,body)
        return expected[0]
    except RuntimeError as error:
        for code in expected[1:]:
            if str(error).endswith("received "+str(code)):return code
        raise
def race(label,*actions):
    gate=threading.Barrier(len(actions),timeout=10)
    def run(fn):
        gate.wait()
        return fn()
    with ThreadPoolExecutor(len(actions)) as pool:
        result=list(pool.map(run,actions))
    print(label,result)
    return result
def getperiod():
    return active(two,b)["membershipPeriodId"]
owner=active(one,a)["membershipPeriodId"]
inv=invite()
result=race("invite/accept",lambda:request(one,"POST",room+"/invitations",a,[409],{"inviteeUserIds":[ids[1]]}),
    lambda:request(two,"POST","/api/v1/group-invitations/"+inv+"/accept",b,[200]))
period=getperiod()
for voluntary in [True,False]:
    pkt=payload(period)
    def terminate():
        if voluntary:return request(one,"POST",leave(period),b,[204])
        return request(one,"DELETE",remove(period),a,[204])
    with contextlib.closing(two.connect(b)) as ws:
        gen=two.frame(ws,"connection.ready")["connectionGeneration"]
        def subscribe():
            try:
                sub(two,b,gen)
                return 201
            except RuntimeError as error:
                if not str(error).endswith("received 404"): raise
                return 404
        result=race("SEND/HISTORY/SUBSCRIBE/"+("Leave" if voluntary else "Remove"),
            lambda:request(two,"POST",messages,b,[201,404],pkt),terminate,
            lambda:request(two,"GET",messages,b,[200,404]),subscribe)
        if result[3]==201:
            ws.settimeout(8)
            require(two.frame(ws,"subscription.retired")["membershipPeriodId"]==period,"race retirement")
    two.request("POST",messages,404,b,pkt)
    two.request("GET",messages,404,b)
    join()
    new=getperiod()
    require(period!=new,"same generation")
    period=new
transfer=room+"/ownership/"+str(uuid4())
target={"targetUserId":ids[1],"targetPeriodId":period}
result=race("transfer/leave",lambda:request(one,"PUT",transfer,a,[204,404],target),
    lambda:request(two,"POST",leave(period),b,[204,409]))
require(result in ([204,409],[404,204]),"transfer ordering")
if result[0]==204:
    two.request("PUT",room+"/ownership/"+str(uuid4()),204,b,{"targetUserId":ids[0],"targetPeriodId":owner})
else:
    join()
period=getperiod()
res=race("transfer/remove",lambda:request(one,"PUT",room+"/ownership/"+str(uuid4()),a,[204,404],dict(target,targetPeriodId=period)),
         lambda:request(two,"DELETE",remove(period),a,[204,403]))
require(res in ([204,403],[404,204]),"owner serialization")
if res[0]==204:
    two.request("PUT",room+"/ownership/"+str(uuid4()),204,b,{"targetUserId":ids[0],"targetPeriodId":owner})
else: join()
period=getperiod()
res=race("leave/remove",lambda:request(one,"POST",leave(period),b,[204,404]),
         lambda:request(two,"DELETE",remove(period),a,[204,404]))
require(sorted(res)==[204,404],"one retirement")
require(active(one,a)["role"]=="OWNER","owner retained")
print("PASS all race outcomes serialized")
docker("restart","db")
docker("restart","app","replica","legacy")
docker("up","-d","--wait","--wait-timeout","210")
require(two.recover(inbox,b),"session recovery")
two.request("GET",authority,404,b)
one.request("GET",messages,404,b)
with contextlib.closing(two.connect(b)) as ws:
    sub(two,b,two.frame(ws,"connection.ready")["connectionGeneration"],404)
clone="group_"+secrets.token_hex(6)
dump=docker("exec","-T","db","pg_dump","-U","nexa_staging","-Fc",DB)
docker("exec","-T","db","createdb","-U","nexa_staging",clone)
docker("exec","-T","db","pg_restore","-U","nexa_staging","--single-transaction","-d",clone,data=dump)
from uuid import UUID
statement="select count(*) from group_candidate_membership_periods where id='"+str(UUID(period))+"' and ended_at is not null"
require(sql(statement)==sql(statement,clone)=="1","retired after restore")
print("PASS restart and clone preserve retired period, HTTP and reconnect refused")
