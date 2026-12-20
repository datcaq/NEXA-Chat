"""Disposable-only transaction witnesses. Never use on a shared server."""
from pathlib import Path
import http.client
exec(Path(__file__).with_name("closure.py").read_text().split("legacy.request")[0])
require(config['services']['app']['environment'].get('NEXA_PACKAGE2_ISOLATED')=='true' and not config['services']['db'].get('ports'),'isolated Package2 required')
intent=sys.argv[2]
if intent!="accept":
    two.request("POST","/api/v1/group-invitations/"+pending+"/accept",200,b)
viewer=a if intent=="accept" else b
period=group(two,viewer)["membershipPeriod"]
assert intent in ('send','close','accept','transfer','media','revoke')
end=room+"/disband/"+str(uuid4())
msg={"membershipPeriodId":period,"clientMessageId":str(uuid4()),"messageType":"TEXT","body":"retention-witness"}
if intent=="media":
    import io,wave
    premium=Path("docs/architecture/tv3/final-runtime/runtime/serving_premium.py").read_text()
    exec(premium[premium.index("pdf=b"):premium.index("def run(grouped")])
    hdr={"X-Membership-Period":period,"X-Visibility-Revision":str(group(two,b)["visibilityRevision"])}
    attachment=json.loads(blob(two,room+"/uploads/"+str(uuid4()),b,hdr,pdf,"application/pdf"))["attachmentId"]
    media=dict(messageType="MEDIA",attachmentIds=[attachment],clientMessageId=str(uuid4()))
if intent=="revoke":
    phone,password=list(credentials.items())[1]
    short=legacy.request("POST","/api/v1/auth/login",200,body={"phoneE164":phone,"password":password})
def post(fresh=False):
    with contextlib.closing(http.client.HTTPSConnection(two.origin.hostname,two.origin.port)) as conn:
        conn.sock=two.tls()
        conn.request("POST",room+"/messages",json.dumps(msg),{"Authorization":"Bearer "+(short["accessToken"] if fresh and intent=="revoke" else b),"Content-Type":"application/json"})
        resp=conn.getresponse()
        data=resp.read()
        if fresh and intent=="send":
            require(resp.status==201,"fresh committed status "+str(resp.status))
            ack=json.loads(data)
            require(ack=={"messageId":observe(f"select id from group_candidate_text_messages where conversation_id='{gid}'"),
                "clientMessageId":msg["clientMessageId"],"serverSequence":"1","persisted":True},"exact ACK")
            return resp.status
        denied=401 if fresh and intent=="revoke" else 404
        require(resp.status==denied and not any(x.encode() in data for x in (gid,period,msg['clientMessageId'],'messageId','serverSequence','retention-witness')),"concealment expected "+str(denied)+" got "+str(resp.status))
        return resp.status
def close():
    one.request("PUT",end,204,a,headers=owner)
    return 204
@contextlib.contextmanager
def console():
    with subprocess.Popen(cmd+["exec","-T","db","psql","-XAtq","-v","ON_ERROR_STOP=1","-U","nexa_staging","-d",DB],
            stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True) as proc:
        def query(statement):
            proc.stdin.write(statement+";\n")
            proc.stdin.flush()
            out=proc.stdout.readline()
            require(bool(out),"unexpected psql EOF")
            return out.strip()
        try:
            pid=query("set statement_timeout='8s'; set idle_in_transaction_session_timeout='12s'; select pg_backend_pid()")
            yield pid,query
        finally:
            proc.stdin.close()
            proc.wait(timeout=10)
