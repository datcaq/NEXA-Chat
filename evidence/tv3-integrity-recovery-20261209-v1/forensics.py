"""Read-only historical analysis; writes exclusively to this new package.

Run from repository root: python evidence/tv3-integrity-recovery-20261209-v1/forensics.py
Requires the original local artifact directory. No historical bytes are changed.
"""
from pathlib import Path
import csv
import hashlib
import io
import json
import re
import subprocess
import xml.etree.ElementTree as ET
import zipfile

REPO = Path(__file__).resolve().parents[2]
OUT = Path(__file__).resolve().parent
HIST = 'evidence/tv3-full-p0-final-11'
EXT = REPO.parent / 'test-artifacts/tv3-full-p0-completion-evidence/full-p0-final-11'
HANDOFF = '4eb9ecb46137a26fb3ea9112813b470460fcb815'
TESTED = 'd2ed57b8f5e73259093378c9e0621576d2f1cfc9'
BASELINE = '6929a82b62b8bde91c9437ba1219269eda3a3d85'

def git(*args, check=True):
    return subprocess.run(['git', '-C', str(REPO), *args], capture_output=True, check=check)

def blob(ref, path):
    return git('show', ref + ':' + path).stdout

def sha(data):
    return hashlib.sha256(data).hexdigest()

def entries(data):
    return re.findall(rb'^([0-9a-f]{64})  (.+?)\r?$', data, re.M)

def parsed(data):
    return [(h.decode(), p.decode()) for h, p in entries(data)]

def write_csv(name, rows):
    with (OUT/name).open('w', newline='', encoding='utf-8') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)

def save(relative, data):
    p = OUT/relative
    p.parent.mkdir(parents=True, exist_ok=True)
    if p.exists() and p.read_bytes() != data:
        raise RuntimeError('Refusing to replace previously recovered bytes: ' + relative)
    p.write_bytes(data)

