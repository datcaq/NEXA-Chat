"""Generate a fresh loopback-only compose project. Run via start.ps1 from repo root."""
from pathlib import Path
import copy
import secrets
import sys
import yaml

root = Path(sys.argv[1]).resolve()
stage = Path("backend/staging").resolve()
config = yaml.safe_load((stage/"compose.yaml").read_text())
config["name"] = "nexa-day7-p0lab-" + secrets.token_hex(6)
base = config["services"]
services = config["services"] = {name: base[name] for name in ("app","db","proxy")}
overlay = yaml.safe_load((stage/"compose.closure.yaml").read_text())["services"]
db, app, proxy = services["db"], services["app"], services["proxy"]
db["volumes"].extend(overlay["db"]["volumes"])
for service in services.values():
    service["restart"] = "no"
    service["volumes"] = [((stage / item.split(":")[0]).resolve().as_posix()+":"+item.split(":",1)[1]
                           if item.startswith(".") else item.replace("${NEXA_STAGE_DIR:?Set a private release directory}/","./"))
                          for item in service["volumes"]]
app["volumes"] = [f"./{file}:/run/stage/{file}:ro" for file in
                  ("db-password","auth-private.pem","auth-public.pem","backend.jar","trust.jks")]
app["env_file"] = ["./app.env"]
env = app["environment"]
env.update(overlay["app"]["environment"])
env.update(NEXA_PREMIUM_DISCOVERY_ENABLED="true", NEXA_PREMIUM_INBOX_ENABLED="true",
           NEXA_PREMIUM_READ_CURSOR_ENABLED="true", NEXA_PREMIUM_READ_RECEIPT_ENABLED="false",
           NEXA_AUTH_JWK_SET_URI="https://nexa-stage.test/.well-known/jwks.json",
           SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE="5")
for key in ("replica","legacy"):
    services[key] = copy.deepcopy(app)
services["legacy"]["environment"]["NEXA_PREMIUM_READ_CURSOR_ENABLED"]="false"
for name in ("app","replica"):
    services[name]["environment"].update(NEXA_PREMIUM_LAB_ENABLED="true",NEXA_PREMIUM_LAB_CANONICAL="true",NEXA_PREMIUM_LAB_MIGRATE="true",NEXA_PREMIUM_LAB_BUDGET="40000000,80000000,33554432,3,12,200000000,20000000",NEXA_PREMIUM_LAB_TTL="900",NEXA_PREMIUM_LAB_MAXBYTES="2000000",NEXA_PREMIUM_LAB_MAXMILLIS="60000")
services["replica"]["depends_on"]["app"]={"condition":"service_healthy"}
(root/"marker.sql").write_text("create table premium_lab_opt_in(id integer primary key);")
progress=Path("backend/src/main/resources/premium-candidate/V20261218_1__recipient_progress.sql").resolve()
db["volumes"].extend([progress.as_posix()+":/bootstrap/09z-progress.sql:ro","./marker.sql:/bootstrap/09zz-marker.sql:ro"])
serving="--serving" in sys.argv
if "--wire-trial" in sys.argv:
    if serving: raise ValueError("Wire trial is lab only")
    for name in ("app","replica"):
        services[name]["environment"]["NEXA_PREMIUM_LAB_WIRE_TRIAL"]="true"
