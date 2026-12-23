
cid=one.request("GET","/api/v1/inbox?archived=true",200,a)["items"][0]["conversationId"]
for domain in ("archive","work-classification"):
    snap=two.request("GET","/api/v1/users/me/"+domain,200,a)
    require(cid in snap["conversations"] and snap["revision"]==3,"persisted snapshot")
    print(domain,snap)
require(int(sql("select count(*) from nexa_auth_candidate.sessions where revoked_at is not null"))>=2,"revoked rows")
print("PASS archive and Work after PostgreSQL and API restart")
