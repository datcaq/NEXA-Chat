"""Use last on a private lab. Creates a separate B/C conversation and retires A/B."""
from pathlib import Path
exec(Path(__file__).with_name("incoming.py").read_text().split("exec(src[src.index")[0])
assert not config["services"]["db"].get("ports")
# User C is discoverable on the disposable fixture only. Friendship goes through real requests.
sql(f"""insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
        values('{ids[2]}',true) on conflict(user_id) do update set discoverable=true""")
rid=str(uuid4())
legacy.request("POST",CONTACTS+"/friend-requests",200,b,{"recipientId":ids[2],"operationId":rid})
legacy.request("POST",CONTACTS+"/friend-requests/"+rid+"/accept",200,c)
other=legacy.request("POST",DIRECT+"/direct",201,b,{"peerUserId":ids[2]})
A=Side(one,a,left["directAuthorityId"])
old,oldgen=fg(one,b)
phone,pw=list(credentials.items())[1]
login2=two.request("POST","/api/v1/auth/login",200,body={"phoneE164":phone,"password":pw})
token=login2["accessToken"]
B,g=fg(two,token)
two.request("POST","/realtime/subscriptions",201,token,{"conversationId":other["id"]},
    {"X-Realtime-Connection":g,"X-Nexa-Retirement":"1"})
key=str(uuid4())
A.op("INVITE",key)
original=json.loads(B.recv())
assert original["callId"]==key and original["conversationId"]==cid and original["connectionGeneration"]==g
silent(old)
B.close()
B,current=fg(one,token)
assert current!=g
replay=json.loads(B.recv())
assert replay==dict(original,connectionGeneration=current)
one.request("POST","/realtime/subscriptions",404,token,{"conversationId":cid},{"X-Realtime-Connection":g})
A.op("CANCEL",key)
assert json.loads(B.recv())["kind"]=="CANCEL"
print("PASS different DIRECT, one session only, same event after reconnect, stale generation rejected")
old.close()
key=str(uuid4())
A.op("INVITE",key)
assert json.loads(B.recv())["callId"]==key
time.sleep(31)
A.send("call.history")
row=next(r for r in A.recv("call.history")["items"] if r["callId"]==key)
assert row['state']=='MISSED'
print("PASS foreground timeout to MISSED")
key=str(uuid4())
A.op("INVITE",key)
assert json.loads(B.recv())["callId"]==key
two.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login2["refreshToken"]})
for _ in range(32):
    if sql(f"select state from p2_call where id='{key}'")=="FAILED":break
    time.sleep(.2)
assert sql(f"select state from p2_call where id='{key}'")=="FAILED"
B.close()
B,g=fg(two,b)
key=str(uuid4())
A.op("INVITE",key)
assert json.loads(B.recv())["callId"]==key
two.request("PUT","/api/v1/users/me/blocks/"+ids[0],204,b)
two.request("POST","/realtime/subscriptions",404,b,{"conversationId":cid},{"X-Realtime-Connection":g})
A.lease(key,404)
silent(B)
A.ws.close()
B.close()
print("PASS revoked destination and block prevent binding, lease and further incoming")
