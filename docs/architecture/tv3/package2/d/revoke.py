"""Run only on disposable Package 2. C blocks B. No QR payload is exported."""
from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
require(config["services"]["app"]["environment"].get("NEXA_PACKAGE2_ISOLATED")=="true","isolated only")
def grants():
    return sql("select count(*) from nexa_relationship_candidate.direct_authority_grants"),sql("select count(*) from nexa_relationship_candidate.direct_disclosure_policies where friendship_request is not null")
before=grants()
path="/api/v1/identity-codes"
code=one.request("POST",path,200,b)
body={"opaque":code["opaque"]}
expected={"peer":ids[1],"expiresAt":code["expiresAt"]}
require(two.request("POST",path+"/verify",200,c,body)==expected,"C discoverability projection")
require(grants()==before,"no grant or friendship via scan")
two.request("PUT","/api/v1/users/me/blocks/"+ids[1],204,c)
one.request("POST",path+"/verify",404,c,body)
require(one.request("POST",path+"/verify",200,a,body)==expected,"A unaffected")
print("PASS QR unrelated viewer, no grant, current block, A isolation")
