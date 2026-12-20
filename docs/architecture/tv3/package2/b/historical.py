"""Last A/B check only. Advance the isolated fixture's grace window without erasing data."""
from pathlib import Path
import http.client
exec(Path(__file__).parents[1].joinpath("c/closure.py").read_text().split("pending=one.request")[0])
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_ACCOUNTS_ENABLED"]=="true"
assert not config["services"]["db"].get("ports")
join()
msg=two.request("POST",room+"/messages",201,b,dict(membershipPeriodId=group(two,b)["membershipPeriod"],clientMessageId=str(uuid4()),messageType="TEXT",body="retained"))
g=group(one,a)
def history():
    with contextlib.closing(http.client.HTTPSConnection(one.origin.hostname,one.origin.port)) as conn:
        conn.sock=one.tls()
        conn.request("GET",room+"/messages",headers={"Authorization":"Bearer "+a,"X-Membership-Period":g["membershipPeriod"],"X-Visibility-Revision":str(g["visibilityRevision"]),"X-Deleted-Author-Projection":"1"})
        res=conn.getresponse()
        assert res.status==200,res.status
        assert json.loads(res.read())["items"][0]["messageId"]==msg["messageId"]
        return res.getheader("X-Deleted-Author-Messages")
assert not history()
api="/api/v1/"
one.request("POST",api+"users/me/deletion-requests",400,a,dict(password=list(credentials.values())[0],operationId=str(uuid4()),confirmed=True))
extra=one.request("POST",groups,201,a,{"name":"retirement fixture","inviteeUserIds":[]},{"Idempotency-Key":str(uuid4())})["group"]["conversation"]["id"]
inv=one.request("POST",groups+"/"+extra+"/invitations",200,a,{"inviteeUserIds":[ids[1]]})[0]["id"]
req=one.request("POST",api+"message-requests",200,c,dict(operationId=str(uuid4()),recipientId=ids[1]))
assert req["status"]=="PENDING"
qr=two.request("POST",api+"identity-codes",200,b)
two.request("POST",api+"users/me/phone/request",202,b,dict(phone="+12025550159",password=list(credentials.values())[1]))
assert sql(f"select count(*) from p2_account_challenge where actor='{ids[1]}'")=="1"
op=str(uuid4())
two.request("POST","/api/v1/users/me/deletion-requests",202,b,dict(password=list(credentials.values())[1],operationId=op,confirmed=True))
one.request("GET","/api/v1/users/me",401,b)
assert not history()
one.request("POST",api+"identity-codes/verify",404,a,dict(opaque=qr["opaque"]))
assert sql(f"select retired from p2_message_requests where request_id='{req['id']}'")=="t"
assert sql(f"select status from group_invitations where id='{inv}'")=="CANCELLED"
assert sql(f"select count(*) from p2_account_challenge where actor='{ids[1]}'")=="0"
assert sql(f"select count(*) from nexa_auth_candidate.sessions where user_id='{ids[1]}' and revoked_at is null")=="0"
print("PASS OWNER guard and retirement of pending requests, invitations, sessions, QR and verification")
assert sql(f"update p2_account_grace set started_at=started_at-interval '31 days',due_at=due_at-interval '31 days' where actor='{ids[1]}' and state='PENDING' returning 1")=="1"
end=time.monotonic()+75
while sql(f"select state from p2_account_grace where actor='{ids[1]}'")!="FINALIZED":
    assert time.monotonic()<end
    time.sleep(1)
one.request("POST",api+"auth/deletion/cancel",400,body=dict(operationId=op,phone=list(credentials)[1],password=list(credentials.values())[1]))
assert history()==msg["messageId"]
print("PASS pending vs finalized historical author marker, retained message, old session revoked")
