"""Run from repository root. Requires Python 3.10+ and jsonschema."""
import argparse
import csv
import hashlib
import io
import json
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET
import zipfile

import jsonschema


def check(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def entries(path):
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        expected, name = line.split("  ", 1)
        yield expected, name


def verify(run, suite_expected):
    spec = json.loads(Path(__file__).parent.parent.joinpath("TV3_V3_OPENAPI.yaml").read_text("utf8"))
    examples = json.loads(Path(__file__).parent.parent.joinpath("TV3_V3_VECTORS.json").read_text("utf8"))
    spec["$ref"] = "#/components/schemas/Inbox"
    validator = jsonschema.Draft202012Validator(spec, format_checker=jsonschema.FormatChecker())
    for item in examples["valid"]:
        validator.validate(item)
    for item in examples["invalid"]:
        check(not validator.is_valid(item), "Invalid example was accepted")
    head = "74d994730f7ca274106824d572c52d9980338a9c"
    archive = subprocess.check_output(["git", "archive", "--format=zip", head, "backend"])
    with zipfile.ZipFile(io.BytesIO(archive)) as source:
        files = {f.filename for f in source.infolist() if not f.is_dir()}
        for expected, name in entries(run / "SOURCE.sha256"):
            files.remove(name)
            check(digest(source.read(name)) == expected, name)
        check(not files, "Missing archive entries")

    manifests = ["EVIDENCE.sha256", "archive.sha256"]
    if suite_expected == "Verify":
        manifests.append("candidate-jar.sha256")
    for manifest in manifests:
        for expected, name in entries(run / manifest):
            file = (run / name).resolve()
            check(file.is_relative_to(run.resolve()), name)
            check(digest(file.read_bytes()) == expected, name)

    results = {}
    with (run / "test-totals.csv").open(encoding="utf-8-sig") as stream:
        for row in csv.DictReader(stream):
            suite = row["Suite"]
            check(row["Head"] == head and row["DatabaseVersion"] == "16.16", "Source or database mismatch")
            reports = [ET.parse(p).getroot() for p in (run / (suite + "-xml")).glob("TEST-*.xml")]
            counts = [sum(int(r.get(k)) for r in reports) for k in ("tests", "failures", "errors", "skipped")]
            check(int(row["Tests"]) > 0 and counts == [int(row["Tests"]), 0, 0, 0], suite)
            check(row["ExitCode"] == "0" and "exit=0" in (run / (suite + ".exit")).read_text(), suite)
            results[suite] = {(c.get("classname"), c.get("name")) for r in reports for c in r.findall("testcase")}
            print(suite, counts)
    check(set(results) == ({"GroupWss", "Contacts"} if suite_expected == "GroupWss" else {"Verify"}), "Wrong suite")
    return results


def compare(focus, full):
    results = verify(focus, "GroupWss") | verify(full, "Verify")
    check((results["GroupWss"] | results["Contacts"]) <= results["Verify"], "Focused cases missing")
    check(len(results) == 3, "Missing suite")
    for method in ("recipientProgressSurvivesFreshHostAndConcurrentSessionsWithoutDisclosure",
                   "inboxAndDiscoveryRejectExpiredDatabaseSessionBeforeJwtExpiry",
                   "inboxDiscoveryRequiresBothDisposableProfileAndExplicitFlag",
                   "capabilitiesFailClosedAndVisibleProgressCannotSkipAnObservedGap",
                   "inboxDiscoversNewestRoomBeyondFirstThousandAndTwentyFourIds",
                   "staleLeaveAndRemovalCannotRetireConcurrentInvitationAcceptance",
                   "inboxProjectionFiltersBeforeChoosingLatestAndRequiresCurrentLineage",
                   "disabledProviderNeverEchoesSourceText"):
        check(any(name.startswith(method) for _, name in results["Verify"]), method)
    print("Validated source, artifact, evidence, XML totals and candidate vectors")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("run", type=Path)
    parser.add_argument("full", type=Path)
    args = parser.parse_args()
    compare(args.run, args.full)
