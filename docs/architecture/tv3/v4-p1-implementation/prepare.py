"""Generate isolated V4 launcher from the reviewed serving scripts, outside checkout."""
from pathlib import Path
import sys
src = Path(__file__).resolve().parents[1]/"final-runtime/runtime"
out = Path(sys.argv[1]).resolve()
out.mkdir(exist_ok=False)
(out/"start.ps1").write_bytes((src/"start.ps1").read_bytes())
stack = (src/"stack.py").read_text().replace("36000 if serving","24000 if serving").replace("218 if serving","226 if serving")
(out/"stack.py").write_text(stack)
probe = (src/"serving_probe.py").read_text().replace("3644","2444")
(out/"vectors.py").write_text(probe.split("first=row(legacy)")[0]+(Path(__file__).parent/"vectors.inc").read_text())

avatar = (src/"avatar_envelopes.py").read_text().replace("3644","2444")
(out/"restart.py").write_text(avatar+(Path(__file__).parent/"restart.inc").read_text())

(out/"authority.py").write_text(probe.split('if "--provision"')[0]+(Path(__file__).parent/"authority.inc").read_text())

(out/"lineage.py").write_text(probe.split('if "--provision"')[0]+(Path(__file__).parent/"lineage.inc").read_text())

(out/"bounds.py").write_text(probe.split('if "--provision"')[0]+(Path(__file__).parent/"bounds.inc").read_text())

seed = probe.split('if "--provision"')[0]
# InternalCheck creates the fourth account between the two phases.
seed = seed.replace('=="3","account count"', '==("3" if "--before" in sys.argv else "4"),"account count"')
(out/"friends.py").write_text(seed+(Path(__file__).parent/"friends.inc").read_text())
