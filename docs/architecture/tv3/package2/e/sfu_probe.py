"""Local-only LiveKit synthetic SFU probe. No published ports or persistent keys."""
from pathlib import Path
import secrets, subprocess, tempfile, time, re
def run(*args):
    x=subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=65)
    if x.returncode:raise RuntimeError("local command failed: "+args[0]+" "+args[1])
    return x.stdout.decode(errors="replace").strip()

def lab(root):
    name="nexa-sfu-"+secrets.token_hex(6)
    key,secret=secrets.token_hex(10),secrets.token_hex(30)
    (root/"auth").write_text("LIVEKIT_API_KEY="+key+"\nLIVEKIT_API_SECRET="+secret+"\n")
    (root/"service.yaml").write_text("port: 7880\nrtc:\n  use_external_ip: false\n  port_range_start: 50100\n  port_range_end: 50200\nkeys:\n  "+key+": "+secret+"\n")
    (root/"Caddyfile").write_text("https://gateway {\n tls /ca.pem /tls.key\n reverse_proxy sfu:7880\n}\n")
    (root/"ssl.cnf").write_text("[req]\ndistinguished_name=dn\n[dn]\n")
    run("openssl","req","-config",str(root/"ssl.cnf"),"-x509","-newkey","rsa:2048","-nodes","-days","1","-subj","/CN=gateway","-addext","subjectAltName=DNS:gateway","-keyout",str(root/"tls.key"),"-out",str(root/"ca.pem"))
    def mount(file):return str(root/file)+":/"+file+":ro"
    ids=[]
    run("docker","network","create","--internal",name)
    try:
        base=["docker","run","-d","--network",name,"--network-alias"]
        ids.append(run(*base,"sfu","-v",mount("service.yaml"),"livekit/livekit-server:v1.8.4","--config","/service.yaml"))
        ids.append(run(*base,"gateway","-v",mount("Caddyfile"),"-v",mount("tls.key"),"-v",mount("ca.pem"),"caddy:2.10.2-alpine","caddy","run","--config","/Caddyfile","--adapter","caddyfile"))
        cli=["docker","run","--rm","--network",name,"-v",mount("ca.pem"),"-e","SSL_CERT_FILE=/ca.pem","-e","LIVEKIT_URL=wss://gateway","--env-file",str(root/"auth"),"livekit/livekit-cli@sha256:c9b4ac38e81d7eecb261ae7854e53750e1519e1d3f16239d56f4fadd25f8620c","--legacy-auth"]
        for i in range(10):
            try:run(*cli,"room","list");break
            except RuntimeError:
                if i==9:raise
                time.sleep(1)
        data=run(*cli,"perf","load-test","--room","local","--duration","12s","--video-publishers","1","--audio-publishers","1","--subscribers","2")
        for line in data.splitlines():
            if re.search("packets|tracks|bitrate|subscriber|publisher|loss|kbps|mbps",line,re.I) and not re.search("token|credential|secret|jwt|url|"+key+"|"+secret,line,re.I):
                print(line[:150])
    finally:
        for i in ids:run("docker","rm","-f",i)
        run("docker","network","rm",name)

with tempfile.TemporaryDirectory() as directory:lab(Path(directory))
