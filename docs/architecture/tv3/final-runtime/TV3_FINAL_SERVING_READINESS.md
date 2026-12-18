# TV3 unified serving candidate · local handoff

## Exact identity and release boundary

Source 9363770c19468868b9d9d6d302c27c6677a4ebf6, tree 0308f81a249f35a4f65f990e1e07518cf5407cfe, backend 6c3b97d97e41d9a21a5a0cce45bb863e626c105f.
Built with Java 21 and Maven 3.9.16 using the isolated PostgreSQL 16.16 runner. Published HEAD adds verification tools and evidence. See jar.sha256, runtime-evidence.txt and suites.tsv. Local evidence is hashed in private-evidence.sha256. XML, credentials, signing material and raw logs stay private.

TV1 latest observed 6d5d07c886daeefdbbda3725e3fe13f255d66441 (V3.2). TV2 25dd1dae0cbf6796ab0dae4a00164b4ee023f61a (V3.3). TV1's publication does not contain the complete TV2 advanced layer. Issues 42 and 43 had no new cross-owner decisions. Keep production OFF. No Android deserialization, combined device or remote acceptance is inferred.

## Reproduction

Use PowerShell 7, Docker Desktop, Java 21, keytool, OpenSSL and Python with bcrypt, PyYAML, Pillow and websocket-client. Use Git LF for shell scripts. Run from repository root. Both commands create fresh random private projects, use locally generated certificates, and require free ports and non-overlapping Docker subnets. Run each probe once. The serving rehearsal bootstraps an isolated representative schema and local accounts externally. Its JVM profile is exclusively serving-candidate. It does not use a lab controller or shared DB. Its database role and signing credentials are local only.

```powershell
$r = 'docs/architecture/tv3/final-runtime/runtime'
$jar = "$env:USERPROFILE/Downloads/nexa-tv3-9363770.jar"
$sha = ((Get-Content "$r/../jar.sha256" -First 1) -split ' ')[0]
$serv = Join-Path $env:LOCALAPPDATA ("Serving-" + [guid]::NewGuid())
$lab = Join-Path $env:LOCALAPPDATA ("Unified-" + [guid]::NewGuid())
& "$r/start.ps1" -Serving -Artifact $jar -Directory $serv -ExpectedSha256 $sha
python -u "$r/serving_probe.py" $serv
python -u "$r/upgrade.py" $serv
python -u "$r/reserve_probe.py" $serv
& "$r/start.ps1" -Artifact $jar -Directory $lab -ExpectedSha256 $sha
python -u "$r/probe.py" $lab
python -u "$r/budget_race.py" $lab
docker compose -f "$serv/compose.yaml" stop
docker compose -f "$lab/compose.yaml" stop
```

Check exit status at every step. The probes deliberately interrupt only the newly created projects. Do not point at other environments. Port sets 32443–32445 and 31443–31445 are loopback only. Ports ending 443 expose the legacy-compatible Inbox. The 444/445 nodes have read progress enabled. No change to 29443–29445 or 30443–30445. Run backend/scripts/run-tv3-final-p0.ps1 with -Suite Verify, -ExpectedHead 9363770c19468868b9d9d6d302c27c6677a4ebf6, -Maven, -Jdk, -EvidenceRoot, -RunName on that source checkout. It exports git archive, then runs mvn -o -B -f backend/pom.xml clean verify.

## Versioned contract matrix

See serving-openapi.json for the enabled Premium REST subset and openapi.json for isolated extensions. Keep the two documents separate. See vectors.json, events.schema.json and the executable probes for wire examples. The existing /api/v1 users, auth, groups, conversations and /realtime remain unchanged. Serving flags are opt-in. 429 RATE_LIMITED with Retry-After seconds is a candidate response. 400 INVALID_REQUEST, 401 UNAUTHENTICATED, concealed 404 NOT_FOUND, 409 IDEMPOTENCY_CONFLICT or MEMBERSHIP_CHANGED and 503 AUTHORITY_UNAVAILABLE retain existing meanings.

