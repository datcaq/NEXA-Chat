"""Run after provisioning a fresh private serving stack, never against the device lab."""
import sys
from pathlib import Path

root = Path(sys.argv[1]).resolve()
port = int(sys.argv[2])
if not 1024 <= port <= 65533 or not (root / "allow-picker-fixture").is_file():
    raise RuntimeError("Dedicated disposable picker fixture required")
src = Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split("def transmit():")[0].replace("36443,36444,36445", f"{port},{port+1},{port+2}"))
settings = "nexa_relationship_candidate.user_discovery_settings"
require(sql(f"select count(*) from {settings} where user_id='{ids[0]}' and discoverable") == "1",
        "initial discoverability")

def check(node, token, peer, eligible):
    contacts = node.request("GET", CONTACTS+"/friends", 200, token)
    require([p["id"] for p in contacts] == [peer], "unexpected contact set")
    found = []
    for page in range(100):
        response = node.request("GET", f"/api/v1/groups/people/friends?page={page}", 200, token)
        require(response["page"] == page and type(response["hasNext"]) is bool, "pagination")
        for person in response["items"]:
            require(person["eligible"] is True, "ineligible projection")
            found.append(person["id"])
        if not response["hasNext"]:
            break
    else:
        raise AssertionError("nonterminating pagination")
    require(found == ([peer] if eligible else []), "GROUP_INVITE mismatch")

def disclosure(value):
    require(sql(f"update {settings} set discoverable={value} where user_id='{ids[0]}' returning discoverable")
            == ("t" if value else "f"), "fixture update")

check(one,a,ids[1],True)
check(two,b,ids[0],True)
try:
    disclosure(False)
    check(one,b,ids[0],False)
    check(two,a,ids[1],True)
    print("PASS Contacts retained, GROUP_INVITE hidden only toward non-discoverable friend")
finally:
    disclosure(True)
check(two,b,ids[0],True)
check(one,a,ids[1],True)
require(two.request("GET","/api/v1/groups/people/friends?page=0",200,c)["items"] == [],"outsider")
print("PASS restored eligible pair, cross-node refetch and outsider isolation")
