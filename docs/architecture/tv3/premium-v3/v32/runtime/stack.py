"""Generate a fresh loopback-only compose project. Run via start.ps1 from repo root."""
from pathlib import Path
import copy
import secrets
import sys
import yaml

root = Path(sys.argv[1]).resolve()
stage = Path("backend/staging").resolve()
config = yaml.safe_load((stage/"compose.yaml").read_text())
config["name"] = "nexa-day7-premium-" + secrets.token_hex(6)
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
proxy.pop("environment")
proxy["ports"] = []
proxy["networks"]["ingress"]["aliases"] = ["nexa-stage.test"]
proxy["volumes"][0] = "./Caddyfile:/etc/caddy/Caddyfile:ro"
caddy = "{\n default_sni nexa-stage.test\n auto_https disable_redirects\n}\n"
for port, service in enumerate(("legacy","app","replica"),443):
    proxy["ports"].append(f"127.0.0.1:{29000+port}:{port}")
    caddy += f"https://nexa-stage.test:{port}, https://127.0.0.1:{port}, https://localhost:{port}, https://10.0.2.2:{port} {{\n"
    caddy += """ tls /run/tls/cert.pem /run/tls/key.pem
 handle /.well-known/jwks.json {
  root * /srv/public
  file_server
 }
 handle {
  reverse_proxy """+service+""":8080 {
   header_up -Forwarded
  }
 }
}
"""
(root/"Caddyfile").write_text(caddy)
(root/"compose.yaml").write_text(yaml.safe_dump(config))
