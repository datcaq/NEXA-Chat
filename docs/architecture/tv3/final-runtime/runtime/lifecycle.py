"""Fresh isolated serving stack only. HTTP authority changes, SQL observations only."""
from pathlib import Path
from datetime import timezone
src=Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split('if not (root/"opened")')[0])
discovery(one,True)
discovery(two,True)
exec(src[src.index('groups="/api/v1/groups"'):src.index('join()\nperiod=group(one,a)')])
authority=room+"/membership-authority"
messages=room+"/messages"
def active(p,actor):
    return p.request("GET",authority,200,actor)
def invite():
    return one.request("POST",room+"/invitations",200,a,{"inviteeUserIds":[ids[1]]})[0]["id"]
def respond(inv,action="accept",actor=b,status=200):
    return two.request("POST","/api/v1/group-invitations/"+inv+"/"+action,status,actor)
def leave(period):
    return room+"/membership-periods/"+period+"/leave"
def remove(period):
    return room+"/members/"+ids[1]+"/periods/"+period
def payload(period):
    return {"membershipPeriodId":period,"clientMessageId":str(uuid4()),"messageType":"TEXT","body":"eligible"}
def send(p,actor,period):
    return p.request("POST",messages,201,actor,payload(period))
def sub(p,actor,generation,status=201):
    return p.request("POST","/realtime/subscriptions",status,actor,{"conversationId":gid},
        {"X-Realtime-Connection":generation,"X-Nexa-Retirement":"1"})
def badge():
    return one.request("GET",inbox+"/global-unread",200,b)["unreadCount"]
def now():
    return datetime.now(timezone.utc).isoformat()
def pref(domain,actor=b):
    return two.request("GET","/api/v1/users/me/"+domain,200,actor)
def retire(voluntary,period):
    method,path,user=("POST",leave(period),b) if voluntary else ("DELETE",remove(period),a)
    with contextlib.closing(two.connect(b)) as ws:
        generation=two.frame(ws,"connection.ready")["connectionGeneration"]
        sid=sub(two,b,generation)["subscriptionId"]
        ws.settimeout(8)
        ts=now()
        start=time.monotonic()
        one.request(method,path,204,user)
        success=now()
        frame=two.frame(ws,"subscription.retired")
        elapsed=time.monotonic()-start
        print("H06",method,ts,success,now(),round(elapsed*1000),"ms")
        require(elapsed<8 and frame["subscriptionId"]==sid and frame["conversationId"]==gid and
            frame["membershipPeriodId"]==period and frame["connectionGeneration"]==generation and
            frame["code"]=="NOT_FOUND","H06 period retirement")
        two.request(method,path,204,user)
        sub(two,b,generation,404)
        with contextlib.closing(two.connect(b)) as fresh:
            new=two.frame(fresh,"connection.ready")["connectionGeneration"]
            require(new!=generation,"new generation")
            sub(two,b,new,404)
        print("PASS reconnect denied",now())
    for path in [room,room+"/members",authority,messages]:
        two.request("GET",path,404,b)
    two.request("POST",messages,404,b,payload(period))
    require(badge()==0 and gid not in [x["conversationId"] for x in one.request("GET",inbox,200,b)["items"]],"retired inbox")
    for domain in ("archive","work-classification"):
        require(gid not in pref(domain)["conversations"],"retired preferences")
    state=sql("select end_reason from group_candidate_membership_periods where id='"+str(__import__("uuid").UUID(period))+"'")
    require(state==("LEFT" if voluntary else "REMOVED"),"retired SQL")
    print("PASS retired period",state,"duplicate 204, stale REST 404")
owner=active(one,a)["membershipPeriodId"]
one.request("POST",leave(owner),409,a)
for path in [room,room+"/members",authority,messages]:
    one.request("GET",path,404,c)
