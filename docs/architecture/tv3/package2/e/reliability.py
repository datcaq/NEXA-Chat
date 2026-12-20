"""Exclusive Package 2 with Premium enabled. Preserve the earlier LOCK and LINK witnesses."""
from pathlib import Path
from uuid import UUID
import http.client
runtime=Path("docs/architecture/tv3/final-runtime/runtime")
src=(runtime/"serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_ISOLATED"]=="true"
assert not config["services"]["db"].get("ports")
assert sql("select version from serving_revision")=="1" and sql("select to_regclass('premium_serving_opt_in') is not null")=="t"
discovery(one,True)
discovery(two,True)
exec(src[src.index("def binary("):src.index('me="/api/v1/users/me"')])
upload_src=(runtime/"public_settlement.py").read_text()
exec(upload_src[upload_src.index('auth={"X-Direct-Authority"'):upload_src.index('for tx,rx in')])
witness_src=(runtime/"media_clock.py").read_text()
exec(witness_src[witness_src.index("file=upload(two)"):])
