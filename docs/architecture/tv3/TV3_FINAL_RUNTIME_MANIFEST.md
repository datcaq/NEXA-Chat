# TV3 runtime manifest

datcaq/NEXA-Chat on integration/tv3-backend-final-closure. Frozen documentation HEAD 733e8fede2d654b324be31f5410dbe9957231704. Executable commit 1ee61f3664b5e3b455eeeeab22171dc565b28b05 is an ancestor with the same backend tree. Find this evidence publication revision with `git log -1 --format=%H -- docs/architecture/tv3/TV3_FINAL_RUNTIME_MANIFEST.md`.

Original and mounted backend.jar SHA-256 `7bd031d11fcb18cee2ba1d474c00f04e60f133c1f36dff056b5fe5fca3453db9`. Original under D:/01_PROJECTS/Nexa-Chat/test-artifacts/tv3-user-closure-final03/tested-source/backend/target/backend-0.1.0.jar. Archived Maven 3.9.16 JDK 21 run `mvn.cmd -o -B -f backend/pom.xml clean verify` exited 0. [354 tests and focused runs](TV3_FINAL_P0_TEST_MATRIX.md). Rechecked 149 source entries and 48 evidence entries including Verify-xml. No rebuild.

## Deployment on 2026-12-15

Project nexa-tv3-closure-df54be8322. All three services healthy. Current IDs, UTC starts and pinned image digests from Docker inspect.

```text
0a968162562bae2e074d282dbba3e583dd4cc46e96685e58dfa751587681cbd7 2026-12-15T03:33:52.591450309Z eclipse-temurin:21-jre-jammy@sha256:a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c healthy
08c1d35432623691498b9bb5b54228ddc1b874f04128c62e918939bf3a1f8db0 2026-12-15T03:32:01.852512988Z caddy:2.10.2-alpine@sha256:4c6e91c6ed0e2fa03efd5b44747b625fec79bc9cd06ac5235a779726618e530d healthy
3ae14da1d4b5c382718ef3034c56f7a495148c9457df8fe7a54210cfa26bb7c5 2026-12-15T03:31:59.553100585Z postgres:16.16-alpine@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d healthy
```

App runs Temurin 21.0.13.1 and Spring Boot 3.5.16 with direct-disposable-test. [Base](../../../backend/staging/compose.yaml), [closure](../../../backend/staging/compose.closure.yaml) then [LAN](../../../backend/staging/compose.lan.yaml). Compose config checked. Candidate Auth, Privacy, Contacts, User API, DIRECT REST/WSS and epochs, MEDIA and settlement, GROUP directory, invitations, people, membership periods, lifecycle, SEND, HISTORY and WSS enabled in this disposable stack only. Flyway disabled. Runtime app.env requires separate DIRECT and GROUP cursor keys, issuer, signing key ID and JVM truststore as described in the [runbook](TV3_SHARED_STAGING_DEPLOYMENT_REPORT.md). Additional non-secret values used here

```text
NEXA_MESSAGING_GROUP_CANDIDATE_CURSOR_TTL_SECONDS=600
NEXA_MESSAGING_GROUP_CANDIDATE_MAX_BODY_BYTES=16000
NEXA_MESSAGING_GROUP_CANDIDATE_LOCK_TIMEOUT_MS=3000
NEXA_MESSAGING_GROUP_CANDIDATE_IDLE_REVALIDATION_SECONDS=2
SPRING_SERVLET_MULTIPART_ENABLED=true
SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE=3MB
```

PostgreSQL 16.16, database nexa_day7_android_disposable on new volume nexa-tv3-closure-df54be8322_pgdata. Verified empty before first start. LF init-db.sh ran with 14 SQL mounts, init completed and accounts initially zero. No DB host port. Old project, JAR and volume left in place.

## Transport

HTTPS origin https://192.168.1.17:19443 and wss://192.168.1.17:19443/realtime. Private wireless inbound TCP 19443 restricted to 192.168.1.0/24 and local 192.168.1.17. HTTP 19080 binds only to loopback. No public ingress. Internal JWKS name nexa-stage.test. Fresh disposable CA and leaf, SAN DNS nexa-stage.test and IP 192.168.1.17. TLS 1.3 checked from host with explicit CA and normal IP validation. Leaf expires 2026-12-22T03:28:47Z.

- Leaf SHA-256 fdf5ee3342f75a504566523575c7da57494608193b89ea160f97c3a6fc448786
- CA DER SHA-256 8e39e0fb9bd9aac463bc6c401a33406c7f731694a59495810e3cc9a8fadc09bc
- Private host evidence %LOCALAPPDATA%/nexa-tv3-closure-df54be8322. EVIDENCE.sha256 digest 03ceac5ff484439b8921ab7a67d211e88034363e4d858718121c09fbb0049011. Excludes credentials, keys and environment files. Do not share raw runtime directory.

## Stop and recovery

From PowerShell at repo root on this host, use the project-scoped commands below. Retain the volume. Do not use down -v. After stopping, disable the named rule as administrator and remove the test CA from devices. Before resuming recheck IP, private subnet, release hash, CA validity and rule scope. If the database needs recovery, start a separate project and restore a verified disposable snapshot only.

```powershell
$p='nexa-tv3-closure-df54be8322'
$env:NEXA_STAGE_DIR="$env:LOCALAPPDATA/$p/runtime"
$env:NEXA_STAGE_HOST='nexa-stage.test'
$env:NEXA_LAN_ADDRESS=$env:NEXA_BIND_ADDRESS='192.168.1.17'
$env:NEXA_HTTPS_PORT='19443'
$env:NEXA_HTTP_PORT='19080'
$env:NEXA_HTTP_BIND_ADDRESS='127.0.0.1'
docker compose -p $p -f backend/staging/compose.yaml -f backend/staging/compose.closure.yaml -f backend/staging/compose.lan.yaml stop
Disable-NetFirewallRule -DisplayName $p
```
