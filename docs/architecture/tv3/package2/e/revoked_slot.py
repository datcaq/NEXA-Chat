"""Private stack only. Verify revoked sessions cannot keep a reconnect reservation."""
from pathlib import Path
exec(Path(__file__).with_name("relay.py").read_text().split("for x,y in [(A,B)")[0])
exec(src[src.index('groups="/api/v1/groups"'):src.index('\njoin()')])
join()
path=room+"/calls"
member=group(two,b)
headers={"X-Membership-Period":member["membershipPeriod"], "X-Visibility-Revision":str(member["visibilityRevision"])}
phone,pw=list(credentials.items())[1]
new=two.request("POST","/api/v1/auth/login",200,body={"phoneE164":phone,"password":pw})
assert new["sessionId"]!=login[1]["sessionId"]
key=str(uuid4())
A.op("INVITE",key)
B.receive("INVITE",key)
B.op("ACCEPT",key)
A.receive("ACCEPT",key)
def witness():
    value=sql(f"""select json_build_object('state',c.state,'phase',r.phase,'revoked',s.revoked_at is not null,
       'occupied',p.departed is null,'disconnected',h.disconnected_at is not null,
       'inWindow',h.disconnected_at>clock_timestamp()-interval '60 seconds') from p2_call c
       join p2_call_route r on r.call_id=c.id join p2_participant p on p.call_id=c.id and p.actor=r.peer
       join nexa_auth_candidate.sessions s on s.id=p.session_id
       left join p2_call_channel h on h.generation=r.peer_gen where c.id='{key}'""")
    print(value,flush=True)
    return json.loads(value)
def invite(code):
    return two.request("POST",path,code,new["accessToken"],dict(operationId=str(uuid4()),callId=None,action="INVITE",mode="VOICE"),headers)
B.ws.close()
for _ in range(20):
    if witness()['disconnected']:break
    time.sleep(.1)
assert witness()['inWindow']
invite(409)
assert witness()['occupied']
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[1]["refreshToken"]})
assert witness()['revoked']
try:
    group_call=invite(200)
finally:
    result=witness()
    A.ws.close()
assert result['state']=='FAILED' and not result['occupied']
two.request("POST",path,200,new["accessToken"],dict(operationId=str(uuid4()),callId=group_call["callId"],action="CANCEL",mode="VOICE"),headers)
print("PASS valid disconnect reserved, revoked peer released immediately")
