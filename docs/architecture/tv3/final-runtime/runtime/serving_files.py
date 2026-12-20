"""Serving-only multi-file atomicity and authorized byte projection."""
from pathlib import Path
from PIL import Image
exec(Path(__file__).with_name("serving_premium.py").read_text().split("def run(grouped")[0])
def scope(p,user):
    row=group(p,user)
    return {"X-Membership-Period":row["membershipPeriod"],"X-Visibility-Revision":str(row["visibilityRevision"])}
sh,rh=scope(one,a),scope(two,b)
def image(fmt):
    buf=io.BytesIO()
    Image.new("RGB",(12,12),"blue").save(buf,format=fmt)
    return buf.getvalue()
mp4=bytes.fromhex("000000146674797069736f6d000000006d703432000000096d6f6f7600000000096d64617400")
data=[(pdf,"application/pdf"),(image("JPEG"),"image/jpeg"),(image("PNG"),"image/png"),(mp4,"video/mp4")]*2
files=[]
for content,mime in data:
    path=room+"/uploads/"+str(uuid4())
    doc=json.loads(blob(one,path,a,sh,content,mime))
    require(set(doc)=={"attachmentId"},"metadata leakage")
    files.append(doc["attachmentId"])
require(len(set(files))==8,"upload independence")
body=dict(messageType="MEDIA",attachmentIds=files,clientMessageId=str(uuid4()))
target=room+"/messages"
two.request("POST",target,400,a,dict(body,attachmentIds=files+[files[0]]),sh)
two.request("POST",target,400,a,dict(body,attachmentIds=files[:1]*2),sh)
two.request("POST",target,404,a,dict(body,attachmentIds=[files[0],str(uuid4())]),sh)
with ThreadPoolExecutor(2) as pool:
    x,y=pool.map(lambda node:node.request("POST",target,200,a,body,sh),[one,two])
require(x==y and x["message"]["messageId"]==x["acknowledgement"]["messageId"],"concurrent retry identity")
two.request("POST",target,409,a,dict(body,attachmentIds=files[::-1]),sh)
two.request("POST",target,409,a,dict(body,body="changed"),sh)
mid=x["message"]["messageId"]
link=target+"/"+mid+"/attachments"
meta=two.request("GET",link,200,b,headers=rh)
history=two.request("GET",target,200,b,headers=rh)["items"]
row=next(i for i in history if i["messageId"]==mid)
for item in (x["message"],x["acknowledgement"],row):
    require(item["messageType"]=="MEDIA" and item["attachments"]==meta and "body" not in item,"ordered canonical attachment metadata")
vector("ordered-media",row)
require([f["attachmentId"] for f in meta]==files,"order")
two.request("GET",link,404,c,headers=rh)
for file,(content,mime) in zip(meta,data):
    require(file["mimeType"]==mime and file["checksum"]==hashlib.sha256(content).hexdigest(),"metadata")
    require(blob(two,link+"/"+file["attachmentId"],b,rh)==content,"mismatch")
print("PASS GROUP 8 ordered PNG JPEG PDF MP4, cross-node concurrent replay, conflict and authorized streaming")