inv=invite()
respond(inv,"reject",c,404)
respond(inv,"reject")
respond(inv,status=409)
inv=invite()
respond(inv)
respond(inv,status=409)
one.request("GET",room,200,b)
one.request("GET",room+"/members",200,b)
p1=active(two,b)["membershipPeriodId"]
require(one.request("GET",room+"/members/"+ids[1]+"/current-period",200,a)["periodId"]==p1,"resolve")
one.request("POST",room+"/invitations",403,b,{"inviteeUserIds":[ids[2]]})
one.request("DELETE",remove(p1),403,b)
one.request("DELETE",remove(p1),404,c)
one.request("DELETE",room+"/members/"+ids[0]+"/periods/"+owner,409,a)
transfer=room+"/ownership/"+str(uuid4())
target={"targetUserId":ids[1],"targetPeriodId":p1}
one.request("PUT",transfer,403,b,target)
one.request("PUT",transfer,404,c,target)
print("PASS create, invite, reject, accept, details, list, duplicate 409 and OWNER protections")
send(one,b,p1)
send(one,a,owner)
item=group(two,b)
mid=item["lastVisibleMessage"]["id"]
body={"membershipPeriodId":p1,"throughMessageId":mid,"visibilityRevision":item["visibilityRevision"],"observedMessageIds":[mid]}
two.request("PUT",room+"/read-cursor",400,b,body)
history=two.request("GET",messages,200,b)["items"]
body["observedMessageIds"]=[x["messageId"] for x in sorted(history,key=lambda x:int(x["serverSequence"]))]
require(len(history)==2 and body["observedMessageIds"][-1]==mid,"observed prefix")
two.request("PUT",room+"/read-cursor",200,b,body)
send(one,a,owner)
require(badge()==1,"unread one")
cursor=two.request("GET",messages+"?limit=1",200,b)["nextCursor"]
ops={}
for domain,key in [("work-classification","work"),("archive","archived")]:
    url="/api/v1/users/me/"+domain+"/"+gid
    op={"operationId":str(uuid4()),"authorityId":p1,key:True,"expectedRevision":pref(domain)["revision"]}
    ops[domain]=op
    result=one.request("PUT",url,200,b,op)
    require(two.request("PUT",url,200,b,op)==result and gid not in pref(domain,a)["conversations"],"preference retry")
    require(badge()==int(key=="work"),"badge partition")
send(one,a,owner)
require(group(two,b)["unreadCount"]==2 and badge()==0,"archived unread")
retire(True,p1)
send(two,a,owner)
join()
p2=active(one,b)["membershipPeriodId"]
require(p2!=p1 and badge() is None,"fresh unknown")
two.request("POST",leave(p1),404,b)
two.request("DELETE",remove(p1),404,a)
two.request("PUT",room+"/read-cursor",404,b,body)
two.request("POST",messages,404,b,payload(p1))
require(two.request("GET",messages+"?limit=1&cursor="+cursor,400,b)["code"]=="INVALID_CURSOR","old cursor")
for domain,op in ops.items():
    require(gid not in pref(domain)["conversations"],"stale preference")
    one.request("PUT","/api/v1/users/me/"+domain+"/"+gid,404,b,op)
with contextlib.closing(two.connect(b)) as ws:
    gen=two.frame(ws,"connection.ready")["connectionGeneration"]
    sub(two,b,gen)
    require(not two.request("GET",messages,200,b)["items"],"no prior history")
    packet=payload(owner)
    publisher=one if "--cross" in sys.argv else two
    ack=publisher.request("POST",messages,201,a,packet)
    require(two.request("GET",messages,200,b)["items"][0]["messageId"]==ack["messageId"],"replica history")
    print("PASS commit, node 2 history before LIVE",ack["serverSequence"])
    ws.settimeout(8)
    live=two.frame(ws,"group.message.live")
    require(live["payload"]["messageId"]==ack["messageId"],"first visible LIVE")
    two.request("POST",messages,200,a,packet)
    rows=one.request("GET",messages,200,b)["items"]
    require([x["messageId"] for x in rows]==[ack["messageId"]],"canonical identity")
    print("PASS G14 new period, gap hidden, first LIVE and single history row",rows[0]["serverSequence"])
retire(False,p2)
join()
p3=active(two,b)["membershipPeriodId"]
require(p3 not in (p1,p2),"new membership")
target["targetPeriodId"]=p3
one.request("PUT",transfer,204,a,target)
two.request("PUT",transfer,204,a,target)
two.request("PUT",transfer,409,a,dict(target,targetPeriodId=p2))
two.request("POST",leave(p3),409,b)
require(active(one,b)["role"]=="OWNER" and active(two,a)["role"]=="MEMBER","single owner")
two.request("PUT",room+"/ownership/"+str(uuid4()),204,b,{"targetUserId":ids[0],"targetPeriodId":owner})
print("PASS transfer retry, conflict and reverse ownership")
