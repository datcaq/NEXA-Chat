"""Compare a clean runner export with the exact archived backend. Python 3.10+."""
import csv
import hashlib
import io
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path


def require(condition, label):
    if not condition:
        raise ValueError(label)


def digest(contents):
    return hashlib.sha256(contents).hexdigest()


def manifest(path):
    for line in path.read_text("utf-8-sig").splitlines():
        yield line.split("  ", 1)


def run(directory, suite, pin):
    with (directory / "test-totals.csv").open(encoding="utf-8-sig") as f:
        row, = csv.DictReader(f)
    require(row["Head"] == pin and row["DatabaseVersion"] == "16.16", "pin or database")
    require(row["Suite"] == suite and row["ExitCode"] == "0", "exit status")
    require((directory / (suite+".exit")).read_text().strip() == "exit=0", "runner exit")
    for name in ("EVIDENCE.sha256", "archive.sha256"):
        for expected, relative in manifest(directory/name):
            path = (directory/relative).resolve()
            require(path.is_relative_to(directory.resolve()), "path")
            require(digest(path.read_bytes()) == expected, relative)
    xml = [ET.parse(f).getroot() for f in (directory/(suite+"-xml")).glob("TEST-*.xml")]
    counts = [sum(int(r.get(k, "0")) for r in xml) for k in ("tests","failures","errors","skipped")]
    require(counts == [int(row["Tests"]),0,0,0] and counts[0]>0, "XML totals")
    cases = {(t.get("classname"),t.get("name")) for r in xml for t in r.findall("testcase")}
    require(all(any(name.startswith(wanted) for _,name in cases) for wanted in (
        "inboxProjectionFiltersBeforeChoosingLatestAndRequiresCurrentLineage",
        "scopedReactionLedgerRetiresWithPeriod","atomicGroupUploads","typedDraftsAndDisabledTranslation")), "cases")
    prints = (directory/(suite+".log")).read_text("utf-8-sig", errors="replace").splitlines()
    readers = {line.split("PID=")[1].split()[0] for line in prints if "Premium authenticated cold reader PID=" in line}
    require(len(readers)==2, "cold readers")
    print(suite, counts, "cold readers", sorted(readers))
    return cases


def verify(focus, full, pin):
    archive = subprocess.check_output(["git","archive","--format=zip",pin,"backend"])
    with zipfile.ZipFile(io.BytesIO(archive)) as source:
        original = {p.filename:digest(source.read(p)) for p in source.infolist() if not p.is_dir()}
    for directory in (focus, full):
        require(original == {n:h for h,n in manifest(directory/"SOURCE.sha256")}, "source mismatch")
    require(run(focus,"GroupWss",pin) <= run(full,"Verify",pin), "focused cases missing")
    (expected, relative), = manifest(full/"candidate-jar.sha256")
    jar=(full/relative).resolve()
    require(jar.is_relative_to(full.resolve()) and digest(jar.read_bytes())==expected, "JAR hash")
    with zipfile.ZipFile(jar) as built:
        require(not any("db/acceleration/" in name or name.endswith(("RemoteEvidenceController.class",
            "DisposableProgressController.class","PremiumEvents.class","Reactions.class","ReplyCandidate.class",
            "TypedDrafts.class","GroupMediaCandidate.class","TranslationBoundary.class")) for name in built.namelist()),
            "lab classes in JAR")
    print("JAR",expected)


if __name__ == "__main__":
    verify(Path(sys.argv[1]),Path(sys.argv[2]),sys.argv[3])
