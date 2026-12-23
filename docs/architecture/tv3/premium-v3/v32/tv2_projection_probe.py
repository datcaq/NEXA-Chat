"""Use published Java constructor semantics only. No Android network parser or Gradle build."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile

pin = "ac39dba931c549da8ce657af834fd95cb43c4cc5"
parent = "20f10302ac7498f2e6a735e9a9029730c0c51673"
folder = "com/nexa/chat/feature/messaging/inbox"
jdk, junit, hamcrest = map(Path, sys.argv[1:])
data = json.loads(Path(__file__).parent.parent.joinpath("TV3_V3_VECTORS.json").read_bytes())


def git(*args):
    return subprocess.check_output(["git", *args])


def literal(x):
    return json.dumps(x, ensure_ascii=True)


def uid(x):
    return "null" if x is None else "UUID.fromString(" + literal(x) + ")"


def summary(row):
    msg = row["lastVisibleMessage"]
    preview = "null"
    if msg:
        preview = "new Preview(" + ",".join([uid(msg["id"])] + [
            literal(msg[k]) for k in ("sequence", "own", "senderDisplayName", "kind", "excerpt")]) + ")"
    return "new Summary(" + ",".join([
        uid(row["conversationId"]), "Type.valueOf(" + literal(row["type"]) + ")",
        literal(row["title"]), literal(row["avatarRef"]),
        "Instant.parse(" + literal(row["visibleUpdatedAt"]) + ")",
        literal(row["revision"]), literal(row["visibilityRevision"]),
        uid(row["directAuthorityId"]), uid(row["membershipPeriod"]), preview,
        literal(row["unreadCount"]), literal(row["readThrough"])]) + ")"


def run(command):
    r = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    print(r.stdout.strip())
    r.check_returncode()


if git("rev-parse", pin + "^").decode().strip() != parent:
    raise ValueError("Unexpected Android parent")
print("TV2 source", pin, "parent", parent)
with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp)
    inputs = []
    for source, name in [("main", "PremiumInboxState.java"), ("test", "PremiumInboxStateTest.java")]:
        raw = git("show", f"{pin}:app/src/{source}/java/{folder}/{name}")
        print(name, hashlib.sha256(raw).hexdigest())
        (path / name).write_bytes(raw)
        inputs.append(path / name)
    driver = """
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.time.Instant;
import java.util.*;
public class ProjectionProbe {
  static final Scope scope = new Scope(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
  static void check(String revision, List<Summary> items, int groups, int unread) {
    var state = new PremiumInboxState(scope);
    if (!state.snapshot(scope,revision,items) || !state.rows(Filter.ALL).equals(items)
        || state.rows(Filter.GROUP).size()!=groups || state.rows(Filter.UNREAD).size()!=unread)
      throw new AssertionError();
    state.invalidate();
    if (!state.rows(Filter.ALL).isEmpty()) throw new AssertionError();
  }
  public static void main(String[] args) {
"""
    for example in data["valid"] + data["projectionOnly"]:
        rows = example["items"]
        groups = sum(r["type"] == "GROUP" for r in rows)
        unread = sum((r["unreadCount"] or 0) > 0 for r in rows)
        driver += "check(" + literal(example["snapshotRevision"]) + ",List.of(" + ",".join(
            summary(r) for r in rows) + f"),{groups},{unread});\n"
    driver += """
    var state = new PremiumInboxState(scope);
    UUID room=UUID.randomUUID();
    Summary a=new Summary(room,Type.GROUP,null,null,Instant.EPOCH,"2","1",null,UUID.randomUUID(),null,null,null);
    Summary b=new Summary(room,Type.GROUP,null,null,Instant.EPOCH,"3","1",null,UUID.randomUUID(),null,null,null);
    state.snapshot(scope,"10",List.of(a));
    if (state.delta(scope,UUID.randomUUID(),"10","11",a)!=Update.STALE) throw new AssertionError();
    if (state.delta(scope,UUID.randomUUID(),"10","11",b)!=Update.INVALIDATED) throw new AssertionError();
    if (state.valid()) throw new AssertionError();
    System.out.println("Projection constructors, snapshots, stale row and changed GROUP period passed");
  }
}
"""
    test = path / "ProjectionProbe.java"
    test.write_text(driver, encoding="utf8")
    cp = os.pathsep.join(map(str, [path, junit, hamcrest]))
    run([jdk / "bin/javac", "-encoding", "UTF-8", "-cp", cp, "-d", path, *inputs, test])
    run([jdk / "bin/java", "-cp", cp, "org.junit.runner.JUnitCore",
         folder.replace("/", ".") + ".PremiumInboxStateTest"])
    run([jdk / "bin/java", "-cp", cp, "ProjectionProbe"])
    print("REST examples", len(data["valid"]), "projection-only", len(data["projectionOnly"]))
