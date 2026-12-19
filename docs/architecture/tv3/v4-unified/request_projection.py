"""Compile TV2's unmodified DTO in a temporary directory. No wire or consent assumptions."""
import os
from pathlib import Path
import subprocess as sp
import tempfile

pin = "2078e0ee112d14b6e32fca090a1862f56da593af"
prefix = "app/src/main/java/com/nexa/chat/feature/messaging/"
jdk = Path(os.environ["JAVA_HOME"]) / "bin"
with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    for source in ("inbox/PremiumInboxState.java", "v4/MessagingContract.java"):
        (root / Path(source).name).write_bytes(sp.check_output(["git", "show", pin+":"+prefix+source]))
    (root/"RequestCheck.java").write_text("""
import java.util.UUID;
import com.nexa.chat.feature.messaging.v4.MessagingContract;
public class RequestCheck {
    public static void main(String[] args) {
        UUID id = UUID.randomUUID(), sender = UUID.randomUUID();
        for (String name : new String[]{"PENDING","ACCEPTED","DECLINED","CANCELLED"}) {
            var state = MessagingContract.Status.valueOf(name);
            for (boolean unread : new boolean[]{true,false}) {
                var dto = new MessagingContract.Request(id,sender,state,unread);
                if (!id.equals(dto.id) || !sender.equals(dto.sender) || dto.status != state
                        || dto.unread != unread) throw new AssertionError();
            }
        }
        System.out.println("PASS TV2 request projection only. No HTTP, friendship or grant.");
    }
}
""")
    sp.run([jdk/"javac","-proc:none","-encoding","UTF-8","-d",root,*root.glob("*.java")],check=True)
    sp.run([jdk/"java","-cp",root,"RequestCheck"],check=True)
