"""Two-node signaling and persistent lease charge witness only. No media claims."""
from pathlib import Path
exec(Path(__file__).with_name("bridge.py").read_text().split("previous=None")[0])
def negotiate():
    for x,y,kind in [(A,B,"OFFER"),(B,A,"ANSWER"),(A,B,"ICE"),(B,A,"ICE")]:
        x.op(kind,key)
        y.receive(kind,key)
def facts(side):
    role="caller" if side is A else "peer"
    row=sql(f"""select c.state,r.xmin::text,h.generation='{side.scope['connectionGeneration']}',
      h.subscription='{side.scope['subscriptionId']}',h.lineage=r.{role}_grant,
      s.revoked_at is null and s.absolute_expires_at>clock_timestamp(),
      extract(epoch from clock_timestamp()-r.{role}_lease)
      from p2_call_route r join p2_call c on c.id=r.call_id
      join p2_call_channel h on h.room=c.room and h.actor=r.{role}
      join nexa_auth_candidate.sessions s on s.id=r.{role}_sid
      where c.id='{key}'""").split("|")
    print(role,*row)
    assert row[0]=="ACCEPTED" and row[2:6]==["t"]*4
    age=float(row[6])
    assert age>=0
    return age
def eligible(side):
    end=time.monotonic()+7
    age=facts(side)
    if age<=5:time.sleep(5.05-age)
    assert time.monotonic()<end and facts(side)>5
negotiate()
for side in (A,B):side.lease(key)
for side in (A,B):
    eligible(side)
    side.lease(key)
old=(A,B)
interrupt()
A=Fresh(two,a,left["directAuthorityId"])
B=Fresh(one,b,right["directAuthorityId"])
check(A,key,"ACCEPTED")
for prev,side in zip(old,(A,B)):
    assert prev.scope["connectionGeneration"]!=side.scope["connectionGeneration"]
    prev.lease(key,404)
    prev.ws.close()
    if facts(side)<4.2:
        side.lease(key,404)
        facts(side)
        print("fresh early 404")
for side in (A,B):
    eligible(side)
    side.lease(key)
negotiate()
A.op("HANGUP",key)
B.receive("HANGUP",key)
B.lease(key,404)
print("PASS proxy restart, previous denied, fresh lease and SDP/ICE, terminal denied")
