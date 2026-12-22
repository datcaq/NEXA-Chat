"""Private two-node GROUP ledger retirement without pre-issuing an SFU admission."""
from pathlib import Path
import websocket,time
exec(Path(__file__).with_name("automatic.py").read_text().split("invite=dict")[0])
registry=json.loads(Path(__file__).parents[1].joinpath("registry.json").read_text())
for node in (legacy,one,two):
    assert node.request("GET",caps,200,a)["capabilities"]==registry["discovered"][node.origin.netloc]
for node in ("app","replica"):
    env=config["services"][node]["environment"]
    assert env["NEXA_PACKAGE2_ISOLATED"]=="true"
    assert all(env[key]=="true" for key in registry["isolatedOptIn"]["modules"].values())
print("PASS capability registry, isolated module configuration")
def login_again(index,node):
    phone,pw=list(credentials.items())[index]
    return node.request("POST","/api/v1/auth/login",200,body={"phoneE164":phone,"password":pw})
def mutate(node,token,h,kind,key=None,op=None,code=200):
    return node.request("POST",path,code,token,dict(operationId=op or str(uuid4()),callId=key,
                        action=kind,mode="VOICE"),h)
def begin():
    key=mutate(one,a,ha,"INVITE")["callId"]
    assert mutate(two,b,hb,"JOIN",key)["state"]=="ACCEPTED"
    return key
def slots(key):
    return sql(f"select c.state,count(*) filter(where p.departed is null) from p2_call c join p2_participant p on p.call_id=c.id where c.id='{key}' group by c.state")
key=begin()
assert slots(key)=="ACCEPTED|2"
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[0]["refreshToken"]})
next_call=mutate(two,b,hb,"INVITE")["callId"]
assert slots(key)=="ENDED|0"
op=str(uuid4())
assert mutate(two,b,hb,"CANCEL",next_call,op)==mutate(one,b,hb,"CANCEL",next_call,op)
print("PASS host logout, immediate reuse and duplicate terminal")
a=login_again(0,one)["accessToken"]
key=begin()
two.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[1]["refreshToken"]})
b=login_again(1,two)["accessToken"]
assert one.request("GET",path,200,a,headers=ha)["state"]=="ACCEPTED"
for _ in range(30):
    if slots(key)=="ACCEPTED|1":break
    time.sleep(.2)
assert slots(key)=="ACCEPTED|1"
mutate(two,b,hb,"INVITE",code=409)
mutate(one,a,ha,"HANGUP",key)
assert slots(key)=="ENDED|0"
print("PASS participant logout preserves active host and legitimate 409")
key=begin()
one.request("DELETE",room+"/members/"+ids[1]+"/periods/"+hb["X-Membership-Period"],204,a)
two.request("GET",path,404,b,headers=hb)
for _ in range(30):
    if slots(key)=="ACCEPTED|1":break
    time.sleep(.2)
assert slots(key)=="ACCEPTED|1"
two.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=owner)
assert slots(key)=="ENDED|0"
print("PASS membership removal and disband")
vectors=[]
exec("class Side:"+Path(__file__).with_name("relay.py").read_text().split("class Side:")[1].split("A=Side(one")[0])
A=Side(one,a,left["directAuthorityId"])
B=Side(two,b,right["directAuthorityId"])
k=str(uuid4())
A.op("INVITE",k);B.receive("INVITE",k)
B.op("REJECT",k);A.receive("REJECT",k)
A.ws.close();B.ws.close()
print("PASS DIRECT immediately after GROUP on reused lab")