def main():
    manifests = ['SOURCE.sha256', 'EVIDENCE.sha256', HIST+'/SOURCE.sha256', HIST+'/EVIDENCE.sha256']
    history = []
    for m in manifests:
        for ref in [HANDOFF, BASELINE, '0dac294', '94c739f']:
            r = git('show', ref+':'+m, check=False)
            if r.returncode == 0:
                history.append(dict(manifest=m, revision=ref, sha256=sha(r.stdout), entries=len(parsed(r.stdout))))
                save('historical-manifests/'+ref+'/'+m, r.stdout)
    write_csv('historical-manifest-versions.csv', history)

    preservation = {p:sha((REPO/p).read_bytes()) for p in git('ls-files', '-z').stdout.decode().split('\0') if p}
    preservation.update({str(p.relative_to(REPO)).replace('\\','/'):sha(p.read_bytes()) for p in (REPO/HIST).rglob('*') if p.is_file()})
    # Fixed initial inventory; subsequent reruns must not conceal historical changes.
    preservation_path = OUT/'preservation-before.json'
    if not preservation_path.exists():
        save('preservation-before.json', (json.dumps(preservation, indent=2, sort_keys=True)+'\n').encode())
    historical = parsed(blob(HANDOFF, HIST+'/EVIDENCE.sha256'))
    missing, matrix, mapping = [], [], []
    for expected, rel in historical:
        path = HIST+'/'+rel
        local = (REPO/path).read_bytes()
        archive = (EXT/rel).read_bytes() if (EXT/rel).is_file() else None
        obj = git('show', HANDOFF+':'+path, check=False)
        gbytes = obj.stdout if obj.returncode == 0 else None
        if gbytes is None:
            locations = git('log', '--all', '--format=%H', '--', path).stdout.decode().splitlines()
            assert sha(local) == expected, path
            assert archive is not None and sha(archive) == expected, path
            dest = 'recovered/'+rel
            save(dest, archive)
            missing.append(dict(path=path, expected_sha256=expected, local_sha256=sha(local),
                original_artifact_sha256=sha(archive), artifact_source=str(EXT/rel),
                git_history_commits=';'.join(locations) or 'ABSENT in all accessible refs',
                ignore_rule=git('check-ignore','-v',path).stdout.decode().strip(),
                recovery_path=str(OUT.relative_to(REPO)).replace('\\','/')+'/'+dest,
                status='RECOVERED', cause='*.log ignored at historical publication'))
        if rel.endswith('.xml'):
            assert gbytes is not None
            lf = gbytes.replace(b'\r\n', b'\n').replace(b'\r', b'\n')
            crlf = lf.replace(b'\n', b'\r\n')
            suite = ET.fromstring(gbytes)
            local_lf = local.replace(b'\r\n', b'\n').replace(b'\r', b'\n')
            proven = gbytes == local.replace(b'\r\n', b'\n') and sha(local) == expected
            cause = 'MATCH' if sha(gbytes)==expected else ('PROVEN: Git CRLF-to-LF normalization; original mixed LF/CRLF bytes match historical hash' if proven else 'UNEXPLAINED')
            dest = 'recovered/'+rel
            assert sha(local) == expected and archive is not None and sha(archive)==expected
            save(dest, archive)
            props = {p.get('name'):p.get('value') for p in suite.findall('./properties/property')}
            matrix.append(dict(path=path, expected_sha256=expected,
                git_raw_sha256=sha(gbytes), git_lf_sha256=sha(lf), git_crlf_sha256=sha(crlf),
                git_size=len(gbytes), local_raw_sha256=sha(local), local_lf_sha256=sha(local_lf),
                local_crlf_sha256=sha(local_lf.replace(b'\n',b'\r\n')), local_size=len(local),
                local_crlf_count=local.count(b'\r\n'), local_lf_count=local.count(b'\n'),
                tests=suite.get('tests'), failures=suite.get('failures'), errors=suite.get('errors'), skipped=suite.get('skipped'),
                timestamp=suite.get('timestamp','NOT RECORDED'), java_version=props.get('java.version','NOT RECORDED'),
                cause=cause, recovered_path='recovered/'+rel))
        # Preserve all published local artifact bytes, including original package SOURCE.
        assert sha(local) == expected, path
        save('recovered/'+rel, local)
        mapping.append(dict(historical_manifest=HIST+'/EVIDENCE.sha256', historical_path=rel,
            expected_sha256=expected, handoff_git_sha256=sha(gbytes) if gbytes is not None else 'ABSENT',
            corrected_path='recovered/'+rel, corrected_sha256=sha(local),
            disposition='IDENTICAL ORIGINAL BYTES; historical artifact unchanged'))

    assert len(missing)==9
    assert len(matrix)==46
    write_csv('missing-files-inventory.csv', missing)
    write_csv('xml-hash-discrepancy-matrix.csv', matrix)
    write_csv('historical-to-corrected-mapping.csv', mapping)

    # Additional original run artifacts omitted from the 87-entry Git manifest.
    ext_manifest = (EXT/'EVIDENCE.sha256').read_bytes()
    save('historical-manifests/local-original-run/EVIDENCE.sha256', ext_manifest)
    extras=[]
    for expected, rel in parsed(ext_manifest):
        if rel not in dict((p,h) for h,p in historical):
            data=(EXT/rel).read_bytes()
            assert sha(data)==expected
            save('original-run-additional/'+rel, data)
            extras.append(dict(path=rel, expected_sha256=expected, actual_sha256=sha(data), source=str(EXT/rel)))
    write_csv('additional-original-artifacts.csv', extras)

    source_rows=[]
    tested_archive=git('archive','--format=zip',TESTED,'--','backend').stdout
    with zipfile.ZipFile(io.BytesIO(tested_archive)) as z:
        files={n:z.read(n) for n in z.namelist() if not n.endswith('/')}
    for expected,path in parsed((EXT/'SOURCE.sha256').read_bytes()):
        data=files[path]
        tested_blob=blob(TESTED,path)
        git_lf=tested_blob.replace(b'\r\n',b'\n').replace(b'\r',b'\n')
        git_crlf=git_lf.replace(b'\n',b'\r\n')
        cause='EXACT GIT BYTES' if data==tested_blob else ('PROVEN: checkout/archive CRLF conversion' if data==git_crlf else ('PROVEN: checkout/archive LF conversion' if data==git_lf else 'UNEXPLAINED'))
        source_rows.append(dict(path=path, expected_sha256=expected, archive_sha256=sha(data),
            tested_git_blob_sha256=sha(tested_blob), tested_git_lf_sha256=sha(git_lf), tested_git_crlf_sha256=sha(git_crlf),
            baseline_git_blob_sha256=sha(blob(BASELINE,path)), handoff_git_blob_sha256=sha(blob(HANDOFF,path)),
            cause=cause, match=sha(data)==expected))
    assert all(r['match'] for r in source_rows)
    write_csv('source-identity-matrix.csv',source_rows)
    save('SOURCE.sha256', ('# Exact git archive backend bytes at '+TESTED+'; paths relative to archive root.\n'+
         ''.join(sha(files[p])+'  '+p+'\n' for p in sorted(files))).encode())
    commits=[]
    for ref in [TESTED,BASELINE,HANDOFF]:
        commits.append(dict(commit=ref,backend_tree=git('rev-parse',ref+':backend').stdout.decode().strip(),
            metadata=git('show','-s','--format=fuller',ref).stdout.decode()))
    save('commit-provenance.json',(json.dumps(commits,indent=2)+'\n').encode())
    summary=dict(missing=len(missing),xml=len(matrix),git_xml_mismatches=sum(r['git_raw_sha256']!=r['expected_sha256'] for r in matrix),
        unexplained_xml=sum(r['cause']=='UNEXPLAINED' for r in matrix), source_files=len(source_rows),
        autocrlf=git('config','--show-origin','--get','core.autocrlf').stdout.decode().strip(),
        eol=git('ls-files','--eol','--',HIST).stdout.decode(),
        ancestry_tested_baseline=git('merge-base','--is-ancestor',TESTED,BASELINE,check=False).returncode,
        ancestry_baseline_handoff=git('merge-base','--is-ancestor',BASELINE,HANDOFF,check=False).returncode,
        executable_diff=git('diff','--name-status',TESTED,HANDOFF,'--','backend','app').stdout.decode())
    save('forensic-summary.json',(json.dumps(summary,indent=2)+'\n').encode())
    print(json.dumps({k:v for k,v in summary.items() if k!='eol'},indent=2))

if __name__ == '__main__':
    main()
