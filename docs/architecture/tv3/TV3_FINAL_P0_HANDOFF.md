# TV3 Final P0 handoff

Overall **PARTIAL**. This branch delivers a permissions-aware Groups directory and bounded local Media staging. GROUP messaging, Media HTTP and physical Android acceptance still require the owner inputs below.

## Exact sources

| Source | Revision |
| --- | --- |
| Candidate branch | `integration/tv3-final-p0` |
| Verified staging base | `4a042d46cd971e81587b8da54b7fc4f1778d2abf` |
| Tested backend implementation | `0ac94a533e5d1a9be1d608312fae6b6bfa2af82e` |
| Published candidate HEAD | The `git-heads.txt` evidence file records local and origin HEAD after publication. |
| Running LAN executable | `99456395b5a502b816294b1d9eeacb0303b9e62b` |
| Verified unified Android branch | `codex/tv1-unified-android` at `72b99743a5e6e034c66415fc5aee20254f957485` |
| Android owner pins | TV1 `9f18a65a912c7f4f89443a021ee82786b44ab4fb`, TV2 `680d80291f6ec7e6d697c3363a84cd9aa70ec93b`, TV3 `5ce9d68bd72b53cafe74467ee873b04fb6402054` |

The code changes are the Groups directory, its HTTP regression, Media binary staging and its unit tests. The tested candidate preserves Flyway V1 and the accepted Auth, DIRECT and WSS source and defaults. The LAN runs the separately pinned executable.

## Owner handoff

| Scope | Status | Owner and next deliverable |
| --- | --- | --- |
| Groups PeopleDirectory backend | **COMPLETE** for the opt-in candidate. Existing Group invite and roster regressions are **ACCEPTED** within backend test scope. | TV1 binds the scoped Android picker to the exact endpoints and preserves account-scope cancellation. TV3 coordinates an approved staging deployment. [Groups report](TV3_GROUPS_FINAL_INTEGRATION_REPORT.md) |
| GROUP history, send, realtime and leave/remove | **BLOCKED** | TV2 and TV3 agree on GROUP wire, storage/sequence ownership and shared transport routing. TV1 and TV3 agree on the membership-period/revocation contract for authorization. |
| Media contract and storage | **PARTIAL** | TV2 confirms Media DTOs, binding fingerprint and ACK behavior. TV1 reviews current-session and history revalidation. TV3 supplies authenticated transport and atomic metadata linkage once the wire and lineage are reviewed. [Media contract](TV3_MEDIA_P0_CONTRACT.md) · [Implementation report](TV3_MEDIA_P0_IMPLEMENTATION_REPORT.md) |
| TV2 LAN peer access | **BLOCKED** | TV2 and TV3 verify simultaneous association to the same trusted Wi-Fi, current addresses and bidirectional ARP before repeating TCP 18443. Current CA SHA‑256 remains `f62f67cc9c4cf93654190e44dcb09cc5d6918189acd96a762dae015fd4462bd7`. [LAN preflight](TV3_P0_00_SHARED_LAN_TOPOLOGY_REPORT.md) |
| Physical Android A/B | **BLOCKED** | TV2 verifies certificate-checked HTTPS/WSS from another device and supplies the APK SHA. TV1 runs Device B using the approved trust and verified origin. |

## Verification evidence

The independent backend run uses Java 21 and disposable PostgreSQL 16.16. Focused REST and Groups both exited 0 with 11 and 20 PASS respectively. The five Media unit cases exited 0. Full Maven Verify returned **274 PASS, 0 failures, 0 errors, 0 skips**, exit 0. The Groups and Media reports identify requested cases that were outside these suites because the dependent runtime is absent.

The evidence directory `test-artifacts/tv3-final-p0-verify/` contains Maven commands, exits, Surefire XML, `postgresql-startup-sanitized.log`, `c5-concurrency.txt`, `SOURCE.sha256`, `EVIDENCE.sha256` and `git-heads.txt`. The [published source manifest](TV3_FINAL_P0_SOURCE.sha256) covers the changed code and reports.
