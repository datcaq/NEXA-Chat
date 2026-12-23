"""Executable specification only. No network, sockets, database or Android client."""
import json
import re
from pathlib import Path
from uuid import UUID

import jsonschema

root = Path(__file__).resolve().parent.parent


def check(condition, label):
    if not condition:
        raise ValueError(label)


def read(name):
    return json.loads((root / name).read_bytes())


def examples(name):
    return [json.loads(x) for x in re.findall(r"```json\n(.*?)\n```",
            (root / name).read_text(encoding="utf-8-sig"), re.S)]


def accepts(spec, shape, value):
    schema = {**spec, "$ref": "#/components/schemas/" + shape}
    return jsonschema.Draft202012Validator(schema, format_checker=jsonschema.FormatChecker()).is_valid(value)


spec = read("TV3_V3_OPENAPI.yaml")
vectors = read("TV3_V3_VECTORS.json")
for key, expected in (("valid", True), ("invalid", False)):
    for value in vectors[key]:
        check(accepts(spec, "Inbox", value) == expected, key)
item = vectors["valid"][0]["items"][0]
check(accepts(spec, "Summary", {**item, "title": None}), "nullable title")
check(not accepts(spec, "Summary", {k:v for k,v in item.items() if k != "title"}), "required title")
for error in vectors["cursorErrors"]:
    check(accepts(spec, "Error", error["body"]), "cursor envelope")
    check({"INVALID_CURSOR": 400, "CURSOR_EXPIRED": 409, "MEMBERSHIP_CHANGED": 409}
          [error["body"]["code"]] == error["status"], "cursor mapping")
for example in vectors["projectionOnly"]:
    check(not accepts(spec, "Inbox", example), "read state exposed before activation")
caps, transitions = examples("TV3_V3_C2_CAPABILITY_CONTRACT.md")
check(accepts(spec, "Capabilities", caps), "discovery")
for case in transitions:
    flags = (case.get("discovery") or {}).get("capabilities", {})
    if case.get("readReceiptFlag") and not case.get("readCursorFlag"):
        outcome = "startup-rejected"
    else:
        outcome = "inbox-only" if flags.get("inbox.v1") is True else "legacy"
    check(outcome == case["expected"], "capability fallback")

direct, group, result, gap, rejected, foreign, hidden = examples("TV3_V3_C1_READ_THRESHOLD_CONTRACT.md")
cases = read("TV3_V3_VECTORS.json")["disposableC1"]
check(cases == dict(direct=direct, group=group, result=result, gap=gap, rejected=rejected,
                    foreign=foreign, hidden=hidden), "C1 published vector parity")
check(accepts(spec, "C1Threshold", result), "persisted threshold")
for kind, body in [("C1Group", group), ("C1Direct", direct)]:
    check(accepts(spec, kind, body), kind)
    for field in body:
        check(not accepts(spec, kind, {k: v for k, v in body.items() if k != field}), field)
    for extra in [{"actorId": body["throughMessageId"]}, {"elapsedMillis": 500},
                  {"observedMessageIds": []}, {"observedMessageIds": [body["throughMessageId"]] * 2},
                  {"visibilityRevision": "01"}]:
        check(not accepts(spec, kind, {**body, **extra}), kind + " invalid fields")
check(not accepts(spec, "C1Group", direct) and not accepts(spec, "C1Direct", group), "C1 scope")
check(group["observedMessageIds"] == [group["throughMessageId"]], "GROUP prefix")
check(result["throughMessageId"] == direct["observedMessageIds"][-1] and result["serverSequence"] == "9",
      "threshold")
check(gap["observedMessageIds"] != direct["observedMessageIds"] and rejected["code"] == "INVALID_REQUEST",
      "omitted prefix")
check(foreign["throughMessageId"] not in direct["observedMessageIds"] and hidden["code"] == "NOT_FOUND",
      "concealment")
for error in rejected, hidden:
    check(accepts(spec, "Error", error), "R1 envelope")

data = read("TV3_V3_WSS_VECTORS.json")
revisions = {}
seen = set()


def apply(case):
    if not case.get("negotiated", True):
        check(case["frame"] is None, "unnegotiated frame")
        return "legacy"
    if case.get("connection") == "reconnected":
        revisions.clear()
        seen.clear()
        return "discover-and-reload"
    frame = case["frame"]
    for field in ("eventId", "conversationId", "lineage"):
        UUID(frame[field])
    if frame["lineage"] != data["current"][frame["conversationType"]]:
        return "drop"
    if frame["visibilityRevision"] != data["visibilityRevision"]:
        return "purge-and-reauthorize"
    domain = tuple(frame[k] for k in ("conversationType", "conversationId", "lineage", "visibilityRevision", "kind"))
    key = domain, frame["eventId"]
    revision = int(frame["revision"])
    if key in seen or revision <= revisions.get(domain, 0):
        return "drop"
    seen.add(key)
    revisions[domain] = revision
    return {"SUMMARY_CHANGED": "refetch", "READ_ADVANCED": "read-snapshot",
            "DELIVERY_CONFIRMED": "history"}[frame["kind"]]


for case in data["cases"]:
    check(apply(case) == case["expected"], case["name"])

# Synthetic per-dimension evidence revisions for a single recipient and message.
state = [None, None]
for step in data["receipts"]:
    if step["source"] in ("restore", "unsupported", "retired"):
        state = [None, None]
    elif step["source"] in ("HISTORY", "device2"):
        for i, field in enumerate(("delivered", "read")):
            if field in step and (state[i] is None or step[field] > state[i]):
                state[i] = step[field]
    check(state == step["expected"], step["source"])

print("Offline candidate checks passed: Inbox, C1, C2,", len(data["cases"]),
      "event cases and", len(data["receipts"]), "receipt transitions")

check(accepts(spec, "ProgressSummary", {**item, "readThrough": "1", "unreadCount": 1}), "known read")
check(not accepts(spec, "ProgressSummary", {**item, "unreadCount": -1}), "negative unread")
