"""Start on a disposable 510 stack. Run again after replacing only the JAR and restarting both replicas."""
import sys
from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("first=row(legacy)" if sys.argv[2]=="before" else "fixture=Path(")[0])
import json
assert config["services"]["app"]["environment"].get("NEXA_PACKAGE2_ISOLATED")=="true"
assert not config["services"]["db"].get("ports")
state=root/"p2-510-snapshot.json"
tables=["users","nexa_auth_candidate.accounts","group_candidate_membership_periods","direct_text_messages","p2_group_closures"]
counts={t:sql("select count(*)||':'||md5(string_agg(md5(row_to_json(x)::text),'' order by md5(row_to_json(x)::text))) from "+t+" x") for t in tables}
assert all(x and not x.startswith("0:") for x in counts.values())
version=sql("select count(*) from package2_history where type='SQL' and success")
if sys.argv[2]=="before":
    assert version=="10" and not state.exists()
    state.write_text(json.dumps(counts))
    print("PASS 510 populated with users, accounts, membership, DIRECT and closures")
else:
    assert sys.argv[2]=="after" and version=="17" and counts==json.loads(state.read_text())
    assert sql("select count(*) from package2_history where version in ('20261222.511','20261222.512') and success")=="2"
    print("PASS 510 to 517 migration on populated database, 5 table digests preserved")
