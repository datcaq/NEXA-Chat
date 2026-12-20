"""Disposable serving only. Run after cross_node.py, before direct_reliability.py."""
from pathlib import Path
from uuid import UUID
import http.client
src = Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
exec(src[src.index("def binary("):src.index('me="/api/v1/users/me"')])
require(sql("select version from serving_revision")=="1" and
        sql("select to_regclass('premium_lab_history') is null")=="t","serving lineage")
require(not config["services"]["db"].get("ports"),"no database port")
for node in (one,two):
    discovery(node,True)
    node.request("GET",caps,401)
    node.request("GET",messages,404,c)
    for kind in ("VOICE","LOCATION"):
        node.request("POST",messages,400,a,dict(clientMessageId=str(uuid4()),type=kind,
            body="",attachmentIds=[],replyToMessageId=None),{"X-Direct-Authority":left["directAuthorityId"]})
print("PASS serving discovery both nodes, unauthenticated 401, outsider 404, disabled typed SEND 400")
auth={"X-Direct-Authority":left["directAuthorityId"]}
conv=str(UUID(cid))
def upload(node):
    data=b"%PDF-1.7\n"+uuid4().hex.encode()+b"\n%%EOF\n"
    headers={"Idempotency-Key":str(uuid4()),"X-Direct-Authority-Id":left["directAuthorityId"],
             "Content-Type":"application/pdf","X-File-Name":"sample.pdf",
             "X-Content-SHA256":hashlib.sha256(data).hexdigest()}
    return str(UUID(json.loads(binary("POST",DIRECT+"/"+conv+"/attachments",a,201,data,headers,node))["attachmentId"]))
for tx,rx in ((one,two),(two,one)):
    first,expired=upload(tx),upload(rx)
    statement=f"""select last_sequence,(select count(*) from direct_text_messages where conversation_id='{conv}'),
        (select count(*) from media_candidate_uploads where id in ('{first}','{expired}') and message_id is not null)
        from direct_pairs where conversation_id='{conv}'"""
    before=sql(statement)
    require(before.endswith("|0"),"unlinked pair")
    sql(f"update media_candidate_uploads set created_at=clock_timestamp()-interval '1 day',upload_expires_at=clock_timestamp()-interval '5 minutes' where id='{expired}'")
    require(sql(f"select upload_expires_at < clock_timestamp() from media_candidate_uploads where id='{expired}'")=="t","expired fixture")
    body=dict(clientMessageId=str(uuid4()),type="MEDIA",body="",attachmentIds=[first],replyToMessageId=None)
    # Sequence is a test witness only. Unlike an audit-table insert it survives PostgreSQL rollback.
    tag="witness_"+uuid4().hex
    sql(f"""begin;
      create sequence {tag};
      create function {tag}_fail() returns trigger language plpgsql as $$
      begin
        perform nextval('{tag}');
        raise exception 'isolated forced linkage failure' using errcode='23514';
      end $$;
      create trigger {tag} before update of message_id on media_candidate_uploads
      for each row when (old.id='{first}' and new.message_id is not null) execute function {tag}_fail();
      commit;""")
    try:
        rx.request("POST",messages,404,a,dict(body,clientMessageId=str(uuid4()),attachmentIds=[first,expired]),auth)
        require(sql(f"select is_called from {tag}")=="f" and sql(statement)==before,"expiry reached linkage")
        try:
            rx.request("POST",messages,503,a,body,auth)
        finally:
            witness=sql(f"select last_value,is_called from {tag}")
            print("forced linkage witness",witness,"unchanged",sql(statement)==before)
        require(witness=="1|t" and sql(statement)==before,"rollback or witness")
    finally:
        sql(f"begin; drop trigger {tag} on media_candidate_uploads; drop function {tag}_fail(); drop sequence {tag}; commit;")
    result=tx.request("POST",messages,201,a,body,auth)
    require(rx.request("POST",messages,200,a,body,auth)==result,"cross-node replay")
    row=result["message"]
    ack=result["acknowledgement"]
    require(ack["persisted"] and all(row[k]==ack[k] for k in ("messageId","serverSequence","clientMessageId","attachments")),"ACK identity")
    history=rx.request("GET",messages+"?limit=10",200,b)
    require(row in history["items"],"recipient HISTORY mismatch")
    sequence,count,_=map(int,before.split("|"))
    require(sql(statement)==f"{sequence+1}|{count+1}|1","exactly one sequence, row and linkage")
    vector("public-media-"+str(tx.origin.port),{"send":body,"response":result,"recipientHistoryRow":row})
    print("PASS",tx.origin.port,rx.origin.port,"expired 404, forced 503, atomic rollback, retry 201, replay 200, HISTORY")
# WSS delivery stays node-local for this DIRECT probe. HISTORY and replay cross JVMs.
for tx,rx in ((one,two),(two,one)):
    with contextlib.ExitStack() as group:
        def connect(node,user):
            ws=group.enter_context(contextlib.closing(node.connect(user)))
            ready=node.frame(ws,"connection.ready")
            node.request("POST","/realtime/subscriptions",201,user,{"conversationId":cid},
                         {"X-Realtime-Connection":ready["connectionGeneration"]})
            return ws
        sender=connect(tx,a)
        viewer=connect(tx,b)
        operation={"type":"message.send","schemaVersion":1,"conversationId":cid,
                   "payload":{"directAuthorityId":left["directAuthorityId"],
                              "clientMessageId":str(uuid4()),"body":"Serving text"}}
        sender.send(json.dumps(operation))
        ack=tx.frame(sender,"message.ack")
        live=tx.frame(viewer,"message.live")
        mid=str(UUID(ack["payload"]["messageId"]))
        require(ack["payload"]["persisted"] and live["payload"]["messageId"]==mid,"ACK and LIVE identity")
        require(sql(f"select count(*) from direct_text_messages where conversation_id='{conv}' and id='{mid}'")=="1","database visibility")
        replay=connect(rx,a)
        replay.send(json.dumps(operation))
        require(rx.frame(replay,"message.ack")["payload"]==ack["payload"],"cross-node replay ACK")
        rows=rx.request("GET",messages+"?limit=10",200,b)["items"]
        matches=[m for m in rows if m["messageId"]==mid]
        require(len(matches)==1 and matches[0]["serverSequence"]==ack["payload"]["serverSequence"],"HISTORY identity")
        vector("public-wss-"+str(tx.origin.port),{"send":operation,"ack":ack,"live":live,"recipientHistoryRow":matches[0]})
        print("PASS",tx.origin.port,"DIRECT WSS local LIVE, committed identity, other JVM ACK replay and HISTORY")
