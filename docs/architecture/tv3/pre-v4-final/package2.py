"""Build from the repository root. Only the files below are eligible for distribution."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import hashlib, sys, json, re

here = Path("docs/architecture/tv3/pre-v4-final")
runtime = here.parent/"final-runtime"
jar, output = map(Path,sys.argv[1:])
digest = lambda data: hashlib.sha256(data).hexdigest()
data = jar.read_bytes()
if digest(data) != json.loads((here.parent/"package2/results.json").read_text())["sha256"]:
    raise ValueError("Unverified artifact")
files = {"nexa-tv3-v4.jar":data}
for base, patterns in [
    (here, ["README.md","results.json","contract-vectors.json","public-vectors.json","premium-live.json","reaction-events.json","serving-metadata.json","TV3_*.md","SOURCE.sha256","EVIDENCE.sha256","launch.ps1","suites.tsv"]),
    (runtime, ["serving-openapi.json","runtime/start.ps1","runtime/stack.py","runtime/serving_probe.py","runtime/lifecycle.py","runtime/lifecycle_races.py","runtime/cross_node.py","runtime/direct_reliability.py","events.schema.json","openapi.json","runtime/probe.py","runtime/relay_load.py","runtime/live_push.py","runtime/public_settlement.py","runtime/serving_sync.py","runtime/serving_files.py","runtime/serving_restore.py","runtime/serving_premium.py","runtime/direct_relay.py","runtime/media_clock.py","runtime/reaction_disabled.py","runtime/public_receipts.py","runtime/receipt_retire.py","trial-openapi.json"]),
    (Path("backend/staging"),["compose.yaml","compose.closure.yaml","verify.py","init-db.sh","verify-correlation.sql"]),
    (Path("backend"),["scripts/day7-android-fixtures.sql","src/main/resources/premium-unified/V20261219_2__canonical.sql","deploy-review/serving-overlay.sql",
                      "src/main/resources/serving/friend-consent.sql","src/main/resources/premium-candidate/V20261218_1__recipient_progress.sql",
                      "src/main/resources/v4-candidate/V20261219_401__account_preferences.sql",
                      "src/main/resources/v4-candidate/V20261221_402__password_reauth.sql",
                      *sorted({m for f in ("compose.yaml","compose.closure.yaml") for m in
                               re.findall(r"\.\./(src/[^:]+\.sql):",(Path("backend/staging")/f).read_text())})])]:
    for pattern in patterns:
        paths = list(base.glob(pattern))
        if not paths: raise FileNotFoundError(pattern)
        for p in paths:
            name = p.name if base==here else p.as_posix()
            files[name] = p.read_bytes().replace(b"\r\n",b"\n")
docs = here.parent/"package2"
for base in (docs,Path("backend/src/main/resources/package2")):
    for p in base.rglob("*"):
        if p.name not in ("portable.json","release.sha256") and p.is_file() and p.suffix in (".json",".md",".py",".tsv",".sha256",".sql",".go",".mod",".sum"):
            files[p.as_posix()] = p.read_bytes().replace(b"\r\n",b"\n")
for name in list(files):
    if name.startswith("TV3_") or name in ("SOURCE.sha256","EVIDENCE.sha256","suites.tsv"):
        del files[name]
for name in ("results.json","README.md"):
    files[name]=files[(docs/name).as_posix()]
files["SHA256SUMS"] = "".join(f"{digest(b)}  {n}\n" for n,b in sorted(files.items())).encode()
with ZipFile(output,"x",ZIP_DEFLATED,compresslevel=1) as z:
    for n,b in sorted(files.items()): z.writestr(n,b)
with ZipFile(output) as z:
    assert z.testzip() is None and all(z.read(n)==b for n,b in files.items())
print(output.name,output.stat().st_size,digest(output.read_bytes()))
