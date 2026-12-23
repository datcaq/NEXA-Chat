"""Exercise authenticated binary GET before and after disband."""
from pathlib import Path
import io,wave,http.client
exec(Path(__file__).with_name("closure.py").read_text().split("legacy.request")[0])
require(config["services"]["app"]["environment"].get("NEXA_PACKAGE2_ISOLATED")=="true","isolated only")
two.request("POST","/api/v1/group-invitations/"+pending+"/accept",200,b)
premium=Path("docs/architecture/tv3/final-runtime/runtime/serving_premium.py").read_text()
exec(premium[premium.index("pdf=b"):premium.index("def run(grouped")])
def scope(node,actor):
    row=group(node,actor)
    return {"X-Membership-Period":row["membershipPeriod"],"X-Visibility-Revision":str(row["visibilityRevision"])}
sh,rh=scope(one,a),scope(two,b)
file=json.loads(blob(one,room+"/uploads/"+str(uuid4()),a,sh,pdf,"application/pdf"))["attachmentId"]
op=dict(messageType="MEDIA",attachmentIds=[file],clientMessageId=str(uuid4()))
result=one.request("POST",room+"/messages",200,a,op,sh)
mid=result["message"]["messageId"]
path=room+"/messages/"+mid+"/attachments/"+file
assert blob(two,path,b,rh)==pdf
one.request("PUT",room+"/disband/"+str(uuid4()),204,a,headers=owner)
two.request("GET",path,404,b,headers=rh)
one.request("GET",path,404,a,headers=sh)
two.request("POST",room+"/messages",404,a,op,sh)
assert sql(f"select count(*) from candidate_group_upload where conversation_id='{gid}' and message_id='{mid}' and id='{file}'")=="1"
print("PASS retained linkage, retired download denied to owner and member, retry concealed")
