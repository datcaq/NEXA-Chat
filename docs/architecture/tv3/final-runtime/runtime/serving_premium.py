"""Serving only. Real HTTPS writes and remote WSS before scoped HISTORY."""
from pathlib import Path
import io,wave,websocket,http.client
src=Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
discovery(one,True)
discovery(two,True)
sender_probe="--group-sender" in sys.argv
me="/api/v1/users/me"
def rename(node,user,name):
    version=node.request("GET",me,200,user)["version"]
    node.request("PATCH",me,200,user,{"expectedVersion":version,"displayName":name})
if sender_probe:
    for node in (one,two):
        require(node.request("GET",caps,200,a)["capabilities"].get("group-inbox-sender.v1"),"sender gate")
    rename(one,a,"CqDat")
    rename(two,b,"Phuc")
one.request("POST",messages,201,a,dict(type="TEXT",clientMessageId=str(uuid4()),body="start",replyToMessageId=None,attachmentIds=[]),{"X-Direct-Authority":left["directAuthorityId"]})
src=Path(__file__).with_name("probe.py").read_text()
exec(src[src.index('groups="/api/v1/groups"'):src.index('period=group(one,a)')])
one.request("POST",room+"/messages",201,a,{"membershipPeriodId":group(one,a)["membershipPeriod"],
            "clientMessageId":str(uuid4()),"messageType":"TEXT","body":"first"})
one.request("POST",messages,201,a,dict(type="TEXT",clientMessageId=str(uuid4()),body="start",replyToMessageId=None,attachmentIds=[]),{"X-Direct-Authority":left["directAuthorityId"]})
one.request("POST",room+"/messages",201,a,{"membershipPeriodId":group(one,a)["membershipPeriod"],
            "clientMessageId":str(uuid4()),"messageType":"TEXT","body":"first"})
pdf=b"%PDF-1.7\n"+b"hello"*100+b"\n%%EOF\n"
out=io.BytesIO()
with wave.open(out,"wb") as f:
    f.setparams((1,2,16000,0,"NONE",""))
    f.writeframes(bytes(32000))
wav=out.getvalue()
def blob(node,url,token,h,data=None,mime=None):
    with contextlib.closing(http.client.HTTPSConnection(node.origin.hostname,node.origin.port)) as conn:
        conn.sock=node.tls()
        headers={**h,"Authorization":"Bearer "+token}
        if data: headers.update({"Content-Type":mime,"X-Content-SHA256":hashlib.sha256(data).hexdigest()})
        conn.request("PUT" if data else "GET",url,data,headers)
        res=conn.getresponse()
        require(res.status==200,"binary "+str(res.status)+" "+url.split("/")[-2])
        return res.read()
