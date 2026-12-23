"""Run once on isolated Package 2 before C blocks B. Synthetic clock shifts use the disposable DB only."""
from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("caps=")[0])
require(config["services"]["app"]["environment"].get("NEXA_PACKAGE2_REQUESTS_ENABLED")=="true"
        and config["services"]["app"]["environment"].get("NEXA_PACKAGE2_ISOLATED")=="true"
        and not config["services"]["db"].get("ports"),"isolated only")
if "--alternate" in sys.argv:
    # A second, unused pair on a disposable lab, never reset previous request rows.
    a,b=b,a
    ids[0],ids[1]=ids[1],ids[0]
    sql(f"""insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
        values('{ids[1]}',true) on conflict(user_id) do update set discoverable=true""")
base="/api/v1/message-requests"
def submit():
    return dict(operationId=str(uuid4()),recipientId=ids[1])
def decision(rev=1):
    return dict(operationId=str(uuid4()),expectedRevision=rev)
def badge():
    return two.request("GET","/api/v1/inbox/global-unread",200,b)
def grants():
    return sql("select count(*) from nexa_relationship_candidate.direct_authority_grants")
# Both peers opt in for this isolated scenario. C is initially undiscoverable.
sql(f"""insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
    values('{ids[2]}',true) on conflict(user_id) do update set discoverable=true""")
original=badge()
initial=grants()
req=submit()
first=one.request("POST",base,200,c,req)
assert first==two.request("POST",base,200,c,req) and first["status"]=="PENDING" and not first["unread"]
assert set(first)=={"id","sender","recipient","status","unread","revision"}
path=base+"/"+first["id"]
assert two.request("GET",path,200,b)["unread"]
one.request("GET",path,404,a)
two.request("POST",base,409,b,dict(operationId=str(uuid4()),recipientId=ids[2]))
two.request("POST",DIRECT+"/direct",404,c,dict(peerUserId=ids[1]))
assert grants()==initial and original==badge()
two.request("POST",path+"/accept",404,a,decision())
two.request("POST",path+"/accept",409,b,decision(2))
deny=decision()
assert two.request("POST",path+"/reject",200,b,deny)==one.request("POST",path+"/reject",200,b,deny)
one.request("POST",base,409,c,submit())
assert sql(f"select expires_at-created_at=interval '7 days' from p2_message_requests where request_id='{first['id']}'")=="t"
sql(f"""update p2_message_requests set created_at=created_at-interval '24 hours',expires_at=expires_at-interval '24 hours',
    decided_at=decided_at-interval '24 hours' where request_id='{first['id']}'""")
second=two.request("POST",base,200,c,submit())
sql(f"update p2_message_requests set created_at=created_at-interval '7 days',expires_at=expires_at-interval '7 days',decided_at=decided_at-interval '7 days' where request_id in ('{first['id']}','{second['id']}')")
assert one.request("GET",base+"/"+second["id"],200,b)["status"]=="EXPIRED"
one.request("POST",base+"/"+second["id"]+"/accept",409,b,decision())
one.request("POST",base,409,c,submit())
sql(f"update p2_message_requests set created_at=created_at-interval '1 day',expires_at=expires_at-interval '1 day',decided_at=decided_at-interval '1 day' where request_id in ('{first['id']}','{second['id']}')")
third=one.request("POST",base,200,c,submit())
page=base+"?direction=INCOMING&limit=1"
result=two.request("GET",page,200,b)
assert result["items"][0]["id"]==third["id"]
next_page=page+"&cursor="+result["nextCursor"]
assert one.request("GET",next_page,200,b)["items"][0]["id"]==second["id"]
two.request("GET",next_page,404,a)
two.request("GET",next_page.replace("INCOMING","OUTGOING"),404,b)
assert original==badge() and grants()==initial
print("PASS pending isolation, reverse conflict, rejection, TTL, cooldown, actor/direction cursor, unread")
accept=decision()
path=base+"/"+third["id"]+"/accept"
accepted=two.request("POST",path,200,b,accept)
assert accepted["status"]=="ACCEPTED" and one.request("POST",path,200,b,accept)==accepted
assert grants()==initial
two.request("POST",DIRECT+"/direct",404,b,dict(peerUserId=ids[2]))
room=one.request("POST",DIRECT+"/direct",201,c,dict(peerUserId=ids[1]))
two.request("POST",DIRECT+"/"+room["id"]+"/messages",404,c,
            dict(type="TEXT",body="denied",clientMessageId=str(uuid4()),attachmentIds=[],replyToMessageId=None),
            {"X-Direct-Authority":room["directAuthorityId"]})
print("PASS explicit initiator OPEN without reciprocal OPEN or SEND")
