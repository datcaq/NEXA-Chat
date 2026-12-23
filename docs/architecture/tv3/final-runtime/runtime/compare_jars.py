"""Compare Spring Boot JAR payloads without relying on ZIP timestamps."""
from hashlib import sha256
from pathlib import Path
import sys
from zipfile import ZipFile

def inspect(path):
    print(path.name,sha256(path.read_bytes()).hexdigest())
    with ZipFile(path) as archive:
        entries=[e for e in archive.infolist() if not e.is_dir()]
        if len(set(e.filename for e in entries))!=len(entries):
            raise ValueError("duplicate archive entries")
        print(archive.read("META-INF/MANIFEST.MF").decode().replace("\r\n","\n").strip())
        names=[e.filename for e in entries]
        print("classes",sum(n.startswith("BOOT-INF/classes/") and n.endswith(".class") for n in names),
              "dependencies",sum(n.startswith("BOOT-INF/lib/") for n in names),
              "SQL",sum(n.endswith(".sql") for n in names))
        print("metadata",sorted(n for n in names if n.endswith(("git.properties","build-info.properties","pom.properties"))))
        return {e.filename:(sha256(archive.read(e)).hexdigest(),e.date_time) for e in entries}

if __name__=="__main__":
    source,target=map(inspect,map(Path,sys.argv[1:]))
    changes=sorted(n for n in source.keys() | target.keys()
                   if n not in source or n not in target or source[n][0]!=target[n][0])
    print("timestamp differences",sum(source[n][1]!=target[n][1] for n in source.keys() & target.keys()))
    print("payload differences",len(changes),"of",len(source.keys() | target.keys()))
    with ZipFile(sys.argv[1]) as left, ZipFile(sys.argv[2]) as right:
        for name in changes:
            if name not in source or name not in target:
                kind="missing"
            elif name.endswith((".sql",".xml",".properties",".yml",".yaml")) and (
                    left.read(name).replace(b"\r\n",b"\n")==right.read(name).replace(b"\r\n",b"\n")):
                kind="CRLF/LF only"
            else:
                kind="changed"
            print(kind,name)
    sys.exit(bool(changes))
