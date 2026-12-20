"""Run after requests.py before retirement. Requires the pinned Git objects, JDK 21 and Gson."""
import subprocess as sp, tempfile, os, json
from pathlib import Path
exec(Path(__file__).with_name("requests.py").read_text().split('if "--alternate"')[0])
pin="1801c7275cc5e1192aa6e96ec5c47e9ae3fd8833"
gson=Path(os.environ["GSON_JAR"]).resolve(strict=True)
jdk=Path(os.environ["JAVA_HOME"])/"bin"
with tempfile.TemporaryDirectory() as temp:
    out=Path(temp)
    for path in ["inbox/PremiumInboxState","v4/MessagingContract","v4/RequestTransport"]:
        raw=sp.check_output(["git","show",pin+":app/src/main/java/com/nexa/chat/feature/messaging/"+path+".java"])
        (out/(path.split("/")[-1]+".java")).write_bytes(raw)
    (out/"Replay.java").write_text("""
package com.nexa.chat.feature.messaging.v4;
import com.google.gson.*;
import java.util.*;
import java.time.Instant;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
class Replay {
 public static void main(String[] args){
  Scanner input=new Scanner(System.in);
  var owner=new Scope(UUID.fromString(input.nextLine()),UUID.randomUUID(),UUID.randomUUID());
  var transport=new RequestTransport(owner,()->owner,new RequestTransport.Exchange(){
   public JsonObject get(Scope actor,String path){
    if(!actor.equals(owner)) throw new AssertionError();
    System.out.println(path);
    return JsonParser.parseString(input.nextLine()).getAsJsonObject();
   }
   public JsonObject post(Scope s,String p,JsonObject b){throw new AssertionError();}
  },new RequestTransport.Timing(){
   public Instant now(){throw new AssertionError();}
   public Instant created(UUID id){throw new AssertionError();}
   public Instant rejected(UUID id){throw new AssertionError();}
  });
  var first=transport.refresh();
  if(first.size()<3) throw new AssertionError();
  for(var row:first) transport.detail(row.id);
  transport.invalidate();
  if(transport.unread()!=null||transport.refresh().size()!=first.size()) throw new AssertionError();
  transport.close();
  if(transport.unread()!=null) throw new AssertionError();
 }
}
""")
    sp.run([jdk/"javac","-cp",gson,"-d",out,*out.glob("*.java")],check=True)
    with sp.Popen([jdk/"java","-cp",str(out)+os.pathsep+str(gson),"com.nexa.chat.feature.messaging.v4.Replay"],stdin=sp.PIPE,stdout=sp.PIPE,text=True) as proc:
        print(ids[1],file=proc.stdin,flush=True)
        try:
            for i,line in enumerate(proc.stdout):
                path=line.strip()
                assert path.startswith("/api/v1/message-requests") and i<100
                print(json.dumps((one,two)[i%2].request("GET",path,200,b)),file=proc.stdin,flush=True)
            assert proc.wait(timeout=15)==0
        finally:
            if proc.poll() is None: proc.kill()
print("PASS TV2 pinned RequestTransport JVM live HTTPS list/detail/invalidate/refetch across replicas")
