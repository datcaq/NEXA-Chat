"""Disposable, after the A/B probes. Two independent negative facts, no authority granted by SQL."""
from pathlib import Path
import http.client
assert __debug__
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split('caps="/api/v1/capabilities"')[0])
assert not config["services"]["db"].get("ports")
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_AVATARS_ENABLED"]=="true"
exec(src[src.index("import io, socket"):src.index("image=io.BytesIO()")])
exec(src[src.index("def avatar("):src.index("def sized(")])
opt={"X-Nexa-Peer-Avatar":"1"}
profile=one.request("GET",me,200,c)
avatar(encode("PNG"),"image/png",profile["version"],200,c)
# Same discoverable-C fixture as incoming_edges.py. No friendship, consent or grant seeded.
sql(f"""insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
        values('{ids[2]}',true) on conflict(user_id) do update set discoverable=true""")
for index,viewer in enumerate((a,b)):
    # Each viewer requests friendship with C through the normal consent workflow.
    rid=str(uuid4())
    one.request("POST",CONTACTS+"/friend-requests",200,viewer,{"recipientId":ids[2],"operationId":rid})
    two.request("POST",CONTACTS+"/friend-requests/"+rid+"/accept",200,c)
    direct=two.request("POST",DIRECT+"/direct",201,viewer,{"peerUserId":ids[2]})
    def locate():
        return next(person for person in one.request("GET",CONTACTS+"/friends",200,viewer,headers=opt)
                    if person["id"]==ids[2])
    ref=locate()["avatarRef"]
    resource=CONTACTS+"/avatars/"+ref
    assert binary("GET",resource,viewer,200,extra=opt,node=two)
    pair=f"(select pair_id from nexa_relationship_candidate.direct_authority_grants where id='{direct['directAuthorityId']}')"
    if index==0:
        sql(f"update nexa_relationship_candidate.direct_disclosure_policies set metadata_visible=false,metadata_revision=metadata_revision+1 where pair_id={pair}")
        assert not locate().get("avatarRef")
    else:
        sql(f"update nexa_relationship_candidate.friendships set active=false where pair_id={pair}")
        assert all(person["id"]!=ids[2] for person in two.request("GET",CONTACTS+"/friends",200,viewer,headers=opt))
    for node in (one,two):
        binary("GET",resource,viewer,404,extra=opt,node=node)
    print("PASS stale reference denied on both replicas after", "friendship retirement" if index else "metadata denial")
