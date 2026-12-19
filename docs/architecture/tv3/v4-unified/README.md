# TV3 V4 policy candidate for local review

Windows PowerShell 7, Docker Desktop Linux containers, JDK 21 (JAVA_HOME), Python 3.11+, OpenSSL 3 on PATH. Use a short local path. Verify the ZIP hash against the draft release before extracting. From the extracted root:

~~~powershell
python -m pip install bcrypt PyYAML websocket-client Pillow
$dir = Join-Path $env:LOCALAPPDATA ("Nexa-" + [guid]::NewGuid().ToString('N'))
./launch.ps1 -Directory $dir
docker compose -f "$dir/compose.yaml" ps
~~~

Require three identical JAR hashes and three independent logins. Serving health checks expect internal HTTP 204. Each host gets its own nexa_day7_android_disposable PostgreSQL 16.16 database, A/B/C in private accounts.json, no friendship preseed. Never share that directory. Trust only the public ca.pem in a disposable debug client. CA expires after seven days. Preserve hostname checks. Use https://10.0.2.2:36444/api/v1 and wss://10.0.2.2:36444/realtime from the Android emulator, 127.0.0.1 from Windows. Replica 36445, legacy 36443. Loopback only. Use two clients of one stack for messaging. Two separate installations cannot exchange messages.

See results.json for the serving-candidate registry and identity, suites.tsv for Maven and docs/architecture/tv3/final-runtime/serving-openapi.json for the candidate routes. Discover GET /api/v1/capabilities with a valid bearer. Legacy exposes Inbox with cursor and receipt false. No advanced Premium lab routes, official Premium WSS or GROUP lifecycle activation. No production rollout.

Stop only this generated project with ./launch.ps1 -Directory $dir -Stop. Keep the directory private until disposal. For a reset use a new directory after stopping. Never target shared data.

The launcher generates Caddyfile, compose.yaml, CA keys, signer, passwords and cursors locally. Bootstrap runs ordered /bootstrap/0*.sql once per fresh DB, including raw progress and V4 V401 followed by V402. Only the separate lab profile runs Premium lab Flyway with canonical enabled. Never run V4 Flyway over raw V4 tables. The orders.py clone rehearsal excludes raw V4 and uses distinct Flyway histories for both migration orders.

## TV1 and TV2 contract

On 36444 and 36445 only, require a verified bearer and discover password-change.v1 and global-unread.v1. Legacy responses have no new Inbox fields. The OpenAPI file and policy-vectors.json describe exact JSON. Treat a missing capability as unavailable.

POST /api/v1/auth/reauth accepts password and purpose PASSWORD_CHANGE. POST /api/v1/users/me/password accepts proof and newPassword. Both require application/json without query parameters, at most 2048 request bytes. Nonblank, valid UTF-8 passwords up to 72 bytes. No normalization. Keep proof only in memory. Expiry uses the PostgreSQL clock plus 300 seconds. The digest is scoped to actor, current session, purpose and current encoded credential. A successful change consumes the proof and retires all existing sessions and refresh families atomically. Require fresh login on 204, clear cached account data, disconnect sockets. Remote sockets use existing bounded revalidation. Do not promise instantaneous notification.

400 invalid input or unchanged password. 401 invalid credentials or retired session. 429 shared five-attempt account window of five minutes for valid-shaped operations including successes. 503 service unavailable. Never retry a password change automatically after network ambiguity. No passwords, tokens or proof in analytics or logs.

GET /api/v1/inbox/global-unread returns required nullable unreadCount as signed int64. Null means unknown progress on any included row or overflow. Zero is valid for no eligible rows. 503 means unavailable. Each request uses current Inbox admission over all eligible conversations. Archive selection is keyed by actor, conversation and current authority. No pagination token, page snapshot equality or archive revision inferred. A concurrent mutation can make a separate page newer or older. Invalidate on incoming message, read, archive mutation, authority change and reconnect. Refetch on the current session and discard stale responses. Clear on account change. No additional socket. Work alone never excludes a conversation.

## Reproduction in the source checkout

Use final-runtime/runtime/policy_stack.py with a fresh tool directory. Invoke its start.ps1 with -Serving, -Directory (new private folder), -Artifact and -ExpectedSha256. Run python docs/architecture/tv3/final-runtime/runtime/policy.py with the private folder, then repeat with --password. Ports 25443–25445 are test-only. The probe deliberately exercises failure and rotation and invalidates fixture credentials. Never run on a handoff database. GROUP leave is a SQL fixture. Rejoin goes through invitation acceptance. The limiter clock and proof expiry are advanced in SQL in the isolated tests. WSS measurement starts before the competing requests, not at commit.

## Next slice, not active

TV2 2078e0ee112d14b6e32fca090a1862f56da593af MessagingContract.Request requires id and sender UUIDs, status PENDING/ACCEPTED/DECLINED/CANCELLED and boolean unread. It explicitly defines no route. Start with an isolated projection test of proposed GET /api/v1/message-requests?direction=INCOMING with a scoped opaque cursor. Confirm the server status mapping (prior proposal REJECTED vs DECLINED), unread initialization, cancellation, expiry and cooldown before enabling. Proposed POST collection uses recipientId and operationId. Proposed /{requestId}/accept and /reject require expectedRevision and operationId. Scope comes from the session. Pending cannot open DIRECT, change friendship or expose messages. Require separate approval for the consent transition.

Run runtime/proof_restart.py against the same private folder last to race two distinct proofs after restarting PostgreSQL and all three nodes. See results.json for timing, lab scope and harness retries. The accepted WSS observation is elapsed time since the requests began.
