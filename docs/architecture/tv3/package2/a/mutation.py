"""Fresh isolated launcher only, before using C -> B in requests.py. Requires JDK 21, GSON_JAR and pinned TV2 Git objects."""
import subprocess as sp, tempfile, os, json, http.client, contextlib
from datetime import datetime, timedelta
from pathlib import Path
exec(Path(__file__).with_name("requests.py").read_text().split('if "--alternate"')[0])
pin="a6f5d6d4d15a68074d2ff6cc3a2ce744acca7a09"
gson=Path(os.environ["GSON_JAR"]).resolve(strict=True)
jdk=Path(os.environ["JAVA_HOME"])/"bin"
base="/api/v1/message-requests"
assert sql("select count(*) from p2_message_requests")=="0"
sql(f"""insert into nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
    values('{ids[2]}',true) on conflict(user_id) do update set discoverable=true""")
with tempfile.TemporaryDirectory() as temp:
    out=Path(temp)
    for path in ["inbox/PremiumInboxState","v4/MessagingContract","v4/RequestTransport"]:
        raw=sp.check_output(["git","show",pin+":app/src/main/java/com/nexa/chat/feature/messaging/"+path+".java"])
        (out/(path.split("/")[-1]+".java")).write_bytes(raw)
    (out/"Mutation.java").write_text("""
package com.nexa.chat.feature.messaging.v4;
import com.google.gson.*;
import java.util.*;
import java.time.Instant;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import static com.nexa.chat.feature.messaging.v4.MessagingContract.*;
class Mutation implements RequestTransport.Exchange, RequestTransport.Timing {
 static final Scanner in=new Scanner(System.in);
 final Scope owner;
 Scope live;
 final RequestTransport client;
 Mutation(){
   owner=live=new Scope(UUID.fromString(in.nextLine()),UUID.randomUUID(),UUID.randomUUID());
   client=new RequestTransport(owner,()->live,this,this);
 }
 String rpc(String method,String path,Object body){
   System.out.println(owner.account()+" "+method+" "+path+" "+body);
   return in.nextLine();
 }
 public JsonObject get(Scope s,String p){return post(s,p,null);}
 public JsonObject post(Scope s,String p,JsonObject body){
   if(!owner.equals(s)) throw new AssertionError();
   return JsonParser.parseString(rpc(body==null?"GET":"POST",p,body)).getAsJsonObject();
 }
 public Instant created(UUID id){return Instant.parse(rpc("created",id.toString(),null));}
 public Instant rejected(UUID id){return Instant.parse(rpc("rejected",id.toString(),null));}
 public Instant now(){return Instant.parse(rpc("now","-",null));}
 void retire(){
   live=null;
   try {client.refresh();throw new AssertionError();}catch(IllegalStateException expected){}
   assert client.unread()==null;
 }
 public static void main(String[] args){
   var sender=new Mutation();var recipient=new Mutation();
   UUID peer=recipient.owner.account();
   for(Action action:new Action[]{Action.REJECT,Action.ACCEPT}){
     sender.client.refresh();
     assert sender.client.submit(new Command(sender.owner,peer,Action.REQUEST,null,null));
     var row=recipient.client.refresh().stream().filter(r->r.status==Status.PENDING).findFirst().orElseThrow();
     assert recipient.client.detail(row.id).unread;
     assert !recipient.client.submit(new Command(recipient.owner,row.id,action,row.revision+1,null));
     assert recipient.client.submit(new Command(recipient.owner,row.id,action,row.revision,null));
     sender.client.invalidate();
     assert sender.client.unread()==null;
     sender.client.refresh();
     assert sender.client.detail(row.id).status==(action==Action.REJECT?Status.REJECTED:Status.ACCEPTED);
     if(action==Action.REJECT){
       assert !sender.client.submit(new Command(sender.owner,peer,Action.REQUEST,null,null));
       sender.rpc("age",row.id.toString(),null);
     }
   }
   assert recipient.client.refresh().size()==2;
   sender.retire();recipient.retire();
 }
}
""")
    sp.run([jdk/"javac","-cp",gson,"-d",out,*out.glob("*.java")],check=True)
    with sp.Popen([jdk/"java","-ea","-cp",str(out)+os.pathsep+str(gson),"com.nexa.chat.feature.messaging.v4.Mutation"],stdin=sp.PIPE,stdout=sp.PIPE,text=True) as proc:
        print(ids[2],ids[1],sep="\n",file=proc.stdin,flush=True)
        actions=[]
        try:
            for i,line in enumerate(proc.stdout):
                actor,method,path,body=line.strip().split(" ",3)
                token={ids[2]:c,ids[1]:b}[actor]
                node=(one,two)[i%2]
                assert i<80
                if method in ("GET","POST"):
                    assert path.startswith(base)
                    data=json.loads(body)
                    if method=="POST":
                        actions.append(path.split("/")[-1])
                        if "expectedRevision" in data:
                            node.request(method,path,409,token,dict(data,expectedRevision=data["expectedRevision"]+1,operationId=str(uuid4())))
                    result=json.dumps(node.request(method,path,200,token,data))
                elif method=="now":
                    result=sql("""select to_char(clock_timestamp() at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"')""")
                else:
                    from uuid import UUID
                    assert str(UUID(path))==path
                    if method=="age":
                        assert sql(f"""update p2_message_requests set created_at=created_at-interval '25 hours',
                            expires_at=expires_at-interval '25 hours',decided_at=decided_at-interval '25 hours'
                            where request_id='{path}' and state='REJECTED' returning 1""").startswith("1")
                        result="ok"
                    else:
                        with contextlib.closing(http.client.HTTPSConnection(node.origin.hostname,node.origin.port)) as conn:
                            conn.sock=node.tls()
                            conn.request("GET",base+"/"+path,headers={"Authorization":"Bearer "+token})
                            res=conn.getresponse()
                            assert res.status==200 and json.loads(res.read())["id"]==path
                            def at(field):return datetime.fromisoformat(res.getheader("X-Request-"+field+"-At"))
                            assert at("Expires")-at("Created")==timedelta(days=7)
                            if method=="rejected":
                                assert at("Resend")-at("Rejected")==timedelta(hours=24)
                            result=res.getheader("X-Request-"+method.title()+"-At")
                print(result,file=proc.stdin,flush=True)
            assert proc.wait(timeout=10)==0
        finally:
            if proc.poll() is None:proc.kill()
assert actions==["message-requests","reject","message-requests","accept"]
page=base+"?direction=INCOMING&limit=1"
first=one.request("GET",page,200,b)
assert first==two.request("GET",page,200,b)
tail=page+"&cursor="+first["nextCursor"]
assert two.request("GET",tail,200,b)["items"][0]["status"]=="REJECTED"
one.request("GET",tail,404,a)
print("PASS pinned TV2 SEND REJECT cooldown SEND ACCEPT revision timing paging refetch and scope retirement")
