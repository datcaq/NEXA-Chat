"""Additional B-only proof durability and competing credential test after policy.py."""
import sys
from pathlib import Path
src = Path(__file__).with_name("serving_probe.py").read_text().replace("3644","2544")
exec(src.split('fixture=Path(')[0])
private=root/"accounts.json"
credentials=json.loads(private.read_text())
phone,pw=list(credentials.items())[1]
login="/api/v1/auth/login"
token=legacy.request("POST",login,200,body={"phoneE164":phone,"password":pw})["accessToken"]
def issue():
    return one.request("POST","/api/v1/auth/reauth",200,token,
                       {"password":pw,"purpose":"PASSWORD_CHANGE"})["proof"]
keys=[issue(),issue()]
docker("restart","db")
docker("restart","app","replica","legacy")
docker("up","-d","--wait","--wait-timeout","210")
require(two.recover("/api/v1/inbox",token),"session recovery")
values=[secrets.token_hex(18),secrets.token_hex(18)]
def attempt(i):
    try:
        (one,two)[i].request("POST","/api/v1/users/me/password",204,token,{"proof":keys[i],"newPassword":values[i]})
        return i
    except RuntimeError as exc:
        if "received 401" not in str(exc):raise
        return -1
with ThreadPoolExecutor(2) as pool:
    outcomes=list(pool.map(attempt,[0,1]))
require(outcomes.count(-1)==1,"single winner")
for i,value in enumerate(values):
    legacy.request("POST",login,200 if i in outcomes else 401,body={"phoneE164":phone,"password":value})
logs=docker("logs","--no-color","app","legacy","replica")
require(all(x.encode() not in logs for x in keys+values+[pw]),"sensitive logs")
print("PASS durable proofs across database and app restart, distinct proofs and competing replacements, one winner")