if serving:
    config["name"]=config["name"].replace("p0lab","p0serv")
    if "--premium" in sys.argv:
        (root/"marker.sql").write_text("create table premium_serving_opt_in(id integer primary key);")
    else:
        db["volumes"].pop()
    (root/"metrics-token").write_text(secrets.token_hex(32))
    consent=Path("backend/src/main/resources/serving/friend-consent.sql").resolve()
    db["volumes"].append(consent.as_posix()+":/bootstrap/09zzz-consent.sql:ro")
    overlay=Path("backend/deploy-review/serving-overlay.sql").resolve()
    db["volumes"].append(overlay.as_posix()+":/bootstrap/09zz-serving.sql:ro")
    for key in ("app","replica","legacy"):
        svc=services[key]
        svc["volumes"].append("./metrics-token:/run/secrets/tv3_metrics:ro")
        flags=svc["environment"]
        if key!="legacy" and "--premium" in sys.argv:
            if "--package2" in sys.argv:
                # Explicit private Android integration probes on progress nodes only.
                for probe, flag in (("INCOMING", "NEXA_PREMIUM_MESSAGE_INCOMING_ENABLED"),
                                    ("SENDER", "NEXA_V4_GROUP_SENDER_ENABLED"),
                                    ("PEER", "NEXA_PACKAGE2_AVATARS_ENABLED"),
                                    ("GROUP_QR", "NEXA_PACKAGE2_GROUP_QR_ENABLED")):
                    if __import__("os").environ.get("NEXA_LOCAL_" + probe + "_PROBE") == "1":
                        flags[flag] = "true"
                # Session revalidation must fit the 12.5 s client observation budget.
                old = "--nexa.messaging.direct-wss.heartbeat-seconds=15"
                if len(svc["command"]) != 1 or svc["command"][0].count(old) != 1:
                    raise RuntimeError("Unexpected Package 2 heartbeat configuration")
                svc["command"][0] = svc["command"][0].replace(old, old[:-2]+"3")
                if __import__("os").environ.get("NEXA_LOCAL_ACCOUNT_PROBE")=="1":
                    if key=="app":
                        (root/"dispatch-key").write_bytes(secrets.token_bytes(32))
                    svc["volumes"].append("./dispatch-key:/run/secrets/dispatch-key:ro")
                    flags.update(NEXA_PACKAGE2_ACCOUNTS_ENABLED="true",NEXA_PACKAGE2_ACCOUNTS_TTLSECONDS="180",
                                 NEXA_PACKAGE2_ACCOUNTS_TTL_SECONDS="180",NEXA_PACKAGE2_ACCOUNTS_KEY="/run/secrets/dispatch-key")
                if __import__("os").environ.get("NEXA_LOCAL_CALL_PROBE")=="1":
                    if __import__("os").environ.get("NEXA_LOCAL_RECONNECT_PROBE")=="1":
                        flags.update(NEXA_PACKAGE2_CALLS_FRESH="true",NEXA_PACKAGE2_CALLS_BOUNDARY="true")
                    for name in ("channel-key","turn-key"):
                        if key=="app":
                            (root/name).write_bytes(secrets.token_bytes(32) if name=="channel-key" else secrets.token_hex(32).encode())
                        svc["volumes"].append(f"./{name}:/run/secrets/{name}:ro")
                    flags.update(NEXA_PACKAGE2_CALLS_ENABLED="true",NEXA_PACKAGE2_CALLS_RINGSECONDS="30",
                        NEXA_PACKAGE2_CALLS_RING_SECONDS="30",NEXA_PACKAGE2_CALLS_KEY="/run/secrets/channel-key",
                        NEXA_PACKAGE2_CALLS_TURN="/run/secrets/turn-key",NEXA_PACKAGE2_CALLS_STUN="stun:localhost:3478",
                        NEXA_PACKAGE2_CALLS_TURNS="turns:localhost:5349")
                flags.update(NEXA_PACKAGE2_ISOLATED="true",NEXA_PACKAGE2_REQUESTS_ENABLED="true",NEXA_PACKAGE2_GROUPS_ENABLED="true",
                             NEXA_PACKAGE2_QR_ENABLED="true",NEXA_PACKAGE2_QR_TTLSECONDS="300",
                             NEXA_PACKAGE2_QR_TTL_SECONDS="300")
            flags.update(NEXA_PREMIUM_SERVING_ENABLED="true",NEXA_PREMIUM_SERVING_BUDGET="40000000,80000000,33554432,3,12,200000000,20000000",NEXA_PREMIUM_SERVING_TTL="900",NEXA_PREMIUM_SERVING_MAXBYTES="2000000",NEXA_PREMIUM_SERVING_MAXMILLIS="60000")
        if key!="legacy" and "--receipts" in sys.argv:
            flags["NEXA_PREMIUM_READ_RECEIPT_ENABLED"]="true"
        for k in list(flags):
            if k.startswith("NEXA_PREMIUM_LAB_"): del flags[k]
        flags.update(NEXA_MEDIA_DIRECT_CANDIDATE_OWNER_BUDGET="12000000",SPRING_SERVLET_MULTIPART_ENABLED="true",SPRING_SERVLET_MULTIPART_RESOLVE_LAZILY="true",SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE="3MB",SPRING_SERVLET_MULTIPART_MAX_REQUEST_SIZE="4MB",SPRING_PROFILES_ACTIVE="serving-candidate",NEXA_SERVING_MEDIA="/tmp",
            NEXA_SERVING_RESERVE="1048576",NEXA_SERVING_WINDOW="5",
            NEXA_SERVING_TRUST_PROXY="true",NEXA_MESSAGING_GROUP_CANDIDATE_IDLE_REVALIDATION_SECONDS="2",
            NEXA_GROUPS_LIFECYCLE_CANDIDATE_ENABLED="false" if key=="legacy" else "true")
        for op in "auth inbox history send progress reaction upload download socket subscribe other".split():
            flags["NEXA_SERVING_LIMIT_"+op.upper()]="8" if op=="history" else "120"
        check=svc["healthcheck"]["test"]
        check[1]=check[1].replace("/api/v1/users/me","/internal/ready").replace("401","204")
        svc["healthcheck"]["interval"]="5s"
        svc["healthcheck"]["retries"]=40
    proxy["depends_on"]={"app":{"condition":"service_started"}}
