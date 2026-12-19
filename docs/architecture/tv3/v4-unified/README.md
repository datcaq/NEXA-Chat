# TV3 unified candidate for local review

Windows PowerShell 7, Docker Desktop Linux containers, JDK 21 (JAVA_HOME), Python 3.11+, OpenSSL 3 on PATH. Use a short local path. Verify the ZIP hash against the draft release before extracting. From the extracted root:

~~~powershell
python -m pip install bcrypt PyYAML websocket-client Pillow
$dir = Join-Path $env:LOCALAPPDATA ("Nexa-" + [guid]::NewGuid().ToString('N'))
./launch.ps1 -Directory $dir
docker compose -f "$dir/compose.yaml" ps
~~~

Require three identical JAR hashes and three independent logins. Serving health checks expect internal HTTP 204. Each host gets its own nexa_day7_android_disposable PostgreSQL 16.16 database, A/B/C in private accounts.json, no friendship preseed. Never share that directory. Trust only the public ca.pem in a disposable debug client. CA expires after seven days. Preserve hostname checks. Use https://10.0.2.2:36444/api/v1 and wss://10.0.2.2:36444/realtime from the Android emulator, 127.0.0.1 from Windows. Replica 36445, legacy 36443. Loopback only. Use two clients of one stack for messaging. Two separate installations cannot exchange messages.

See results.json for the serving-candidate registry and identity, suites.tsv for Maven and docs/architecture/tv3/final-runtime/serving-openapi.json for the candidate routes. Discover GET /api/v1/capabilities with a valid bearer. Legacy exposes Inbox with cursor and receipt false. No public password change, advanced Premium lab routes, official Premium WSS or GROUP lifecycle activation. No production rollout.

Stop only this generated project with ./launch.ps1 -Directory $dir -Stop. Keep the directory private until disposal. For a reset use a new directory after stopping. Never target shared data.

The launcher generates Caddyfile, compose.yaml, CA keys, signer, passwords and cursors locally. Bootstrap runs ordered /bootstrap/0*.sql once per fresh DB, including raw progress and V4. Only the separate lab profile runs Premium lab Flyway with canonical enabled. Never run V4 Flyway over raw V4 tables. The orders.py clone rehearsal excludes raw V4 and uses distinct Flyway histories for both migration orders.

## Acceptance scope

Tested merge 308b7d12756c98fc69ebb128b492b082d80c4b64. Later changes are launchers, probes, contract evidence and instructions only. Review image ID is separate from the pinned Java image mounting the same binary in Compose. Serving tests used 36443–36445, lab 33443–33445, V4 rehearsal 24443–24445. Initial P1 startup on Windows reserved port 38444 and a second attempt on an occupied subnet failed before tests. The successful run uses 10.239.226.0/27 and 10.239.226.32/27. Portable serving needs 10.239.218.0/27 and 10.239.218.32/27 free.

GROUP leave was a fixture transition. Rejoin checked the new period. Password rotation and unfriend used internal operations. Revocation closed a real WSS subscription. No independent password-change HTTP flow or Android end-to-end claim. Restored sessions are retired, not migrated as live credentials. Archive pagination uses current authority and invalidates stale partitions. Lab timeline visibility and archive pagination were exercised separately. The lab socket replay test does not establish official public Premium push support.

Private logs are represented by digests and selected results. Do not upload raw credentials, session inventories, restore data or private logs. Reproduce from checkout using the scripts under final-runtime/runtime, v4-p1-implementation/prepare.py and v4-unified/orders.py on a seeded disposable serving stack only.
