"""Isolated QR issuance, explicit revocation and issuing-session retirement."""
from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("caps=")[0])
require(config["services"]["app"]["environment"].get("NEXA_PACKAGE2_ISOLATED")=="true","isolated only")
path="/api/v1/identity-codes"
def issue(node):
    return node.request("POST",path,200,b)
def verify(node,code,status):
    return node.request("POST",path+"/verify",status,a,{"opaque":code["opaque"]})
with ThreadPoolExecutor(2) as pool:
    codes=list(pool.map(issue,(one,two)))
assert len({x["opaque"] for x in codes})==2
row=sql(f"select encode(digest,'hex') from p2_identity_codes where issuer='{ids[1]}' and retired_at is null and expires_at-issued_at=interval '300 seconds'")
current,old=sorted(codes,key=lambda x:hashlib.sha256(x["opaque"].encode()).hexdigest()!=row)
print("WITNESS",sql(f"""select clock_timestamp(),q.xmin::text,q.issued_at,q.expires_at,
    q.issued_at<=clock_timestamp(),s.revoked_at is null,s.absolute_expires_at>clock_timestamp()
    from p2_identity_codes q join nexa_auth_candidate.sessions s on q.issuing_session=s.id
    where issuer='{ids[1]}' and retired_at is null"""))
assert sql(f"select count(*) from p2_identity_codes where issuer='{ids[1]}' and retired_at is null")=="1"
verify(two,old,404)
for node in (one,two):
    assert verify(node,current,200)=={"peer":ids[1],"expiresAt":current["expiresAt"]}
two.request("DELETE",path,204,b)
verify(one,current,404)
fresh=issue(two)
one.request("POST","/api/v1/auth/logout",204,body={"refreshToken":login[1]["refreshToken"]})
verify(two,fresh,404)
assert sql(f"select count(*) from p2_identity_codes where issuer='{ids[1]}' and retired_at is null")=="0"
print("PASS 300 seconds, parallel rotation, repeated scan, explicit revoke and issuing-session logout")
