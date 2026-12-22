"""Isolated foreground candidate only. Use --block, --unfriend or --privacy on disposable pairs."""
from pathlib import Path
import http.client,struct,zlib
exec(Path(__file__).with_name("avatar_legacy.py").read_text().split("last=0")[0])
exec(src[src.index("def sized("):src.index('avatar(encode("JPEG"),"image/jpeg",1,200)')])
assert not config["services"]["db"].get("ports")
opt={"X-Nexa-Peer-Avatar":"1"}
def refs():
    def get(url):return two.request("GET",url,200,b,headers=opt)
    row=next(x for x in get(inbox)["items"] if x["conversationId"]==cid)
    friend=next(x for x in get(CONTACTS+"/friends") if x["id"]==ids[0])
    detail=get(DIRECT+"/"+cid)
    listed=next(x for x in get(DIRECT+"?type=DIRECT")["items"] if x["id"]==cid)
    assert row["title"]==friend["displayName"]==detail["title"]==listed["title"]
    assert all(x.get("avatarRef")==row["avatarRef"] for x in [friend,detail,listed])
    return row["avatarRef"]
def read(ref,token,status,headers=opt,node=two):
    with contextlib.closing(http.client.HTTPSConnection(node.origin.hostname,node.origin.port)) as conn:
        conn.sock=node.tls()
        conn.request("GET",CONTACTS+"/avatars/"+ref,headers={"Authorization":"Bearer "+token,**headers})
        res=conn.getresponse()
        assert res.status==status,(res.status,status)
        assert "no-store" in res.getheader("Cache-Control","")
        return res.read()
def notice():
    item=json.loads(B.ws.recv())
    assert item["kind"]=="SUMMARY_CHANGED" and item["payload"]=={} and item["conversationId"]==cid
profile=one.request("GET",me,200,a)
v=profile["version"]
name="Peer "+str(uuid4())[:8]
v=one.request("PATCH",me,200,a,dict(displayName=name,expectedVersion=v))["version"]
notice()
old=refs()
for data,mime,expected in [(b"invalid","image/jpeg",422),(encode("PNG"),"text/plain",415),
                            (sized(2097153),"image/png",413)]:
    avatar(data,mime,v,expected)
assert refs()==old
for fmt,mime in [("PNG","image/png"),("JPEG","image/jpeg")]:
    content=encode(fmt)
    avatar(content,mime,v,200)
    notice()
    profile=two.request("GET",me,200,a)
    assert profile["version"]==v+1 and profile["displayName"]==name
    v=profile["version"]
    ref=refs()
    assert ref and len(ref)==64 and ref!=old
    assert read(ref,b,200)==binary("GET",me+"/avatar",a,200)==read(ref,b,200,node=one)
    read(ref,c,404)
    read(ref,b,404,{})
    if old:read(old,b,404)
    old=ref
    legacyRow=next(x for x in two.request("GET",inbox,200,b)["items"] if x["conversationId"]==cid)
    assert legacyRow["avatarRef"] is None and legacyRow["title"]==name
    print("PASS",fmt,"peer cross-node avatar, summary, title, C denial, legacy and replacement")
A.ws.close();B.ws.close()
phone,pw=list(credentials.items())[1]
other=two.request("POST","/api/v1/auth/login",200,body={"phoneE164":phone,"password":pw})
read(ref,other["accessToken"],200)
two.request("POST","/api/v1/auth/logout",204,body={"refreshToken":other["refreshToken"]})
read(ref,other["accessToken"],401)
print("PASS retired session")
pair=f"(select pair_id from nexa_relationship_candidate.direct_authority_grants where id='{right['directAuthorityId']}')"
if "--privacy" in sys.argv:
    sql(f"update nexa_relationship_candidate.direct_disclosure_policies set metadata_visible=false,metadata_revision=metadata_revision+1 where pair_id={pair}")
    read(ref,b,404)
    print("PASS metadata deny")
if "--unfriend" in sys.argv:
    sql(f"update nexa_relationship_candidate.friendships set active=false where pair_id={pair}")
    read(ref,b,404)
    print("PASS friendship retirement")
if "--block" in sys.argv:
    with ThreadPoolExecutor(max_workers=2) as pool:
        future=pool.submit(avatar,encode("PNG"),"image/png",v,200)
        two.request("PUT","/api/v1/users/me/blocks/"+ids[0],204,b)
        future.result()
    read(ref,b,404)
    assert all(x["id"]!=ids[0] for x in two.request("GET",CONTACTS+"/friends",200,b,headers=opt))
    print("PASS concurrent replacement and block")
