"""Old Android profile. No peer avatar is authorized through the self resource."""
from pathlib import Path
import http.client
exec(Path(__file__).with_name("relay.py").read_text().split("for x,y in [(A,B)")[0])
exec(src[src.index("import io, socket"):src.index("image=io.BytesIO()")])
exec(src[src.index("def avatar("):src.index("def sized(")])
last=0
for mime,fmt in (("image/png","PNG"),("image/jpeg","JPEG")):
    info=one.request("GET",me,200,a)
    name="Peer "+fmt
    v=one.request("PATCH",me,200,a,dict(displayName=name,expectedVersion=info["version"]))["version"]
    avatar(encode(fmt),mime,v,200)
    profile=two.request("GET",me,200,a)
    image=profile["avatar"]
    assert image["revision"]>last and image["contentType"]==mime
    last=image["revision"]
    assert binary("GET",me+"/avatar",a,200,node=two)
    for viewer in [b,c]:binary("GET",me+"/avatar",viewer,404,node=two)
    notice=json.loads(B.ws.recv())
    assert notice["kind"]=="SUMMARY_CHANGED" and notice["payload"]=={} and notice["conversationId"]==cid
    row=next(x for x in two.request("GET",inbox,200,b)["items"] if x["conversationId"]==cid)
    friend=next(x for x in two.request("GET",CONTACTS+"/friends",200,b) if x["id"]==ids[0])
    detail=two.request("GET",DIRECT+"/"+cid,200,b)
    listed=next(x for x in two.request("GET",DIRECT+"?type=DIRECT",200,b)["items"] if x["id"]==cid)
    assert row["avatarRef"] is None and row["title"]==friend["displayName"]==detail["title"]==listed["title"]==name
    for x in [friend,row,detail,listed]:
        assert image["id"] not in json.dumps(x) and "/me/avatar" not in json.dumps(x)
    print("PASS",fmt,"self revision and isolation; legacy peer DTO private")
A.ws.close();B.ws.close()
