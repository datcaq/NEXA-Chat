# TV3 Premium V3 · isolated transport handoff

Tested source 862cc5a68fd10daecc764d80c7d0d493badc5eea, tree 2f8149b751e86819033e903706ff2566ed6a1af9.
JAR SHA-256 edb1d81e6ba35c6d2f2f09e57b83071863ecd2a5e32b9a644dcf5c803a748af7. The handoff commit adds test tooling, contracts and offline deployment review files only.
TV2 reference 25dd1dae0cbf6796ab0dae4a00164b4ee023f61a. TV1 reference 8625368bdff210c29056a045290ccb8f63b4dd57.
Issues #42 and #43 contain no new joint signoff for these extensions. Existing Inbox decisions remain in force.
The local lab protocol below is a proposal for transport integration. Do not turn on Android features from lab availability.

## Reproduce from repository root

Windows PowerShell 7, JDK 21, keytool, OpenSSL, Python 3 with PyYAML, bcrypt, websocket-client and Pillow, Docker Desktop Linux containers with Compose. Use Git LF checkout for shell scripts. Download the draft JAR into a private directory. Use a fresh runtime directory and free ports. No remote connectivity required after dependencies and images are cached.

```powershell
$dir = Join-Path $env:LOCALAPPDATA ("NexaFinal-" + [guid]::NewGuid())
$r = "docs/architecture/tv3/final-runtime/runtime"
& "$r/start.ps1" -Artifact "$env:USERPROFILE/Downloads/nexa-tv3-862cc5a.jar" -Directory $dir -ExpectedSha256 "edb1d81e6ba35c6d2f2f09e57b83071863ecd2a5e32b9a644dcf5c803a748af7"
python -u "$r/probe.py" $dir
docker compose -f "$dir/compose.yaml" stop
```

The probe is single-run per fresh project. It creates three independent accounts, restarts its own DB and JVMs and restores a separate clone. Keep accounts.json, app.env, credentials and CA material private. Trust only that lab's CA. Emulator 10.0.2.2 resolves to its own host. For each other laptop reproduce locally. Ports 30443 legacy Inbox, 30444 progress and 30445 replica bind 127.0.0.1. The existing 29443–29445 lab remains separate.
For the suite use backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead 862cc5a68fd10daecc764d80c7d0d493badc5eea -Suite Verify with -Jdk, -Maven, -EvidenceRoot and unique -RunName on the tested commit. The runner archives the exact commit and runs offline Maven clean verify.

## Compatibility and decisions

GET /api/v1/capabilities advertises inbox.v1 on all three, read-cursor.v1 on progress nodes only and read-receipt.v1 false. Keep all additional capabilities absent. See ../premium-v3/v32 for existing cursor and nullable contracts. TV1 should clear cached preview, title, counters and receipts on session, authority or visibility change. A missing state stays unknown. Never infer Seen from a display timer.

See openapi.json for the lab extension, events.schema.json for negotiated frames and vectors.json for structural examples. Use authenticated HTTPS. Bind room, current directAuthorityId or membershipPeriod, visibilityRevision and actor session on every call. Decimal revisions are strings. Discard late responses after scope change. Use 400 INVALID_REQUEST, 401 UNAUTHENTICATED, concealed 404 NOT_FOUND, 409 IDEMPOTENCY_CONFLICT or MEMBERSHIP_CHANGED, 503 AUTHORITY_UNAVAILABLE. Treat framework rejection separately. Do not retry changed operations with the same key.

1. DIRECT recipient PUT delivery has no body. Sender receipt lookup returns server timestamps for independently persisted facts. READ requires committed progress. Neither socket dispatch nor persistence ACK implies delivery. Offer only nexa.premium.lab.v1 on /realtime and require echo, authenticate, subscribe with connectionGeneration then send premium.sync as in vectors. Resume by recipient scope with separate read/delivery revisions. At most eight delivery events per request. Reconcile read and summary as a pair before advancing the read offset. Revisions are monotonic, not contiguous. Dedupe by scope and eventId. SUMMARY_CHANGED triggers refetch. This is client-requested reconciliation, not unsolicited peer push. TV2 must accept recipient ACK, disclosure, sender HISTORY mapping and bilateral production protocol. nexa.premium.v1 stays off.
2. Reply uses a separate POST and visibility-checked GET. Target ID can be null after loss of visibility. TV2 must agree on legacy SEND/ACK/HISTORY/LIVE extension and redaction.
3. Reaction PUT uses expectedRevision plus operationId, null removes. Counts use decimal strings. DIRECT_VISIBLE includes an eligible peer, SELF_ONLY never represents GROUP totals. TV2 and TV1 must confirm roster policy, emoji and event semantics.
4. GROUP uploads use raw bytes with lowercase SHA-256. PUT uses operation UUID, DELETE uses returned attachment UUID. POST media requires caption and 1–8 ordered IDs. Download per 65536-byte chunk using offset and fresh admission. Lab storage is bytea. TV2 must reconcile single-file commit and ordered settlement, caption and attachment-only policy. No unapproved attachment metadata added to legacy LIVE.
5. LOCATION requires per-operation consent. Separate typed sequence and viewer snapshot isolate it from legacy TEXT, Inbox and LIVE. TV1/TV2 must agree precision, retention, consent UX and typed wire. Never log coordinates.
6. VOICE uses lab-only mono PCM16 WAV at 16 kHz up to 60 seconds and 2000000 bytes. Stage under operation, then POST empty body. GET detail and playback recheck viewer scope. TV2 must confirm recorder format, limits and transport. No public codec selection.

Typed timeline is descending, before is exclusive. No automatic legacy Inbox preview, live typed push or cross-stream ordering is promised. No shared deployment, Android parser acceptance or public release. TV3 must still validate general upgrades, storage quotas, expired blob cleanup, race coverage for full transfers and unapproved integrations before activation.

Verified backend subtree 906719922dec754f163f80b74fc7a2836feef87c and src subtree 1ef43be29ce611a221bc6d540a8bf9864387a9d3. See runtime-evidence.txt and suites.tsv. The first targeted run on 5429d89 failed 1/29 for changed reply targets. Final clean verify includes the same 29 passing. XML and raw logs stay local. V20261218_1 is bootstrapped only in the new private DB. Flyway premium_lab_history baseline 0 applies private V1–V6, unrelated to default V1. Fresh, repeat startup and clone restore tested. No shared upgrade or downgrade certified.
