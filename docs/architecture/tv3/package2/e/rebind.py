"""Post-upgrade opt-in negative checks on a disposable paired instance."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
exec(Path(__file__).with_name("bridge.py").read_text().split("A=Fresh(one")[0])
def begin():
    global A,B
    A=Fresh(one,a,left["directAuthorityId"])
    B=Fresh(two,b,right["directAuthorityId"])
    key=start()
    A.op("OFFER",key);B.receive("OFFER",key)
    B.op("ANSWER",key);A.receive("ANSWER",key)
    leave(A);leave(B)
    return key
def verify_fail(key,user):
    X=Fresh(two,user,left["directAuthorityId"])
    Y=Fresh(one,b,right["directAuthorityId"])
    X.lease(key,404);Y.lease(key,404)
    check(Y,key,"FAILED")
    X.ws.close();Y.ws.close()
key=begin()
number,pw=next(iter(credentials.items()))
other=two.request("POST","/api/v1/auth/login",200,body={"phoneE164":number,"password":pw})
assert other["sessionId"]!=login[0]["sessionId"]
verify_fail(key,other["accessToken"])
print("PASS replacement account session rejected")
key=begin()
assert sql(f"update p2_call_channel set disconnected_at=clock_timestamp()-interval '61 seconds' where generation='{A.scope['connectionGeneration']}' returning 1")=="1"
verify_fail(key,a)
print("PASS started negotiation recovery deadline")
key=begin()
gate=Barrier(2)
def rebind(node,user,scope):
    gate.wait(timeout=6)
    return Fresh(node,user,scope)
with ThreadPoolExecutor(2) as pool:
    x=pool.submit(rebind,two,a,left["directAuthorityId"])
    y=pool.submit(rebind,one,b,right["directAuthorityId"])
    A,B=x.result(),y.result()
check(A,key,"ACCEPTED")
assert sql("select count(*) from p2_call where ended is null")=="1"
A.op("OFFER",key);B.receive("OFFER",key)
A.op("HANGUP",key);B.receive("HANGUP",key)
leave(A);leave(B)
A=Fresh(one,a,left["directAuthorityId"]);B=Fresh(two,b,right["directAuthorityId"])
check(B,key,"ENDED")
A.lease(key,404)
A.ws.close();B.ws.close()
print("PASS simultaneous reconnect, one active call, terminal stays terminal")
key=begin()
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[0]["refreshToken"]})
two.request("GET","/api/v1/users/me",401,a)
B=Fresh(two,b,right["directAuthorityId"])
B.lease(key,404)
B.ws.close()
print("PASS logout during reconnect denies both session and peer lease")
