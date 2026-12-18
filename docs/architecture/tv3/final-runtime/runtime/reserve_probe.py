
# One-off private process, with an impossible free-space floor. Never mutate a running deployment.
import subprocess, sys, yaml
from pathlib import Path
cfg=Path(sys.argv[1])/"compose.yaml"
config=yaml.safe_load(cfg.read_text())
if not config["name"].startswith("nexa-day7-serving-") or config["services"]["app"]["environment"]["SPRING_PROFILES_ACTIVE"]!="serving-candidate":
    raise RuntimeError("dedicated serving rehearsal required")
command=r'''
export DATABASE_PASSWORD="$(cat /run/stage/db-password)"
java -Xmx384m -jar /run/stage/backend.jar \
 --nexa.messaging.direct-wss.max-connections=32 --nexa.messaging.direct-wss.max-frame-bytes=16384 \
 --nexa.messaging.direct-wss.max-queue=16 --nexa.messaging.direct-wss.max-subscriptions=8 \
 --nexa.messaging.direct-wss.messages-per-second=8 --nexa.messaging.direct-wss.heartbeat-seconds=15 \
 --nexa.messaging.direct-wss.idle-seconds=60 --nexa.messaging.direct-wss.send-timeout-ms=5000 \
 >/tmp/boot.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for i in $(seq 1 100); do
  kill -0 "$pid" || exit 1
  if (exec 3<>/dev/tcp/127.0.0.1/8080; printf "GET /internal/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" >&3; head -1 <&3) 2>/dev/null | grep -q '^HTTP/1.1 503'; then
    echo "PASS insufficient configured media reserve denied readiness"
    exit 0
  fi
  sleep 1
done
exit 1
'''
subprocess.run(["docker","compose","-f",str(cfg),"run","--rm","--no-deps","-T","-e",
                "NEXA_SERVING_RESERVE=9223372036854775807","--entrypoint","bash","app","-ec",command],check=True,timeout=150)
