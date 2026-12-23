"""Disposable serving stack after cross_node.py. No credentials in stdout."""
from pathlib import Path
import http.client
probe=Path(__file__).with_name("serving_probe.py").read_text()
exec(probe.split("def transmit():")[0])
exec(probe[probe.index("def binary("):probe.index('me="/api/v1/users/me"')])
headers={"X-Direct-Authority":left["directAuthorityId"]}
for i,(up,send) in enumerate([(one,one),(two,two),(two,one),(one,two)]):
    blobs=[b"%PDF-1.7\n"+b"safe "*(1800000 if i==3 else 100+i+j)+b"\n%%EOF\n" for j in range(2 if i==2 else 1)]
    files=[]
    for blob in blobs:
        extra={"Idempotency-Key":str(uuid4()),"X-Direct-Authority-Id":left["directAuthorityId"],
               "Content-Type":"application/pdf","X-File-Name":"sample.pdf","X-Content-SHA256":hashlib.sha256(blob).hexdigest()}
        path=DIRECT+"/"+cid+"/attachments"
        file=json.loads(binary("POST",path,a,201,blob,extra,node=up))
        files.append(file["attachmentId"])
    msg={"clientMessageId":str(uuid4()),"type":"MEDIA","attachmentIds":files,"body":"","replyToMessageId":None}
    print("uploaded",i,up.origin.port,send.origin.port,list(map(len,blobs)))
    if i==1:
        docker("restart","replica")
        docker("up","-d","--wait","--wait-timeout","200")
        require(send.recover(inbox,a),"uploader session after restart")
        current=send.request("POST",DIRECT+"/direct",200,a,{"peerUserId":ids[1]})
        require(current["directAuthorityId"]==left["directAuthorityId"],"grant remained current")
        print("PASS restart after upload and current grant check")
    sent=send.request("POST",messages,201,a,msg,headers)["message"]
    replay=up.request("POST",messages,200,a,msg,headers)["message"]
    require(sent["messageId"]==replay["messageId"],"operation replay")
    if len(files)>1:
        up.request("POST",messages,409,a,dict(msg,attachmentIds=files[::-1]),headers)
    for file,blob in zip(files,blobs):
        url=messages+"/"+sent["messageId"]+"/attachments/"+file
        require(binary("GET",url,b,200,node=up)==blob,"complete download")
        binary("GET",url,c,404,node=send)
    print("PASS media",i,"replay + recipient download + unrelated concealment")
