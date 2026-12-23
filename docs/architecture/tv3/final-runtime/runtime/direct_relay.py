"""Real serving sockets. Run after public_settlement.py on disposable PostgreSQL."""
from pathlib import Path
src=Path(__file__).with_name("public_settlement.py").read_text()
exec(src.split("for tx,rx in")[0])
seen=set()
for tx,rx in ((one,two),(two,one)):
    for attempt in range(2):
        with contextlib.ExitStack() as group:
            def connect(node,user):
                ws=group.enter_context(contextlib.closing(node.connect(user)))
                ws.settimeout(8)
                ready=node.frame(ws,"connection.ready")
                gen=ready["connectionGeneration"]
                require(gen not in seen,"generation reused")
                seen.add(gen)
                sub=node.request("POST","/realtime/subscriptions",201,user,{"conversationId":cid},
                                 {"X-Realtime-Connection":gen})
                return ws,gen,sub["subscriptionId"]
            sender,_,_=connect(tx,a)
            viewer,gen,sid=connect(rx,b)
            def observe(identity,start,kind):
                frame=rx.frame(viewer,"message.live")
                ms=int((time.monotonic()-start)*1000)
                value=frame["payload"]
                require(ms<8000 and frame["connectionGeneration"]==gen and frame["subscriptionId"]==sid
                        and frame["conversationId"]==cid and value["messageId"]==identity["messageId"]
                        and value["serverSequence"]==identity["serverSequence"],"LIVE mismatch")
                print("PASS DIRECT",tx.origin.port,rx.origin.port,"round",attempt,kind,"LIVE ms",ms)
            operation=dict(type="message.send",schemaVersion=1,conversationId=cid,
                payload=dict(directAuthorityId=left["directAuthorityId"],clientMessageId=str(uuid4()),body="test"))
            start=time.monotonic()
            sender.send(json.dumps(operation))
            ack=tx.frame(sender,"message.ack")["payload"]
            observe(ack,start,"WSS TEXT")
            sender.send(json.dumps(operation))
            require(tx.frame(sender,"message.ack")["payload"]==ack,"replay ACK")
            file=upload(rx)
            body=dict(clientMessageId=str(uuid4()),type="MEDIA",body="",attachmentIds=[file],replyToMessageId=None)
            start=time.monotonic()
            try:
                result=tx.request("POST",messages,201,a,body,auth)
            except RuntimeError:
                # The server snapshot precedes rollback. Capture the external view before retry.
                tag=hashlib.sha256(body["clientMessageId"].encode()).hexdigest()[:16]
                print("FAILED settlement",tag,sql(f"""select clock_timestamp(),created_at,upload_expires_at,
                    message_id is not null,storage_purged_at is not null,conversation_id='{conv}',
                    grant_id='{left["directAuthorityId"]}',grant_generation,owner_id='{UUID(ids[0])}'
                    from media_candidate_uploads where id='{UUID(file)}'"""),flush=True)
                for line in docker("logs","--no-color","--tail","150","app","replica").decode().splitlines():
                    if "MEDIA_DENIED " in line and "request="+tag in line:
                        print("MEDIA_DENIED",line.split("MEDIA_DENIED ",1)[1])
                raise
            observe(result["message"],start,"REST MEDIA")
            require(rx.request("POST",messages,200,a,body,auth)==result,"replay")
            def send(i):
                return tx.request("POST",messages,201,a,dict(body,type="TEXT",body=str(i),
                    clientMessageId=str(uuid4()),attachmentIds=[]),auth)["message"]
            start=time.monotonic()
            with ThreadPoolExecutor(2) as pool:
                rows=sorted(pool.map(send,[1,2]),key=lambda m:int(m["serverSequence"]))
            for item in rows: observe(item,start,"concurrent REST TEXT")
            history=rx.request("GET",messages+"?limit=10",200,b)["items"]
            for item in [ack,result["message"],*rows]:
                require(sum(x["messageId"]==item["messageId"] and x["serverSequence"]==item["serverSequence"]
                            for x in history)==1,"canonical HISTORY")
