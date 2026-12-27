# TV3 Final P0 acceptance

**PARTIAL.** The pinned backend supports isolated DIRECT staging, Media transfer and GROUP TEXT candidates. Physical Android A/B and the unresolved owner contracts remain acceptance gates.

## Source and staging identity

| Item | Verified identity |
| --- | --- |
| Backend executable source | `d2ed57b8f5e73259093378c9e0621576d2f1cfc9` |
| Mounted JAR SHA-256 | `6215547a234d4b434cfe1f9dc66b26d9e9c0c0c22a1734b96307e4d975ab6061` |
| Full P0 handoff | `4eb9ecb46137a26fb3ea9112813b470460fcb815` |
| Evidence recovery and branch base | `8716c483555ec92592e85b4435a8a49e3d3d4962` |
| Final P0 and Fast-Track | `5e66f4be6ff3c8806e22ceffe104c9fb3db49e53` and `6ce53a584d57d257314e3c7223a36032ceed7313` |
| Android TV1 and TV2 | `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f` and `725476db9b3f225ebdc6347a1843d2fb52553d4f` |
| Android candidate and PR #41 remote HEAD | `fadfebe3868899d2175c3226316bdb2bd61aed88` and `b794aa08dfe36c992af70963897b2f3e02cbea21`, respectively |
| Runtime | Temurin Java 21.0.13.1 and PostgreSQL 16.16 |
| Loopback origin | `https://nexa-stage.test:24444` using TCP `127.0.0.1:24444`, WSS at `/realtime` |
| TLS leaf | SAN `DNS:nexa-stage.test`, SHA-256 `e0811067f71e4083dbf9ad6c1eaeb1ef1d73557c0e4f0d86979a8018972f122c`, valid from 2026-12-10 22:10:19 ICT through 2026-12-12 22:10:19 ICT |

The runner enables Auth, privacy, Contacts and DIRECT REST/WSS candidates. Caddy is the only service with a host bind. PostgreSQL uses the Compose internal network. Media and GROUP candidate profiles are reserved for the disposable test host. Compose supplies application, pool, queue and frame limits. The runner uses a unique project and removes that project's containers, volumes and temporary credentials on exit. Its rollback scope is the new disposable project. [Compose configuration](../../../backend/staging/compose.yaml).

The laptop currently uses a different Wi-Fi access point from the previous LAN run. ADB listed zero attached devices. TV1/TV2 need a verified shared network with a hostname that resolves from both phones and a matching trusted certificate, or an approved named tunnel. The old staging JAR and certificate have separate provenance. Loopback credentials are synthetic and scoped to that disposable run. Device account handoff awaits a persistent reachable staging origin and a private channel.

The second probe verified trusted HTTPS, Auth login, distinct JVM-backed sessions, profile lookup and A/B friendship. It verified DIRECT REST, WSS READY, subscriptions, persisted ACK, bidirectional LIVE, exact replay and reconnect. Logout revoked B's bearer for REST and WSS. C received concealed denial. PostgreSQL confirmed exactly two rows at sequences 1 and 2, and both survived database, app and proxy restart. The first attempt reached mounted JAR and service health verification before interruption. Local smoke evidence is under `test-artifacts/tv3-final-p0-live-loopback-02/`.

Reproduce using the verified artifact and a fresh evidence destination.

```powershell
& ./backend/staging/verify-loopback.ps1 -Release tv3-full-p0 -Artifact $artifact `
    -EvidencePath $newEvidencePath -Python $python -HttpsPort 24444 -HttpPort 24081
```

## Executable slices and owner gates

| Scope | Backend and Android status |
| --- | --- |
| DIRECT Media | PostgreSQL upload/replay, download revocation at chunk boundaries and bounded opt-in cleanup are covered. The latest TV2 PR head adds filename verification to upload metadata. Attachment-only and mixed SEND require TV2 approval of the type, ordered fingerprint, ACK and linked HISTORY/LIVE DTO. [Media handoff](../../tv3-full-p0/TV3_MEDIA_BACKEND_HANDOFF.md) |
| GROUP | The existing WSS gateway carries disposable GROUP TEXT subscription, SEND/ACK/LIVE and per-period history. TV2 must settle the REST SEND response and shared subscription/error behavior for Android activation. [GROUP handoff](../../tv3-full-p0/TV3_GROUP_BACKEND_HANDOFF.md) |
| Membership | TV1 PeopleDirectory and OWNER invitation/explicit rejoin are covered. TV1/TV3 must settle leave/remove, last OWNER, transfer and historical visibility for pre-existing groups. [PeopleDirectory comparison](TV3_TV1_PEOPLE_DIRECTORY_INTEGRATION.md) |

## PostgreSQL evidence

The independent December 9 exact-source reproduction ran Java 21, Maven 3.9.16 and PostgreSQL 16.16. Reported counts overlap.

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| Media | 16 | 0 | 0 | 0 | 0 |
| Groups | 35 | 0 | 0 | 0 | 0 |
| REST | 34 | 0 | 0 | 0 | 0 |
| Contacts | 31 | 0 | 0 | 0 | 0 |
| WSS | 22 | 0 | 0 | 0 | 0 |
| Original TV1 | 4 | 0 | 0 | 0 | 0 |
| Combined backend | 46 | 0 | 0 | 0 | 0 |
| Full Maven Verify | 309 | 0 | 0 | 0 | 0 |

Full Verify used `mvn.cmd -o -B -f backend/pom.xml clean verify` with the recorded Maven repository override. The reproduction directory includes exact focused commands, exits, logs, and Surefire XML. The December 10 smoke uses the original artifact and tests staging independently. [Source manifest](https://github.com/datcaq/NEXA-Chat/blob/8716c483555ec92592e85b4435a8a49e3d3d4962/evidence/tv3-integrity-recovery-20261209-v1/SOURCE.sha256) · [Evidence manifest](https://github.com/datcaq/NEXA-Chat/blob/8716c483555ec92592e85b4435a8a49e3d3d4962/evidence/tv3-integrity-recovery-20261209-v1/EVIDENCE.sha256) · [Reproduction commands and logs](https://github.com/datcaq/NEXA-Chat/tree/8716c483555ec92592e85b4435a8a49e3d3d4962/evidence/tv3-integrity-recovery-20261209-v1/reproduction).

The live smoke and isolated Compose cleanup both exited 0. Disabling WSS in the disposable host returned concealed 404 for the authenticated upgrade. [Live smoke evidence manifest](TV3_LIVE_LOOPBACK_EVIDENCE.sha256).
