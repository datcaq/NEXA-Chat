"""Validate the offline Android examples against the combined private contract."""
import json
from pathlib import Path
from jsonschema import Draft202012Validator as Validator

assert __debug__
here = Path(__file__).parent
def read(path):
    return json.loads((here/path).read_text(encoding="utf-8"))

paths = read("../isolated.openapi.json")["paths"]
for name in ["groupqr", "peer"]:
    for route, methods in read(name+".openapi.json")["paths"].items():
        for method, definition in methods.items():
            assert paths[route][method] == dict(definition, security=[{"session": []}])

def check(schema, payload):
    Validator.check_schema(schema)
    Validator(schema, format_checker=Validator.FORMAT_CHECKER).validate(payload)

qr = read("groupqr.vectors.json")
assert qr["scannerPayload"] == qr["issued"]["opaque"] == qr["previewOrConfirm"]["opaque"]
for action in ["issue", "revoke", "refresh", "preview", "confirm"]:
    op, = [v["post"] for k,v in paths.items() if k.endswith("/qr/"+action)]
    check(op["requestBody"]["content"]["application/json"]["schema"], qr.get(action,qr["previewOrConfirm"]))
    if action == "issue":
        check(op["responses"]["200"]["content"]["application/json"]["schema"],qr["issued"])
peer = read("peer-vectors.json")
schema = paths["/api/v1/contacts/avatars/{avatarRef}"]["get"]["parameters"][0]["schema"]
assert peer["legacyInbox"]["avatarRef"] is None and peer["initial"] != peer["replacement"]
for key in ("initial","replacement"):
    check(schema,peer[key]["avatarRef"])
print("PASS private REST examples, projection and bearer requirements")
