from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
exec(src[src.index('groups="/api/v1/groups"'):src.index('\njoin()')])
owner={"X-Membership-Period":group(one,a)["membershipPeriod"]}
pending=one.request("POST",room+"/invitations",200,a,{"inviteeUserIds":[ids[1]]})[0]["id"]
url=room+"/invitations/"+pending
legacy.request("DELETE",url,404,a,headers=owner)
two.request("DELETE",url,404,c,headers=owner)
for node in (one,two):node.request("DELETE",url,204,a,headers=owner)
assert sql(f"select status from group_invitations where id='{pending}'")=="CANCELLED"
two.request("POST","/api/v1/group-invitations/"+pending+"/accept",409,b)
join()
period=group(two,b)["membershipPeriod"]
end=room+"/disband/"+str(uuid4())
two.request("PUT",end,404,b,headers={"X-Membership-Period":period})
one.request("PUT",end,404,a,headers={"X-Membership-Period":str(uuid4())})
msg={"membershipPeriodId":period,"clientMessageId":str(uuid4()),"messageType":"TEXT","body":"retained"}
two.request("POST",room+"/messages",201,b,msg)
for node in (one,two):node.request("PUT",end,204,a,headers=owner)
assert sql(f"select count(*) from group_candidate_membership_periods where conversation_id='{gid}' and ended_at is null")=="0"
assert sql(f"select count(*) from group_candidate_text_messages where conversation_id='{gid}'")=="1"
two.request("POST",room+"/messages",404,b,dict(msg,clientMessageId=str(uuid4())))
print("PASS pending cancellation, replay, accept denial, disband, stale period, member denial, retained data and send denial")
