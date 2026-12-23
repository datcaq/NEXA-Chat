"""Compile pinned TV2 JVM sources and exercise the internal TV3 signal adapter. No device or network claim."""
import os, subprocess as sp, tempfile, sys, zipfile
from pathlib import Path
pin="1801c7275cc5e1192aa6e96ec5c47e9ae3fd8833"
jdk=Path(os.environ["JAVA_HOME"])/"bin"
cache=Path(os.environ.get("GRADLE_USER_HOME",Path.home()/".gradle"))/"caches/modules-2/files-2.1"
with tempfile.TemporaryDirectory() as work:
    root=Path(work)
    cp=[root,next((Path(os.environ["LOCALAPPDATA"])/"Android/Sdk/platforms").glob("android-*/android.jar")),next(cache.rglob("junit-4.13.2.jar")),next(cache.rglob("hamcrest-core-1.3.jar"))]
    artifact=Path(sys.argv[1])
    if artifact.is_dir(): cp.append(artifact)
    else:
        with zipfile.ZipFile(artifact) as jar:
            for name in jar.namelist():
                if name.startswith("BOOT-INF/classes/com/nexa/chat/backend/messaging/") and name.endswith(".class"):
                    jar.extract(name,root)
                if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"):
                    cp.append(jar.extract(name,root))
        cp.append(root/"BOOT-INF/classes")
    files=sp.check_output(["git","ls-tree","-r","--name-only",pin],text=True).splitlines()
    for name in files:
        if Path(name).name in {"CallLifecycleCoordinator.java","CallController.java"} or not name.endswith(".java"):continue
        if ("/src/main/java/com/nexa/chat/feature/calling/" in name
                or name.endswith(("/CallingCoreTest.java","/messaging/advanced/ChatAdmission.java","/messaging/inbox/PremiumInboxState.java"))):
            (root/Path(name).name).write_bytes(sp.check_output(["git","show",pin+":"+name]))
    (root/"Fixture.java").write_text("""
package com.nexa.chat.feature.calling;
import java.util.*;
import static com.nexa.chat.feature.calling.CallSignalingPort.Kind.*;
public final class Fixture extends CallingCoreTest {
 public UUID[] startCall(){
   open(true,false,true);
   if(!call.start() || !event(ACCEPT))throw new AssertionError();
   created.accept("local");
   return new UUID[]{admission.id,owner.conversation,owner.lineage,self,other};
 }
 public boolean dispatch(UUID id,UUID room,UUID authority,UUID operation,UUID eventId,long revision,
                         UUID from,String kind,String sdp,String mid,int index,String candidate){
   return socket.receive(admission,from,new CallSignalingDispatcher.Signal(id,room,authority,operation,
       eventId,revision,CallSignalingPort.Kind.valueOf(kind),sdp,
       candidate==null?null:new IceCandidateQueue.Candidate(mid,index,candidate)));
 }
 public void finish(){
   call.connected();applied.run();
   if(!trace.contains("remoteAnswer")||!trace.contains("ice")) throw new AssertionError();
   socket.close();
 }
}
""")
    (root/"Bridge.java").write_text("""
package com.nexa.chat.backend.messaging;
import com.nexa.chat.feature.calling.Fixture;
import java.util.*;
import static com.nexa.chat.backend.messaging.CallNegotiation.*;
import static com.nexa.chat.backend.messaging.PackageCalls.*;
import static java.util.UUID.randomUUID;
public class Bridge {
 static boolean route(Fixture f,DirectCallSignals.Event e,Endpoint target){
   var c=e.ice();
   return target.generation().equals(e.connectionGeneration()) &&
      f.dispatch(e.callId(),e.conversationId(),e.authorityId(),e.operationId(),e.eventId(),e.revision(),
        e.sender(),e.type().name(),e.sdp(),c==null?null:c.mid(),c==null?0:c.index(),c==null?null:c.sdp());
 }
 public static void main(String[] args){
   var f=new Fixture(); var v=f.startCall();
   var a=new Endpoint(new Actor(v[3],randomUUID(),new Binding(v[1],v[2],5),false),randomUUID(),randomUUID());
   var b=new Endpoint(new Actor(v[4],randomUUID(),new Binding(v[1],randomUUID(),6),false),randomUUID(),randomUUID());
   var call=new Snapshot(v[0],Mode.VOICE,State.ACCEPTED,2,java.time.Instant.EPOCH,null,null);
   var relay=new DirectCallSignals(v[0],a,b,2,8);
   relay.admit(call,a,b,new DirectCallSignals.Input(v[0],v[1],v[2],a.generation(),randomUUID(),Kind.OFFER,"local",null)).orElseThrow();
   var answer=relay.admit(call,b,a,new DirectCallSignals.Input(v[0],v[1],b.actor().binding().lineage(),b.generation(),
       randomUUID(),Kind.ANSWER,"remote",null)).orElseThrow();
   if(route(f,answer,b)||!route(f,answer,a)||route(f,answer,a))throw new AssertionError();
   var ice=relay.admit(call,b,a,new DirectCallSignals.Input(v[0],v[1],b.actor().binding().lineage(),b.generation(),
       randomUUID(),Kind.ICE,null,new DirectCallSignals.Ice("audio",0,"candidate"))).orElseThrow();
   if(!route(f,ice,a))throw new AssertionError();
   f.finish();
 }
}
""")
    path=os.pathsep.join(map(str,cp))
    sp.run([jdk/"javac","-cp",path,"-d",root,*root.glob("*.java")],check=True)
    sp.run([jdk/"java","-cp",path,"com.nexa.chat.backend.messaging.Bridge"],check=True)
    print("PASS TV2 dispatcher JVM mapping, ANSWER, ICE, generation and duplicate rejection. Synthetic peer only.")
