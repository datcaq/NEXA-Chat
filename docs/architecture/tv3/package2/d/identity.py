"""Execute in isolated Package2 only. No QR or token output."""
from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
path="/api/v1/identity-codes"
legacy.request("POST",path,404,a)
private=one.request("POST",path,200,a)
code=two.request("POST",path,200,b)
def verify(node,user,token,status):
    return node.request("POST",path+"/verify",status,user,{"opaque":token})
verify(two,b,private["opaque"],404)
assert verify(one,a,code["opaque"],200)=={"peer":ids[1],"expiresAt":code["expiresAt"]}
verify(two,b,code["opaque"],404)
verify(two,a,code["opaque"]+"X",404)
verify(one,a,code["opaque"].replace("identity","invite"),404)
new=two.request("POST",path,200,b)
verify(one,a,code["opaque"],404)
verify(one,a,new["opaque"],200)
sql("update p2_identity_codes set issued_at=clock_timestamp()-interval '2 minutes',expires_at=clock_timestamp()-interval '1 minute' where retired_at is null")
verify(two,a,new["opaque"],404)
print("PASS QR current DISCOVER, cross-node, self, tamper, purpose, replace, expiry, legacy disabled")
