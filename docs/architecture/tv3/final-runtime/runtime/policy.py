"""Run on a fresh, private policy stack. No secrets printed."""
from pathlib import Path
import sys
src = Path(__file__).with_name("serving_probe.py").read_text().replace("3644","2544")
if "--password" in sys.argv:
    exec(src.split('if "--provision"')[0])
    inbox="/api/v1/inbox"
    left=one.request("POST",DIRECT+"/direct",200,a,{"peerUserId":ids[1]})
    cid=next(room["conversationId"] for room in one.request("GET",inbox+"?filter=GROUP",200,a)["items"])
else:
    exec(src.split("first=row(legacy)")[0])
badge=inbox+"/global-unread"
def count(p=one,token=b):
    return p.request("GET",badge,200,token)["unreadCount"]
def pref(archive,desired,roomId=cid,authority=None):
    if authority is None: authority=right["directAuthorityId"]
    domain,kind=("archive","archived") if archive else ("work-classification","work")
    path="/api/v1/users/me/"+domain
    revision=two.request("GET",path,200,b)["revision"]
    two.request("PUT",path+"/"+roomId,200,b,{"authorityId":authority,"operationId":str(uuid4()),
        kind:desired,"expectedRevision":revision})
def parallel(*calls):
    with ThreadPoolExecutor(len(calls)) as pool:
        return list(pool.map(lambda fn:fn(),calls))
def frozen():
    return sql("select json_agg(x order by x::text) from premium_read_cursor x")
if "--password" not in sys.argv:
    discovery(one,True)
    sql("alter table v4_preference rename to paused_preference")
    try: two.request("GET",badge,503,b)
    finally: sql("alter table paused_preference rename to v4_preference")
    print("PASS unavailable preference storage returns 503")
    require(count() is None and count(two,c)==0,"unknown or isolated")
    first=row(legacy)
    exec(src[src.index("path=DIRECT+"):src.index('docker("restart","db")')])
    require(count()==1,"first unread")
    pref(False,True)
    require(count()==1,"Work included")
    cursor=frozen()
    pref(True,True)
    require(count(two)==0 and row(one)["unreadCount"]==1 and cursor==frozen(),"archive side effects")
    transmit()
    require(count(two)==0 and one.request("GET",inbox+"?archived=true",200,b)["items"][0]["unreadCount"]==2,
            "incoming unarchived or missing")
    pref(False,False)
    require(count()==0 and frozen()==cursor,"work independent")
    pref(True,False)
    require(count()==2,"restore")
    parallel(lambda:pref(True,True),transmit)
    require(count()==0 and row(two)["unreadCount"]==3,"archive delivery race")
    parallel(lambda:pref(True,False),lambda:advance(one,unread[0]))
    require(count()==2 and row(two)["unreadCount"]==2,"read archive race")
    print("PASS DIRECT unknown, Work, archive, incoming, unarchive, delivery and read races")
    exec(src[src.index('groups="/api/v1/groups"'):src.index("import http.client")])
    one.request("POST",room+"/messages",201,a,{"membershipPeriodId":period,"clientMessageId":str(uuid4()),
                  "messageType":"TEXT","body":"Next"})
    require(count()==3 and count(two,c)==0,"two pages, C isolated")
    page=one.request("GET",inbox+"?archived=false&limit=1",200,b)
    require(page["nextCursor"] and len(page["items"])==1,"multiple pages")
    pref(True,True,gid,item["membershipPeriod"])
    two.request("GET",inbox+"?archived=false&limit=1&cursor="+page["nextCursor"],409,b)
    require(count()==2 and group(two,b)["unreadCount"]==1,"GROUP archive")
    print("PASS GROUP account isolation, multi-page aggregate and stale cursor")
    docker("restart","db")
    docker("restart","app","replica","legacy")
    docker("up","-d","--wait","--wait-timeout","210")
    require(two.recover(inbox,b) and count(two)==2,"restart")
    from uuid import UUID
    two.request("POST",room+"/membership-periods/"+item["membershipPeriod"]+"/leave",204,b)
    require(count()==2,"left")
    join()
    require(group(one,b)["membershipPeriod"]!=item["membershipPeriod"] and count() is None,"fresh period")
    pref(True,True,gid,group(one,b)["membershipPeriod"])
    two.request("PUT","/api/v1/users/me/blocks/"+ids[0],204,b)
    require(count()==0,"retired DIRECT")
    two.request("DELETE","/api/v1/users/me/blocks/"+ids[0],204,b)
    require(count()==0,"no automatic authority restore")
    print("PASS restart, GROUP HTTP leave, rejoin, block and retirement")
    sys.exit(0)
reauth="/api/v1/auth/reauth"
change="/api/v1/users/me/password"
phone,current=next(iter(credentials.items()))
def signin(p,password,code=200):
    return p.request("POST","/api/v1/auth/login",code,body={"phoneE164":phone,"password":password})
second=signin(two,current)
device=second["accessToken"]
def issue(password=current,code=200,purpose="PASSWORD_CHANGE",token=a):
    return one.request("POST",reauth,code,token,{"password":password,"purpose":purpose})
