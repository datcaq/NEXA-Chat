"""Cross-room busy, same-account second session and invitation retirement in the disposable SFU profile."""
from pathlib import Path
exec(Path(__file__).with_name("automatic.py").read_text().split("invite=dict")[0])
def command(action,call=None):
    return dict(operationId=str(uuid4()),callId=call,action=action,mode="VOICE")

# B is occupied in another room, not a participant of A's call.
second=two.request("POST",groups,201,b,{"name":"Other QA","inviteeUserIds":[]},
                   {"Idempotency-Key":str(uuid4())})["group"]["conversation"]["id"]
other=groups+"/"+second+"/calls"
row=next(x for x in two.request("GET",inbox+"?filter=GROUP",200,b)["items"] if x["conversationId"]==second)
other_headers={"X-Membership-Period":row["membershipPeriod"],"X-Visibility-Revision":str(row["visibilityRevision"])}
occupied=two.request("POST",other,200,b,command("INVITE"),other_headers)
first=one.request("POST",path,200,a,command("INVITE"),ha)
call=first["callId"]
phone,pw=list(credentials.items())[1]
extra=two.request("POST","/api/v1/auth/login",200,body={"phoneE164":phone,"password":pw})
assert extra["sessionId"]!=login[1]["sessionId"]
for account in (b,extra["accessToken"]):
    two.request("POST",path,409,account,command("JOIN",call),hb)
    assert one.request("GET",path,200,a,headers=ha)==dict(first,mode="VOICE")
two.request("POST",other,200,b,command("CANCEL",occupied["callId"]),other_headers)
assert two.request("POST",path,200,b,command("JOIN",call),hb)["state"]=="ACCEPTED"
one.request("GET",path,404,extra["accessToken"],headers=hb)
one.request("POST",path+"/"+call+"/admission",404,extra["accessToken"],headers=hb)
print("PASS GROUP participant busy on two sessions, rollback, authorized retry after release")
two.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[0]["refreshToken"]})
one.request("GET",path,401,a,headers=ha)
two.request("GET",path,404,b,headers=hb)
print("PASS revoked initiator retires visibility on both replicas")
