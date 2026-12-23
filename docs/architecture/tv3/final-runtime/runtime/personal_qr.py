"""Run once against a fresh disposable start.ps1 -Serving -Premium -Package2 stack."""
from pathlib import Path
import re
import sys
import yaml

root = Path(sys.argv[1]).resolve()
config = yaml.safe_load((root / "compose.yaml").read_text())
if not config["name"].startswith("nexa-day7-p0serv-"):
    raise ValueError("Disposable serving stack required")
for service in ("app", "replica"):
    env = config["services"][service]["environment"]
    if not all(env.get(k) == "true" for k in ("NEXA_PACKAGE2_ISOLATED", "NEXA_PACKAGE2_QR_ENABLED")):
        raise ValueError("Private QR nodes required")
ports = config["services"]["proxy"]["ports"]
if len(ports) != 3 or not all(re.fullmatch(r"127\.0\.0\.1:\d+:44[345]", p) for p in ports):
    raise ValueError("Three disposable loopback ports required")
# Reuse TLS, fixture bootstrap and three fresh JWTs without pre-authorizing friends.
setup = Path(__file__).with_name("serving_probe.py").read_text().split('caps="/api/v1/capabilities"')[0]
exec(setup.replace("(36443,36444,36445)", "tuple(int(p.split(':')[1]) for p in ports)"))

path = "/api/v1/identity-codes"
caps = "/api/v1/capabilities"
requests = CONTACTS + "/friend-requests"
key = "personal-qr.v1"
one.request("GET", caps, 401)
one.request("POST", path, 401)
require(key not in legacy.request("GET", caps, 200, a)["capabilities"], "legacy discovery")
legacy.request("POST", path, 404, a)
for node in (one, two):
    require(node.request("GET", caps, 200, a)["capabilities"].get(key) is True, "private discovery")

def issue(node, owner=b):
    result = node.request("POST", path, 200, owner)
    require(set(result) == {"opaque", "expiresAt"} and type(result["expiresAt"]) is int
            and re.fullmatch(r"nexa\.identity\.v1\.[A-Za-z0-9_-]{43}", result["opaque"]), "issue DTO")
    return result

def scan(node, code, viewer=a, status=200, route="verify"):
    value = node.request("POST", path + "/" + route, status, viewer, {"opaque": code["opaque"]})
    if status == 200:
        expected = {"peer": ids[1], "expiresAt": code["expiresAt"]}
        if route == "preview":
            expected["displayName"] = name
        require(value == expected, "disclosure allowlist")
    elif status == 404:
        require(value == {"code": "NOT_FOUND"}, "concealed denial")
    return value

name = sql(f"select coalesce(nullif(btrim(display_name),''),'NEXA Chat') from nexa_auth_candidate.accounts where user_id='{ids[1]}'")
scan(two, issue(one, a), b, 404, "preview")
old = issue(one)
scan(two, old)
scan(two, old, b, 404)
scan(two, old, None, 401)
scan(two, {"opaque": "nexa.invite.v1.invalid"}, a, 404)
two.request("POST", path + "/verify", 400, a, {"opaque":old["opaque"],"peer":ids[2]})
code = issue(two)
scan(one, old, a, 404)
require(sql(f"select expires_at-issued_at=interval '300 seconds' from p2_identity_codes where issuer='{ids[1]}' and retired_at is null") == "t", "TTL")
with ThreadPoolExecutor(4) as pool:
    list(pool.map(lambda node: scan(node, code), [one,two]*4))
one.request("DELETE", path, 204, c)
scan(two, code)
one.request("DELETE", path, 204, b)
scan(two, code, a, 404)
expired = issue(one)
sql(f"update p2_identity_codes set issued_at=clock_timestamp()-interval '301 seconds', expires_at=clock_timestamp()-interval '1 second' where issuer='{ids[1]}' and retired_at is null")
scan(two, expired, a, 404)
print("PASS discovery, private scope, issue, verify, denial, rotation, concurrent scans, account isolation, revoke, expiry")

code = issue(one)
docker("restart", "app", "replica")
docker("up", "-d", "--wait", "--wait-timeout", "150", "app", "replica")
scan(one, code)
before = sql("select count(*) from nexa_relationship_candidate.friend_requests")
preview = scan(two, code, c, route="preview")
require(sql("select count(*) from nexa_relationship_candidate.friend_requests") == before, "no implicit request")
operation = str(uuid4())
request = {"recipientId": preview["peer"], "operationId": operation}
require(one.request("POST", requests, 200, c, request) == {"id":operation,"status":"PENDING"}, "explicit request")
two.request("POST", requests + "/" + operation + "/reject", 200, b)
two.request("PUT", "/api/v1/users/me/blocks/" + ids[1], 204, c)
scan(one, code, c, 404, "preview")
scan(two, code, c, 404)
one.request("POST", requests, 404, c, dict(request,operationId=str(uuid4())))
scan(one, code)
print("PASS backend restart, authorized preview, explicit friend request, refusal, block and viewer isolation")

one.request("POST", "/api/v1/auth/logout", 204, body={"refreshToken":login[1]["refreshToken"]})
scan(two, code, a, 404)
two.request("POST", path, 401, b)
def sign_in():
    phone, password = list(credentials.items())[1]
    return legacy.request("POST", "/api/v1/auth/login", 200, body={"phoneE164":phone,"password":password})
issuer, other = sign_in(), sign_in()
fresh = issue(two, issuer["accessToken"])
one.request("DELETE", "/api/v1/users/me/sessions/" + issuer["sessionId"], 204, other["accessToken"])
scan(two, fresh, a, 404)
two.request("GET", caps, 401, issuer["accessToken"])
print("PASS logout, issuing session retirement, discovery retirement")
