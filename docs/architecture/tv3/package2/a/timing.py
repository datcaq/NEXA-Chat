"""Run on the isolated candidate after requests.py before relationship changes."""
from pathlib import Path
from datetime import datetime,timedelta
import http.client,contextlib,json
exec(Path(__file__).with_name("requests.py").read_text().split('if "--alternate"')[0])
base="/api/v1/message-requests"
page=one.request("GET",base+"?direction=INCOMING&limit=20",200,b)
rows=[r for r in page["items"] if r["sender"]==ids[2]]
assert {r["status"] for r in rows}>={"ACCEPTED","REJECTED","EXPIRED"}
def detail(client,row,user,status):
    with contextlib.closing(http.client.HTTPSConnection(client.origin.hostname,client.origin.port or 443)) as conn:
        conn.sock=client.tls()
        conn.request("GET",base+"/"+row["id"],headers={"Authorization":"Bearer "+user})
        res=conn.getresponse()
        body=res.read()
        assert res.status==status and "no-store" in res.getheader("Cache-Control","")
        h={k.lower():v for k,v in res.getheaders() if k.lower().startswith("x-request-") and k.lower().endswith("-at")}
        if status==404:
            assert not h
            return
        assert json.loads(body)==row
        def at(k):
            stamp=res.getheader("X-Request-"+k+"-At")
            assert stamp.endswith("Z")
            return datetime.fromisoformat(stamp)
        assert at("Expires")-at("Created")==timedelta(days=7)
        if row["status"]=="REJECTED":
            assert at("Resend")-at("Rejected")==timedelta(hours=24)
        else:
            assert res.getheader("X-Request-Rejected-At") is None and res.getheader("X-Request-Resend-At") is None
        return h
for row in rows:
    assert detail(one,row,b,200)==detail(two,row,b,200)
    detail(two,row,a,404)
print("PASS two-node authoritative UTC timing, 7d TTL, 24h cooldown, unchanged JSON and unrelated denial")
