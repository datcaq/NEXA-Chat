"""Run after acceptance only, on an isolated serving stack. Restore legacy config even on failure."""
import subprocess
import sys
import tempfile
from pathlib import Path
import yaml

root=Path(sys.argv[1]).resolve()
cfg=root/"compose.yaml"
config=yaml.safe_load(cfg.read_text())
if not (config["name"].startswith("nexa-day7-p0serv-")
        and config["services"]["db"]["environment"]["POSTGRES_DB"]=="nexa_day7_android_disposable"
        and all(port.startswith("127.0.0.1:3644") for port in config["services"]["proxy"]["ports"])):
    raise SystemExit("private serving stack required")
cmd=["docker","compose","-f",str(cfg)]
up=["up","--no-deps","-d","--wait","--wait-timeout","180","legacy"]
with tempfile.TemporaryDirectory() as tmp:
    override=Path(tmp)/"negative.yaml"
    override.write_text(yaml.safe_dump({"services":{"legacy":{"environment":{"SPRING_SERVLET_MULTIPART_ENABLED":"false"}}}}))
    try:
        subprocess.run(cmd+["-f",str(override)]+up,check=True)
        subprocess.run([sys.executable,str(Path(__file__).with_name("avatar_envelopes.py")),str(root),"--disabled-comparison"],check=True)
    finally:
        subprocess.run(cmd+up,check=True)