def replace(p,token,key,pw,status):
    return p.request("POST",change,status,token,{"proof":key,"newPassword":pw})
def resetLimit():
    sql("update v4_password_attempts set until_at=clock_timestamp()-interval '1 second'")
def digest():
    tables=["direct_text_messages","group_candidate_text_messages","conversation_members","v4_revision",
            "v4_operation","v4_preference","premium_read_cursor","nexa_relationship_candidate.relationship_pairs"]
    return [sql("select md5(json_agg(x order by x::text)::text) from "+t+" x") for t in tables]
# Exercise independently retired session and credential binding without changing A's credential.
cphone,cpw=list(credentials.items())[2]
test=one.request("POST","/api/v1/auth/login",200,body={"phoneE164":cphone,"password":cpw})
stale=issue(password=cpw,token=test["accessToken"])["proof"]
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":test["refreshToken"]})
replace(two,test["accessToken"],stale,secrets.token_hex(16),401)
from uuid import UUID
actor=str(UUID(ids[2]))
sql("delete from v4_reauth where actor='"+actor+"'")
old=digest()
wrong=secrets.token_hex(12)
issue(purpose="LOGIN",code=400)
for _ in range(5): issue(wrong,401)
issue(code=429)
resetLimit()
issued=issue()
proof=issued["proof"]
require(issued.keys()=={"proof","expiresAt"} and proof.startswith("pc1_"),"issue schema")
datetime.fromisoformat(issued["expiresAt"])
require(sql("select extract(epoch from expires_at-clock_timestamp()) between 290 and 300 from v4_reauth")=="t","TTL")
require(sql("select encode(digest,'hex') from v4_reauth")==hashlib.sha256(proof.encode()).hexdigest(),"digest")
replace(two,b,proof,wrong,401)
replace(two,device,proof,wrong,401)
replace(two,a,proof,current,400)
replace(two,a,proof,"x"*73,400)
replace(two,a,proof,chr(30028)*24+"x",400)
sql("update v4_reauth set expires_at=clock_timestamp()")
replace(two,a,proof,wrong,401)
resetLimit()
superseded=issue()["proof"]
sql("update v4_reauth set credential=decode(repeat('00',32),'hex')")
replace(two,a,superseded,wrong,401)
sql("update v4_reauth set expires_at=clock_timestamp()")
print("PASS revoked issuer and mismatched credential binding")
print("PASS purpose, wrong credentials, 429, TTL, digest, ownership, session, unchanged, byte limit and expiry")
resetLimit()
proof=issue()["proof"]
sql("""create function fail_change() returns trigger language plpgsql as $$
begin raise exception 'rollback rehearsal'; end $$;
create trigger fail_change before update of password_hash on nexa_auth_candidate.accounts
for each row execute function fail_change()""")
try:
    replace(two,a,proof,wrong,503)
finally:
    sql("drop trigger fail_change on nexa_auth_candidate.accounts; drop function fail_change()")
require(sql("select count(*) from v4_reauth")=="1","proof consumed on failure")
one.request("GET",badge,200,a)
print("PASS database failure rolled back proof and account")
candidate=secrets.token_hex(24)+chr(30028)*8
require(len(candidate.encode())==72,"boundary")
def race(p):
    try:
        replace(p,a,proof,candidate,204)
        return 204
    except Exception as exc:
        if "received 401" not in str(exc): raise
        return 401
def raceLogin():
    try: return signin(legacy,current)
    except Exception as exc:
        if "received 401" not in str(exc): raise
        return None
with contextlib.closing(two.connect(device)) as ws:
    ready=two.frame(ws,"connection.ready")
    two.request("POST","/realtime/subscriptions",201,device,{"conversationId":cid},
        {"X-Realtime-Connection":ready["connectionGeneration"]})
    start=time.monotonic()
    x,y,racer=parallel(lambda:race(one),lambda:race(two),raceLogin)
    require(sorted([x,y])==[204,401],"rotation winners")
    ws.settimeout(20)
    require(ws.recv() in ("",b""),"socket retirement")
    print("PASS active GROUP WSS retired within ms from race start",round((time.monotonic()-start)*1000))
for session in [login[0],second]+([racer] if racer else []):
    two.request("GET",badge,401,session["accessToken"])
    legacy.request("POST","/api/v1/auth/refresh",401,body={"refreshToken":session["refreshToken"]})
issue(code=401)
replace(two,a,proof,wrong,401)
signin(one,current,401)
fresh=signin(two,candidate)["accessToken"]
replace(one,fresh,proof,wrong,401)
require(sql("select count(*) from v4_reauth")=="0" and digest()==old,"rotation side effects")
logs=docker("logs","--no-color","app","legacy","replica")
require(all(secret.encode() not in logs for secret in (candidate,current,wrong,proof,issued["proof"],stale,superseded)),"log leakage")
print("PASS single winner, login race, 72 UTF-8 bytes, refresh/access retirement, replay, preservation and log scan")
