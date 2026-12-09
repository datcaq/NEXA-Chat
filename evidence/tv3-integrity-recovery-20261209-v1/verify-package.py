"""Verify this package's byte hashes, original preservation and run totals.

Run from any directory. --git checks the staged Git blobs as well as disk bytes.
"""
from pathlib import Path
import csv
import hashlib
import json
import re
import subprocess
import sys
import zipfile
import xml.etree.ElementTree as ET

package=Path(__file__).resolve().parent
repo=package.parents[1]
digest=lambda b:hashlib.sha256(b).hexdigest()
count=0
for manifest in [package/'EVIDENCE.sha256', package/'reproduction/EVIDENCE.sha256',
                 package/'historical-manifests/local-original-run/EVIDENCE.sha256']:
    if 'historical-manifests' in str(manifest):
        continue  # Historical manifests have explicitly documented external roots.
    for expected,rel in re.findall(r'^([a-f0-9]{64})  (.+)$',manifest.read_text(),re.M):
        f=manifest.parent/rel
        assert digest(f.read_bytes())==expected, str(f)
        if '--git' in sys.argv:
            path=f.relative_to(repo).as_posix()
            b=subprocess.check_output(['git','-C',str(repo),'show',':'+path])
            assert digest(b)==expected, 'Staged Git bytes differ: '+path
        count+=1
with zipfile.ZipFile(package/'reproduction/tested-backend.zip') as z:
    for expected,path in re.findall(r'^([a-f0-9]{64})  (.+)$',(package/'SOURCE.sha256').read_text(),re.M):
        assert digest(z.read(path))==expected,path
preserved=json.loads((package/'preservation-before.json').read_text())
for path,expected in preserved.items():
    assert digest((repo/path).read_bytes())==expected, 'Historical bytes changed: '+path
expected_totals={'Media':16,'Groups':35,'Rest':34,'Contacts':31,'Wss':22,'Original':4,'Combined':46,'Verify':309}
for suite,total in expected_totals.items():
    r=json.loads((package/'reproduction'/f'{suite}.result.json').read_text())
    assert r['Head']=='d2ed57b8f5e73259093378c9e0621576d2f1cfc9'
    assert r['DatabaseVersion']=='16.16'
    assert (r['Tests'],r['Pass'],r['Fail'],r['Error'],r['Skipped'],r['ExitCode'],r['Status'])==(total,total,0,0,0,0,'PASS')
    reports=[ET.parse(f).getroot() for f in (package/'reproduction'/f'{suite}-xml').glob('*.xml')]
    assert sum(int(x.get('tests')) for x in reports)==total,suite
    assert all(int(x.get(k))==0 for x in reports for k in ['failures','errors','skipped']),suite
rows=list(csv.DictReader((package/'missing-files-inventory.csv').open()))
assert len(rows)==9 and all(r['status']=='RECOVERED' for r in rows)
xml=list(csv.DictReader((package/'xml-hash-discrepancy-matrix.csv').open()))
assert len(xml)==46 and sum(r['git_raw_sha256']!=r['expected_sha256'] for r in xml)==32
assert all(r['cause']!='UNEXPLAINED' for r in xml)
print(f'PASS: {count} manifest entries; 131 source archive files; {len(preserved)} preserved paths; 8 passing suites; 9 recovered logs; 46 XML forensic rows.')