def waiter(holder, exact=False, direct=False):
    # WSS cleanup may queue for the same row. Require a path to the
    # specific JDBC operation, including earlier waiters in the lock queue.
    match = "and query ilike 'select id from conversations where id=%and type=%GROUP%for update%'" if exact else ""
    if direct:
        match += f" and {holder}=any(pg_blocking_pids(pid))"
    deadline=time.monotonic()+5
    while time.monotonic()<deadline:
        pid=observe(f"""with recursive blocked(pid) as (
          select {holder}::int union
          select a.pid from pg_stat_activity a join blocked b on b.pid=any(pg_blocking_pids(a.pid))
          where a.datname=current_database() and a.pid<>pg_backend_pid())
          select coalesce(min(pid),0) from pg_stat_activity where pid in (select pid from blocked)
          and pid<>{holder} {match}""")
        if pid!="0":
            print("waiter",pid,"blocking chain root",holder,"exact" if exact else "any")
            return pid
    raise TimeoutError("no lock waiter for "+holder)
def state():
    return observe(f"""select (select count(*) from group_candidate_text_messages where conversation_id='{gid}'),
      (select last_sequence from group_candidate_streams where conversation_id='{gid}'),
      (select count(*) from p2_group_closures where conversation_id='{gid}')""")
with contextlib.closing(two.connect(viewer)) as ws, ThreadPoolExecutor(2) as pool, console() as (_,observe), console() as (cp,block_close), console() as (sp,block_send):
    generation=two.frame(ws,"connection.ready")["connectionGeneration"]
    def subscribe(code):
        return two.request("POST","/realtime/subscriptions",code,viewer,{"conversationId":gid},
                {"X-Realtime-Connection":generation,"X-Nexa-Retirement":"1"})
    sid=subscribe(201)["subscriptionId"]
    ws.settimeout(10)
    assert state()=="0|0|0"
    block_close("begin; lock table p2_group_closures in share mode; select 1")
    if intent in ("send","revoke"):
        block_send("begin; lock table group_candidate_text_messages in share mode; select 1")
        sender=pool.submit(post,True)
        writer=waiter(sp,direct=True)
        closer=pool.submit(close)
        disband_pid=waiter(writer,True)
        assert state()=="0|0|0"
        block_send("commit; select 1")
        retiring=waiter(cp,direct=True)
        assert retiring==disband_pid
        waiter(retiring,True)
        print("independent committed snapshot before closure",state())
        assert state()=="1|1|0"
        if intent=="revoke":
            legacy.request("POST","/api/v1/auth/logout",204,body={"refreshToken":short["refreshToken"]})
    else:
        closer=pool.submit(close)
        retiring=waiter(cp,direct=True)
        if intent=="close":
            sender=pool.submit(post)
        elif intent=="media":
            sender=pool.submit(two.request,"POST",room+"/messages",404,b,media,hdr)
        elif intent=="transfer":
            sender=pool.submit(two.request,"PUT",room+"/ownership/"+str(uuid4()),404,a,{"targetUserId":ids[1],"targetPeriodId":period})
        else:
            sender=pool.submit(two.request,"POST","/api/v1/group-invitations/"+pending+"/accept",409,b)
        waiter(retiring)
        assert state()=="0|0|0"
    block_close("commit; select 1")
    closed,response=closer.result(10),sender.result(10)
    print("HTTP",closed,response if isinstance(response,int) else response["code"],"durable state",state())
    expected="1|1|1" if intent in ("send","revoke") else "0|0|1"
    assert state()==expected
    assert post()==404 and state()==expected
    if intent=="media":
        assert observe(f"select count(*) from candidate_group_upload where id='{attachment}' and message_id is null")=="1"
        two.request("POST",room+"/messages",404,b,media,hdr)
        assert state()==expected
    if intent!="accept":
        two.request("GET",room+"/messages",404,b)
    frame=two.frame(ws,"subscription.retired")
    assert frame["subscriptionId"]==sid and frame["code"]=="NOT_FOUND"
    subscribe(404)
    with contextlib.closing(two.connect(viewer)) as fresh:
        generation=two.frame(fresh,"connection.ready")["connectionGeneration"]
        subscribe(404)
    print("WITNESS",intent,"retry concealed, no duplicate, subscription retired")
