"""C1, logout and invitation races on a new room. Run after lifecycle_races.py."""
from pathlib import Path
exec(Path(__file__).with_name("lifecycle_races.py").read_text().split("\nowner=active(one,a)")[0])
inv=invite()
base="/api/v1/group-invitations/"+inv
result=race("accept/reject",lambda:request(one,"POST",base+"/accept",b,[200,409]),
            lambda:request(two,"POST",base+"/reject",b,[200,409]))
require(sorted(result)==[200,409],"one terminal decision")
if result[1]==200:join()
old=getperiod()
owner=active(one,a)["membershipPeriodId"]
record=send(one,a,owner)
item=group(two,b)
body={"membershipPeriodId":old,"throughMessageId":record["messageId"],"visibilityRevision":item["visibilityRevision"],
      "observedMessageIds":[record["messageId"]]}
one.request("POST",leave(old),204,b)
inv=invite()
result=race("read/rejoin",lambda:request(two,"PUT",room+"/read-cursor",b,[404],body),
            lambda:request(one,"POST","/api/v1/group-invitations/"+inv+"/accept",b,[200]))
fresh=getperiod()
require(fresh!=old and group(two,b)["readThrough"] is None,"no cross-period cursor")
device=list(credentials.items())[1]
other=two.request("POST","/api/v1/auth/login",200,body=dict(zip(("phoneE164","password"),device)))
session=other["accessToken"]
packet=payload(fresh)
result=race("logout/send",lambda:request(two,"POST",messages,session,[201,401],packet),
            lambda:request(legacy,"POST","/api/v1/auth/logout",None,[204],{"refreshToken":other["refreshToken"]}))
one.request("POST",messages,401,session,packet)
require(active(one,b)["membershipPeriodId"]==fresh,"unrelated session changed")
print("PASS read/rejoin and logout isolation")