proxy.pop("environment")
proxy["ports"] = []
proxy["networks"]["ingress"]["aliases"] = ["nexa-stage.test"]
proxy["volumes"][0] = "./Caddyfile:/etc/caddy/Caddyfile:ro"
caddy = "{\n default_sni nexa-stage.test\n auto_https disable_redirects\n}\n"
for port, service in enumerate(("legacy","app","replica"),443):
    proxy["ports"].append(f"127.0.0.1:{(36000 if serving else 33000)+port}:{port}")
    caddy += f"https://nexa-stage.test:{port}, https://127.0.0.1:{port}, https://localhost:{port}, https://10.0.2.2:{port} {{\n"
    caddy += """ tls /run/tls/cert.pem /run/tls/key.pem
 handle /.well-known/jwks.json {
  root * /srv/public
  file_server
 }
 handle {
  reverse_proxy """+service+""":8080 {
   header_up -Forwarded
   header_up X-Nexa-Source {remote_host}
  }
 }
}
"""
if serving:
    caddy=caddy.replace(" handle {"," @deny path /api/lab/* /internal/*\n handle @deny {\n  respond 404\n }\n handle {")
# Fixed narrow private subnets for the two rehearsals. Docker refuses overlap.
# One bootstrap per location. No Flyway over externally initialized V4 tables.
migration=Path("backend/src/main/resources/v4-candidate/V20261219_401__account_preferences.sql").resolve()
db["volumes"].append(migration.as_posix()+":/bootstrap/09zzzz-v4.sql:ro")
proof=migration.with_name("V20261221_402__password_reauth.sql")
db["volumes"].append(proof.as_posix()+":/bootstrap/09zzzzz-proof.sql:ro")
for key in ("app","replica"):
    if serving:
        services[key]["environment"].update(NEXA_V4_PASSWORD_ENABLED="true",NEXA_V4_BADGE_ENABLED="true")
    services[key]["environment"].update(NEXA_V4_SESSIONS_ENABLED="true",NEXA_V4_ARCHIVE_ENABLED="true",NEXA_V4_WORK_ENABLED="true")
for idx,name in enumerate(("database","ingress")):
    config["networks"][name]=config["networks"][name] or {}
    serving_octet = 234 if "--package2" in sys.argv and __import__("os").environ.get("NEXA_LOCAL_PARALLEL_PROBE") == "1" else 218
    config["networks"][name]["ipam"]={"config":[{"subnet":f"10.239.{serving_octet if serving else 219}.{idx*32}/27"}]}
