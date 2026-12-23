from pathlib import Path
import sys
base = Path(__file__).parent
dest = Path(sys.argv[1])
dest.mkdir(exist_ok=False)
(dest/'start.ps1').write_bytes((base/'start.ps1').read_bytes())
(dest/'stack.py').write_text((base/'stack.py').read_text().replace("36000 if serving","25000 if serving")
                            .replace("218 if serving","225 if serving"))