| Feature | Existing serving behavior | Isolated extension under /api/lab/v3/{room}/{lineage}/{revision} | Missing decision |
|---|---|---|---|
| Inbox | GET /api/v1/capabilities and /api/v1/inbox gated by inbox.v1 | GET /snapshot | No combined legacy/typed cursor approved |
| Progress | PUT /api/v1/{conversations or groups}/{id}/read-cursor gated by read-cursor.v1 | No timing fields | Android observation threshold is UI policy |
| Receipt | read-receipt.v1 false | PUT /delivery/{message}, GET /history/{message}/receipt | TV2 DirectReceiptClient ACK route, sender disclosure and Seen mapping |
| Events | Legacy /realtime only | nexa.premium.lab.v1 with explicit premium.sync | TV2 PremiumEvents requires bilateral nexa.premium.v1 and agreement on delivery model |
| Reply | Strict legacy body | POST /reply, GET /history/{message}/reply | TV2 MessageActions and GroupChatWire SEND/ACK/LIVE shape for replyToMessageId |
| Reaction | Disabled | PUT or GET /reactions/{message} | TV2 revision type and emoji policy, TV1 GROUP aggregate disclosure |
| GROUP files | Legacy TEXT | PUT /uploads/{operation}, POST /media, GET /history/{message}/stream/{upload} | TV2 GroupMediaTransfer single commit versus ordered captioned settlement |
| Location | Disabled | POST /typed/{operation}/LOCATION | TV1 consent, precision and retention, TV2 typed contract |
| Voice | Disabled | PUT /voice/{operation}, POST /typed/{operation}/VOICE | TV2 recorder codec and playback limits |

No speculative public route exists for pending features. TV1 MessageColumn should render only confirmed capability state, clear all prior data on session or visibility changes, and keep null unread distinct from zero. ChatAdmission must still match current account, session, conversation, grant or period and visibility revision. Keep the original server identity on replay. Receiver-reported delivery and committed visible read progress are independent. No GROUP reader identity is disclosed. WSS offsets are monotonic per scope, not contiguous. SUMMARY_CHANGED invalidates a snapshot. Reconnect through authorized REST and deduplicate by eventId. No unsolicited premium push guarantee.

## Projection and storage limits

The legacy TEXT and DIRECT media timeline remains authoritative for progress. Own sends do not increase unread. The Group media caption shares a GROUP message ID. The private snapshot joins authorized visible rows and typed audiences, returns only own, kind, ID, optional visible quote, timestamp, lane and lane-local sequence. It does not expose location coordinates or audio bytes. It is a bounded display merge by timestamp, lane sequence and UUID. It does not allocate canonical cross-kind sequence numbers. Use scoped detail routes for attachments, reactions and receipt evidence. No typed unread, typed LIVE, combined Inbox preview or universal ordering is promised. A reviewed additive strategy for replacing the two lanes is still needed. GROUP reactions are SELF_ONLY. Reaction changes do not create timeline entries.

## Database and acceptance limits

Default Flyway V1 stays unchanged. Separate private V20261218_1 bootstrap precedes premium_lab_history V1–V6 and private V20261218_2 storage controls. Serving uses the representative underlying candidate schema with a distinct transactional serving-overlay.sql and revision 1. It has no dependency on premium_lab_history. This is not a shared Flyway allocation. Rehearsal exercises fresh startup, clone rollback, lock timeout, repeat apply and restore. A real target still needs schema inventory, role and grant verification, migration signoff, storage capacity review and release rehearsal. The database dump covers all persistent media. The deployment template requires external certificates, secrets and role provisioning. It has not served public traffic.

The first full run observed an expiry failure and the second observed an intermittent pg_stat_activity query-text assertion during lock polling. Both logs are retained. The final suite uses unchanged test assertions. The first failure prompted checking time bounds at reservation and linkage. A single repeat does not rule out clock or diagnostic sampling races. Multi-instance limits count trusted proxy source and authenticated JWT subject. A NAT may share source budgets. Do not infer production capacity from the 40-request loopback sample.

## Rehearsal results

Final Maven clean verify 368 passed, 0 failure/error/skipped. Both probes, restore, budget_race and reserve_probe exited 0. Legacy ports preserved. The run used application profile serving-candidate on the three serving JVMs and direct-disposable-test only on separate isolated lab JVMs. The release image was built offline and its embedded bytes verified. The full deployment template was parsed, not provisioned as a public service. Lab and serving integration used mounted identical JAR bytes.

Rate sample 40 GET capabilities requests, concurrency 4, zero errors. p50 133.59 ms, p95 217.61 ms, maximum 260.29 ms. Snapshot resource readings in runtime-evidence.txt are app, replica and DB in that order, not peak values. History limit 8/5s admitted eight and rejected four, then recovered. DB outage produced 503 and recovered to 204. Insufficient configured reserve produced 503. The lab transfers were cut off after logout and removal. The serving DIRECT download was cut off on block. These observations do not guarantee identical byte cutoffs. No physical disk saturation was attempted.

Remaining gates include Android approval and integration, unifying the timeline schema, direct storage budgeting and external retention, authenticated operational monitoring, verified target roles, session reconciliation on a restored clone, and real network and deployment acceptance. No laboratory result approves public quotas, read disclosure or premium push.