if serving and "--package2" in sys.argv and __import__("os").environ.get("NEXA_LOCAL_SFU_PROBE")=="1":
    import secrets
    issuer,key=secrets.token_hex(10),secrets.token_hex(30)
    (root/"sfu-id").write_text(issuer)
    (root/"sfu-key").write_text(key)
    (root/"service.yaml").write_text(yaml.safe_dump({"keys":{issuer:key},"rtc":{"use_external_ip":False,"port_range_start":50100,"port_range_end":50200}}))
    services["sfu"]={"image":"livekit/livekit-server:v1.8.4","command":["--config","/service.yaml"],"volumes":["./service.yaml:/service.yaml:ro"],"networks":["ingress"]}
    caddy+="https://nexa-stage.test:446 {\n tls /run/tls/cert.pem /run/tls/key.pem\n reverse_proxy sfu:7880\n}\n"
    if __import__("os").environ.get("NEXA_LOCAL_AVD_PROBE")=="1":
        # The SFU has only one IPv4 interface. Its private ICE address is also
        # Android Emulator's host alias. Forward ICE TCP and UDP on loopback.
        config["networks"]["avdmedia"]={"ipam":{"config":[{"subnet":"10.0.2.0/29"}]}}
        services["sfu"]["networks"]={"avdmedia":{"ipv4_address":"10.0.2.2"}}
        services["sfu"]["ports"]=["127.0.0.1:37881:37881/tcp","127.0.0.1:37882:37882/udp"]
        proxy["networks"]["avdmedia"]={}
        proxy["ports"].append("127.0.0.1:446:447")
        service=yaml.safe_load((root/"service.yaml").read_text())
        service["rtc"]={"use_external_ip":False,"udp_port":37882,"tcp_port":37881}
        (root/"service.yaml").write_text(yaml.safe_dump(service))
        caddy+="""https://nexa-stage.test:447 {
 tls /run/tls/cert.pem /run/tls/key.pem
 @signal {
  method GET
  path /rtc /rtc/validate /rtc/v1
 }
 handle @signal {
  reverse_proxy sfu:7880
 }
 handle {
  respond 404
 }
}
"""
    for node in ("app","replica"):
        services[node]["environment"]["NEXA_PACKAGE2_SFU_ENABLED"]="true"
        services[node]["volumes"].extend(["./sfu-id:/run/secrets/sfu-id:ro","./sfu-key:/run/secrets/sfu-key:ro","./ca.pem:/run/secrets/sfu-ca:ro"])
if serving and "--package2" in sys.argv and __import__("os").environ.get("NEXA_LOCAL_TURN_PROBE")=="1":
    if __import__("os").environ.get("NEXA_LOCAL_CALL_PROBE")!="1":
        raise ValueError("TURN requires isolated calling")
    # Dedicated bridge. No backend, database or admin containers on this network.
    config["networks"]["relay"]={"ipam":{"config":[{"subnet":"10.239.218.64/28"}]}}
    for node in ("app","replica"):
        services[node]["environment"].update(NEXA_PACKAGE2_CALLS_STUN="stun:10.0.2.2:3478",
                                              NEXA_PACKAGE2_CALLS_TURNS="turns:10.0.2.2:5349")
    secret=(root/"turn-key").read_text()
    (root/"turn.conf").write_text(f"""realm=nexa-stage.test
use-auth-secret
static-auth-secret={secret}
listening-ip=10.239.218.66
relay-ip=10.239.218.66
listening-port=3478
tls-listening-port=5349
cert=/etc/nexa/cert.pem
pkey=/etc/nexa/key.pem
no-cli
no-tcp
no-dtls
no-multicast-peers
no-tcp-relay
no-tlsv1
no-tlsv1_1
no-software-attribute
min-port=49500
max-port=49531
user-quota=2
total-quota=12
max-bps=1500000
bps-capacity=12000000
max-allocate-lifetime=90
denied-peer-ip=0.0.0.0-255.255.255.255
allowed-peer-ip=10.239.218.66
denied-peer-ip=::-ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff
log-file=stdout
""")
    services["turn"]={"image":"coturn/coturn:4.6.3@sha256:71c3c990283385567f11794ee692e3a47b66fd9b0bb39e42afbe776e331dd888",
        "command":["-c","/etc/nexa/turn.conf"],"ports":["127.0.0.1:3478:3478/udp","127.0.0.1:5349:5349/tcp"],
        "volumes":["./turn.conf:/etc/nexa/turn.conf:ro","./tls/cert.pem:/etc/nexa/cert.pem:ro","./tls/key.pem:/etc/nexa/key.pem:ro"],
        "networks":{"relay":{"aliases":["nexa-stage.test"],"ipv4_address":"10.239.218.66"}}}
(root/"Caddyfile").write_text(caddy)
(root/"compose.yaml").write_text(yaml.safe_dump(config))
