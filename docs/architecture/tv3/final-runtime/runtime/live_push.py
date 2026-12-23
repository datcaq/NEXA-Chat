"""Only after probe.py --wire-trial. No sync requests on these subscribers."""
from pathlib import Path
import io,wave,websocket,http.client
src=Path(__file__).with_name("probe.py").read_text()
exec(src.split("def transmit():")[0])
require(all(config["services"][name]["environment"].get("NEXA_PREMIUM_LAB_WIRE_TRIAL")=="true"
            for name in ("app","replica")),"opt-in only")
exec(src[src.index('def scope(item):'):src.index('def raw(')])
exec(src[src.index('groups="/api/v1/groups"'):src.index('period=group(one,a)')])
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
    sender,recipient=scope(source),scope(target)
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
            history=rx.request("GET",recipient+"/snapshot",200,viewer)
            matches=[x for x in history if x["id"]==mid]
            require(len(matches)==1 and matches[0]["sequence"]==payload["serverSequence"],"history identity")
            require(not observed or int(payload["serverSequence"])>int(observed[-1]["payload"]["serverSequence"]),"order")
            observed.append(event)
        def post(path,body):
            return tx.request("POST",sender+path,200,author,body)
        op={"clientMessageId":str(uuid4()),"body":"reply","replyToMessageId":before}
        reply=post("/reply",op)
        require(post("/reply",op)==reply,"retry")
        verify(reply["messageId"],"TEXT",before)
        base=root_url+"/messages/"+reply["messageId"]
        if not grouped:
            rx.request("PUT",base+"/delivery",204,viewer,headers=rh)
            tx.request("PUT",base+"/delivery",204,viewer,headers=rh)
            evidence=tx.request("GET",base+"/receipt",200,author,headers=sh)
            require(evidence["messageId"]==reply["messageId"] and evidence["deliveredAt"] and evidence["readAt"] is None,"delivered")
            rx.request("GET",base+"/receipt",404,viewer,headers=rh)
        mutation={"operationId":str(uuid4()),"expectedRevision":"0","emoji":"👍"}
        state=rx.request("PUT",base+"/reactions",200,viewer,mutation,rh)
        require(tx.request("GET",base+"/reactions",200,viewer,headers=rh)==state,"reaction reconciliation")
        rx.request("GET",base+"/reactions",404,c,headers=rh)
        point=post("/typed/"+str(uuid4())+"/LOCATION",{"consent":True,"point":{"latitude":0,"longitude":0}})
        verify(point["id"],"LOCATION")
        detail=rx.request("GET",root_url+"/messages/"+point["id"]+"/typed",200,viewer,headers=rh)
        require(detail["messageId"]==point["id"] and detail["serverSequence"]==point["seq"] and "id" not in detail,"typed DTO")
        cancelled=root_url+"/voice-uploads/"+str(uuid4())
        blob(tx,cancelled,author,sh,wav,"audio/wav")
        rx.request("DELETE",cancelled,204,author,headers=sh)
        opid=str(uuid4())
        blob(tx,root_url+"/voice-uploads/"+opid,author,sh,wav,"audio/wav")
        voice=post("/typed/"+opid+"/VOICE",None)
        verify(voice["id"],"VOICE")
        require(blob(rx,root_url+"/messages/"+voice["id"]+"/audio",viewer,rh)==wav,"audio bytes")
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
        # A sentinel verifies that no duplicate of the last accepted media remains queued.
        end=post("/reply",{"clientMessageId":str(uuid4()),"body":"end","replyToMessageId":reply["messageId"]})
        verify(end["messageId"],"TEXT",reply["messageId"])
        print("PASS unsolicited", "GROUP" if grouped else "DIRECT",tx.origin.port,rx.origin.port,
              [(e["payload"]["kind"],e["payload"]["serverSequence"]) for e in observed])
        vector("push-"+("group" if grouped else "direct")+"-"+str(tx.origin.port),observed)
for grouped in (False,True):
    run(grouped,one,two,a,b)
    run(grouped,two,one,b,a)
