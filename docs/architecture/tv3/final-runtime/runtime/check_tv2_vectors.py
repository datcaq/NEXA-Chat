"""Compile unmodified TV2 sources from Git into a temporary directory. Does not build or alter the app."""
from pathlib import Path
import os,subprocess as sp,sys,tempfile

pin="634b11a6889649e5146aa9072e23ef6dc899b20f"
package="com.nexa.chat.feature.messaging.inbox"
cache=Path(os.environ.get("GRADLE_USER_HOME",Path.home()/".gradle"))/"caches/modules-2/files-2.1"
jars=[next((cache/group/artifact/version).glob("*/"+artifact+"-"+version+".jar"))
      for group,artifact,version in [("com.google.code.gson","gson","2.11.0"),
      ("com.squareup.okhttp3","okhttp","4.12.0"),("com.squareup.okio","okio-jvm","3.6.0"),
      ("org.jetbrains.kotlin","kotlin-stdlib","2.2.10")]]
jdk=Path(os.environ["JAVA_HOME"])/"bin"
with tempfile.TemporaryDirectory() as folder:
    tmp=Path(folder)
    for cls in ("PremiumInboxState","PremiumInboxWire","PremiumEvents"):
        name=cls+".java"
        ref=pin+":app/src/main/java/"+package.replace(".","/")+"/"+name
        (tmp/name).write_bytes(sp.check_output(["git","show",ref]))
    (tmp/"VectorCheck.java").write_text("""package com.nexa.chat.feature.messaging.inbox;
import java.nio.file.*;
import java.util.UUID;
import com.google.gson.*;
public class VectorCheck {
  public static void main(String[] args) throws Exception {
    var base=Path.of(args[0]);
    var caps=PremiumInboxWire.capabilities(Files.readString(base.resolve("capabilities-vector.json")));
    var page=PremiumInboxWire.page(Files.readString(base.resolve("inbox-vector.json")));
    if(!caps.inbox || !caps.cursor || caps.receipt || page.rows.size()!=1) throw new AssertionError();
    System.out.println("PASS pinned TV2 capability and Inbox parsers");
    if(!Files.exists(base.resolve("wss-vector.json"))) return;
    var frames=JsonParser.parseString(Files.readString(base.resolve("wss-vector.json"))).getAsJsonArray();
    var parser=new PremiumEvents();
    int accepted=0;
    for(var element:frames) {
      var frame=element.getAsJsonObject();
      UUID id=UUID.fromString(frame.get("conversationId").getAsString());
      UUID lineage=UUID.fromString(frame.get("lineage").getAsString());
      String rev=frame.get("visibilityRevision").getAsString();
      String json=element.toString();
      if(parser.invalidates(json,false,caps,id,false,lineage,rev)) throw new AssertionError();
      boolean valid=parser.invalidates(json,true,caps,id,false,lineage,rev);
      String kind=frame.get("kind").getAsString();
      System.out.println(kind+" invalidation parser only="+valid);
      if(valid) accepted++;
      if(parser.invalidates(json,true,caps,id,false,lineage,rev)) throw new AssertionError("duplicate");
    }
    if(accepted!=2 || frames.size()!=3) throw new AssertionError("unexpected feature gates");
    System.out.println("PASS parser gates and duplicate suppression, no official handshake claimed");
  }
}
""")
    cp=os.pathsep.join(map(str,[tmp,*jars]))
    sp.run([jdk/"javac","-encoding","UTF-8","-cp",cp,"-d",tmp,*tmp.glob("*.java")],check=True)
    print("Compiled TV2 reference",pin,flush=True)
    for folder in sys.argv[1:]:
        sp.run([jdk/"java","-cp",cp,package+".VectorCheck",folder],check=True)