def run(grouped,tx,rx,author,viewer):
    conversation=gid if grouped else cid
    root_url=room if grouped else DIRECT+"/"+cid
    def current(node,user):
        return next(x for x in node.request("GET",inbox,200,user)["items"] if x["conversationId"]==conversation)
    def headers(item):
        return {"X-Visibility-Revision":str(item["visibilityRevision"]),
                ("X-Membership-Period" if grouped else "X-Direct-Authority"):
                item["membershipPeriod" if grouped else "directAuthorityId"]}
    source=current(tx,author)
    target=current(rx,viewer)

    sh,rh=headers(source),headers(target)
    before=target["lastVisibleMessage"]["id"]
    observed=[]
    with contextlib.closing(websocket.create_connection("wss://"+rx.origin.netloc+"/realtime",socket=rx.tls(),
            timeout=18,subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+viewer})) as ws:
        require(ws.getsubprotocol()=="nexa.premium.v1","negotiation")
        gen=rx.frame(ws,"connection.ready")["connectionGeneration"]
        sid=rx.request("POST","/realtime/subscriptions",201,viewer,{"conversationId":conversation},
               {"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})["subscriptionId"]
        def verify(mid,kind,parent=None):
            event=json.loads(ws.recv())
            require(event["type"]=="timeline.live" and event["subscriptionId"]==sid and
                    event["connectionGeneration"]==gen and event["conversationId"]==conversation,"bound push")
            payload=event["payload"]
            require(payload["messageId"]==mid and payload["kind"]==kind and payload["replyToMessageId"]==parent,
                    "push identity "+kind)
            require(set(payload)=={"messageId","serverSequence","createdAt","kind","replyToMessageId"},"metadata only")
            history=rx.request("GET",root_url+"/messages",200,viewer,headers=rh)["items"]
            matches=[x for x in history if x["messageId"]==mid]
            require(len(matches)==1 and matches[0]["serverSequence"]==payload["serverSequence"],"history identity")
            require(matches[0]["replyToMessageId"]==parent,"history reply target")
            require(not observed or int(payload["serverSequence"])>int(observed[-1]["payload"]["serverSequence"]),"order")
            require(matches[0]["messageType" if grouped else "type"]==kind,"canonical type in history")
            require(matches[0]["createdAt"]==payload["createdAt"],"canonical HISTORY/LIVE timestamp")
            if sender_probe:
                own=current(tx,author)["lastVisibleMessage"]
                peer=current(rx,viewer)["lastVisibleMessage"]
                name=("CqDat" if author==a else "Phuc") if grouped else None
                require(own["id"]==mid and own["own"] and own["senderDisplayName"] is None,"own sender suppressed")
                require(peer["id"]==mid and not peer["own"] and peer["senderDisplayName"]==name,"peer "+kind)
                print("PASS sender", "GROUP" if grouped else "DIRECT",kind)
            observed.append(event)
        def post(path,body):
            kind={"reply":"TEXT","media":"MEDIA"}.get(path.split("/")[1],path.split("/")[-1])
            data=dict(body or {})
            if "clientMessageId" not in data: data["clientMessageId"]=path.split("/")[2]
            data["messageType" if grouped else "type"]=kind
            result=tx.request("POST",root_url+"/messages",200,author,data,sh)
            message=result["message"]
            require(all(message[k]==result["acknowledgement"][k] for k in ("messageId","serverSequence","replyToMessageId")),"ACK")
            return message
        op={"clientMessageId":str(uuid4()),"body":"reply","replyToMessageId":before}
        reply=post("/reply",op)
        require(post("/reply",op)==reply,"retry")
        verify(reply["messageId"],"TEXT",before)
        def rejected(fields,kind,status,user=author):
            tx.request("POST",root_url+"/messages",status,user,
                {**fields,("messageType" if grouped else "type"):kind},sh)
        rejected(dict(op,replyToMessageId=reply["messageId"]),"TEXT",404)
        prior_rows=tx.request("GET",root_url+"/messages",200,author,headers=sh)["items"]
        alternate=next(x["messageId"] for x in prior_rows if x["messageId"] not in {reply["messageId"],before})
        rejected(dict(op,replyToMessageId=alternate),"TEXT",409)
        print("PASS self-reference concealed, different visible earlier reply target conflicts")
        rejected(dict(op,clientMessageId=str(uuid4()),replyToMessageId=str(uuid4())),"TEXT",404)
        rejected(dict(op,clientMessageId=str(uuid4())),"TEXT",404,c)
        rejected(dict(clientMessageId=str(uuid4()),consent=False,point=dict(latitude=0,longitude=0)),"LOCATION",400)
        rejected(dict(clientMessageId=str(uuid4()),consent=True,point=dict(latitude=91,longitude=0)),"LOCATION",400)
        rejected(dict(clientMessageId=str(uuid4())),"VOICE",404)
        rx.request("GET",root_url+"/messages",404,c,headers=rh)
        if grouped:
            rejected(dict(clientMessageId=str(uuid4()),attachmentIds=[]),"MEDIA",400)

        base=root_url+"/messages/"+reply["messageId"]
        if not grouped:
            rx.request("PUT",base+"/delivery",204,viewer,headers=rh)
            tx.request("PUT",base+"/delivery",204,viewer,headers=rh)
            evidence=tx.request("GET",base+"/receipt",200,author,headers=sh)
            require(evidence["messageId"]==reply["messageId"] and evidence["deliveredAt"] and evidence["readAt"] is None,"delivered")
            rx.request("GET",base+"/receipt",404,viewer,headers=rh)
        event_ids=set()
        def invalidated():
            event=json.loads(ws.recv())
            require(set(event)=={"eventId","kind","conversationType","conversationId","lineage","visibilityRevision","revision","payload"}
                    and event["payload"]=={} and event["kind"]=="SUMMARY_CHANGED"
                    and event["conversationId"]==conversation and event["conversationType"]==("GROUP" if grouped else "DIRECT")
                    and event["lineage"]==rh.get("X-Membership-Period",rh.get("X-Direct-Authority"))
                    and event["visibilityRevision"]==rh["X-Visibility-Revision"]
                    and event["revision"].isdigit() and event["eventId"] not in event_ids,"reaction invalidation")
            event_ids.add(event["eventId"])
            return event
        mutation={"operationId":str(uuid4()),"expectedRevision":"0","emoji":"👍"}
        state=rx.request("PUT",base+"/reactions",200,viewer,mutation,rh)
        invalidated()
        require(tx.request("GET",base+"/reactions",200,viewer,headers=rh)==state,"reaction reconciliation")
        rx.request("GET",base+"/reactions",404,c,headers=rh)
        require(tx.request("PUT",base+"/reactions",200,viewer,mutation,rh)==state,"reaction replay")
        stale=dict(mutation,operationId=str(uuid4()))
        tx.request("PUT",base+"/reactions",409,viewer,stale,rh)
        for emoji in ("❤️","😆","😮","😢","😡",None):
            mutation=dict(operationId=str(uuid4()),expectedRevision=state["revision"],emoji=emoji)
            state=tx.request("PUT",base+"/reactions",200,viewer,mutation,rh)
            invalidated()
            peer=rx.request("GET",base+"/reactions",200,author,headers=sh)
            require(state["mine"]==emoji and peer["counts"]==({} if grouped or emoji is None else {emoji:"1"}),"reaction audience")
        history_capacity(4)
        point=post("/typed/"+str(uuid4())+"/LOCATION",{"consent":True,"point":{"latitude":0,"longitude":0}})
        verify(point["messageId"],"LOCATION")
        detail=rx.request("GET",root_url+"/messages/"+point["messageId"]+"/typed",200,viewer,headers=rh)
        require(detail["messageId"]==point["messageId"] and detail["serverSequence"]==point["serverSequence"] and "id" not in detail,"typed DTO")
        require(detail["createdAt"]==point["createdAt"]==observed[-1]["payload"]["createdAt"],"location instant")
        require(detail["latitude"]==0 and detail["longitude"]==0 and detail["sha256"] is None,"location projection")
        rx.request("GET",root_url+"/messages/"+point["messageId"]+"/typed",404,c,headers=rh)
        cancelled=root_url+"/voice-uploads/"+str(uuid4())
        blob(tx,cancelled,author,sh,wav,"audio/wav")
        rx.request("DELETE",cancelled,204,author,headers=sh)
        opid=str(uuid4())
        blob(tx,root_url+"/voice-uploads/"+opid,author,sh,wav,"audio/wav")
        history_capacity(7)
        voice=post("/typed/"+opid+"/VOICE",None)
        verify(voice["messageId"],"VOICE")
        voicepath=root_url+"/messages/"+voice["messageId"]
        info=rx.request("GET",voicepath+"/typed",200,viewer,headers=rh)
        require([info[k] for k in ("mime","codec","rate","samples","millis","bytes","sha256")]==
            ["audio/wav","PCM_S16LE",16000,16000,1000,len(wav),hashlib.sha256(wav).hexdigest()],"voice metadata")
        require(info["createdAt"]==voice["createdAt"]==observed[-1]["payload"]["createdAt"],"voice instant")
        require(info["serverSequence"]==voice["serverSequence"] and info["messageId"]==voice["messageId"],"voice identity")
        rx.request("GET",voicepath+"/audio",404,c,headers=rh)
        rx.request("GET",voicepath+"/typed",404,c,headers=rh)
        vector("voice-"+("group" if grouped else "direct"),info)
        require(blob(rx,root_url+"/messages/"+voice["messageId"]+"/audio",viewer,rh)==wav,"audio bytes")
        history_capacity(4)
        if not grouped:
            upload={"Content-Type":"application/pdf","X-Content-SHA256":hashlib.sha256(pdf).hexdigest(),
                    "Idempotency-Key":str(uuid4()),"X-File-Name":"sample.pdf",
                    "X-Direct-Authority-Id":source["directAuthorityId"],"Authorization":"Bearer "+author}
            with contextlib.closing(http.client.HTTPSConnection(tx.origin.hostname,tx.origin.port)) as conn:
                conn.sock=tx.tls()
                conn.request("POST",root_url+"/attachments",pdf,upload)
                response=conn.getresponse()
                require(response.status==201,"DIRECT upload "+str(response.status))
                file=json.loads(response.read())["attachmentId"]
            data={"clientMessageId":str(uuid4()),"type":"MEDIA","attachmentIds":[file],"body":"","replyToMessageId":None}
            mid=tx.request("POST",root_url+"/messages",201,author,data,{"X-Direct-Authority":source["directAuthorityId"]})["message"]["messageId"]
            verify(mid,"MEDIA")
        if grouped:
            empty=root_url+"/uploads/"+str(uuid4())
            blob(tx,empty,author,sh,pdf,"application/pdf")
            rx.request("DELETE",empty,204,author,headers=sh)
            file=json.loads(blob(tx,root_url+"/uploads/"+str(uuid4()),author,sh,pdf,"application/pdf"))["attachmentId"]
            media=post("/media",{"clientMessageId":str(uuid4()),"attachmentIds":[file]})
            mid=media["messageId"]
            verify(mid,"MEDIA")
            path=root_url+"/messages/"+mid+"/attachments"
            files=rx.request("GET",path,200,viewer,headers=rh)
            require(files==[{"attachmentId":file,"mimeType":"application/pdf","sizeBytes":len(pdf),
                           "checksum":hashlib.sha256(pdf).hexdigest()}],"metadata")
            require(blob(rx,path+"/"+file,viewer,rh)==pdf,"stream")
        # Peer changes must refresh DIRECT at unchanged viewer revision. A following
        # timeline.live sentinel detects any forbidden GROUP peer invalidation.
        prior=state["revision"]
        for emoji,revision in [("👍","0"),(None,"1")]:
            tx.request("PUT",base+"/reactions",200,author,
                dict(operationId=str(uuid4()),expectedRevision=revision,emoji=emoji),sh)
            if not grouped:
                vector("refresh-"+str(tx.origin.port),invalidated())
            view=rx.request("GET",base+"/reactions",200,viewer,headers=rh)
            require(view["revision"]==prior and view["counts"]==({} if grouped or emoji is None else {emoji:"1"}),"peer refresh")
        print("PASS authorized reaction invalidation",len(event_ids),grouped)
        # A sentinel verifies that no duplicate of the last accepted media remains queued.
        end=post("/reply",{"clientMessageId":str(uuid4()),"body":"end","replyToMessageId":reply["messageId"]})
        verify(end["messageId"],"TEXT",reply["messageId"])
        print("PASS unsolicited", "GROUP" if grouped else "DIRECT",tx.origin.port,rx.origin.port,
              [(e["payload"]["kind"],e["payload"]["serverSequence"]) for e in observed])
        sync=dict(conversationId=conversation,lineage=rh.get("X-Membership-Period",rh.get("X-Direct-Authority")),
                  visibilityRevision=rh["X-Visibility-Revision"])
        ws.send(json.dumps(dict(sync,type="timeline.sync",afterSequence=observed[-2]["payload"]["serverSequence"])))
        replay=json.loads(ws.recv())
        require(replay["type"]=="timeline.page" and replay["subscriptionId"]==sid and replay["connectionGeneration"]==gen and
                [x["id"] for x in replay["items"]]==[end["messageId"]],"canonical replay")
        print("PASS current scope replay, six reactions, self/peer visibility, invalid consent and denied C")
        vector("push-"+("group" if grouped else "direct")+"-"+str(tx.origin.port),observed)
vector("typed-room",gid)
for grouped in (False,True):
    run(grouped,one,two,a,b)
    run(grouped,two,one,b,a)
