# TV3 Day 7 Groups integration

**Verdict: DAY 7 TV3 PARTIAL**

## Source and approval

| Source | Exact revision | Used in this branch |
| --- | --- | --- |
| Approved D4-13 combined base | `eaee7ea47f4953e1b9f0c287655a538e36024c67` | Parent of the implementation |
| D4-15 candidate | `52e9030aa503e93d041fea140b311378641d8634` | RC01 tested independently. [PR #36](https://github.com/datcaq/NEXA-Chat/pull/36) remained open without recorded approvals at reconciliation. |
| TV1 Day 6 friendship flow | `5ec4cb8988be40f90d0173189d13013e5d501509` | Published Android flow, with no Contacts/Friend backend at this revision |
| TV1 Contacts remote binding | `5286e0fc17a6469cc482eddd4659c1f5a19a5092` | Client-side wire adapter with injected endpoint contract |
| TV1 persistent authority source | `78b2cfe1380c773963322fef96e6da9f14658974` | Reviewed against the inherited combined authority |
| TV2 integration branch | `e16005c32d03f3b51b2ddf8eb8750503bfecfc25` | Reconciled against the approved combined runtime |
| TV2 [PR #35](https://github.com/datcaq/NEXA-Chat/pull/35) | `67af961c116bd5d39489756a95d0640d35c1d6fd` | Open DIRECT REST candidate |

Branch `integration/tv3-day7-groups`. Implementation HEAD is `13b76691f0b613f4779255c92be711587b67bcbb`. The [published branch HEAD](https://github.com/datcaq/NEXA-Chat/tree/integration/tv3-day7-groups) includes this report. The evidence export pins its exact SHA and remote verification in `remote-head.txt`.

## Groups runtime and A/B/C acceptance

The candidate PostgreSQL directory uses the shared writable transaction, locks the current JWT-derived Auth session and reads account eligibility under the existing account fence. The HTTP request derives account and session identifiers from the verified principal. Candidate group account operations require both `nexa.privacy.postgres-candidate.enabled=true` and `nexa.groups.postgres-directory-candidate.enabled=true`.

| Scenario | Outcome |
| --- | --- |
| Independent A/B/C login, JWT and `/users/me` | HTTP acceptance exercises login with real candidate accounts and sessions. |
| A creates a group, repeats create, lists groups and reads details | HTTP 201, one persisted OWNER membership, stable group identity. The replay assertion compares identity, title, role and member count because PostgreSQL persists timestamp precision in microseconds. |
| B and C look up A's group before membership | Groups absent from their lists, detail and member endpoint return concealed 404. |
| OWNER and MEMBER access | Combined regression exercises both roles with persisted membership. Focused Groups tests cover owner-only invitation ACL using their existing test directory. |
| A invites B | Candidate HTTP returns 503 DIRECTORY_UNAVAILABLE and persists zero invitations. Relationship policy is required. |
| B accepts | From a seeded pending invitation, HTTP returns 503 and leaves the invitation pending with no membership granted. |
| B rejects and C attempts to reject | With the same persisted pending invitation, C receives concealed 404 and B records REJECTED with responded_at. |
| Eligibility change | Revoking A's account eligibility prevents a new group creation. Existing group read ACL is governed by active membership. |
| Remove member, leave, transfer owner | No accepted HTTP endpoints on this baseline. TV3 needs an approved authorization/lifecycle contract before adding them. |
| Contacts search and friendship creation/acceptance | Blocked on TV1 REST wire, persistent implementation, and discovery policy. |
| DIRECT REST | Existing PostgreSQL HTTP regression runs open/get/list/send/history and admission. The Day 7 C account receives a concealed history denial against the A/B conversation. The A/B DIRECT eligibility data is provisioned by the existing test setup. |
| Realtime delivery and ACK | Unverified. TV2 owns runtime transport, ACK and WebSocket acceptance. |

The inherited authority has a directional `DISCOVER` decision. TV1 must publish the exact invitation policy for invite and accept, including which account's discoverability applies when the authenticated caller is the invitee, how active friendship affects eligibility, and how denial/unavailability maps to the wire. Groups must use that authority and the existing account/relationship persistence, with canonical pair locks before the Auth session and sorted eligibility rows for cross-account decisions. No Contacts API or secondary relationship schema was added.

## RC01 and RC05

- RC01 on D4-13/Day 7 supports current-key issuance and existing cursor checks. Prior-key runtime overlap remains pending D4-15 approval. The independent run at the exact D4-15 candidate created multiple Spring configuration contexts with different key sets, verified the old key at 599 seconds, rejected the expired cursor at 600 seconds and rejected unknown key IDs. A rolling HTTP deployment across running instances was outside that focused test.
- RC05 is exercised through the actual resource-server filter. A session datastore outage returns 503 on Groups and DIRECT with the `no-store` cache directive. The existing invalid bearer 401 check remains in place.

## PostgreSQL test results

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| Http | 9 | 0 | 0 | 0 | 0 |
| Regression | 20 | 0 | 0 | 0 | 0 |
| Original | 4 | 0 | 0 | 0 | 0 |
| Cursor | 3 | 0 | 0 | 0 | 0 |
| Verify | 199 | 0 | 0 | 0 | 0 |
| RC01 candidate | 5 | 0 | 0 | 0 | 0 |

Surefire XML totals match the Maven summaries. The four TV1 regression methods are unchanged from D4-13.

## Reproduction and artifacts

Use Java 21, Maven 3.9.16, Docker, and an isolated `postgres:16-alpine` image verified to run PostgreSQL 16.16. The PowerShell runner in the evidence export starts a loopback-only disposable instance and provisions temporary TLS for the HTTPS JWKS test host. The `direct-disposable-test` test host opts into Auth, privacy, Groups and DIRECT candidates. With the runner in hand, run this from a clean checkout, setting the evidence path outside the repository.

```powershell
$day7Head = git rev-parse HEAD
& 'PATH_TO_EVIDENCE/run-day7-verification.ps1' -ExpectedHead $day7Head `
  -Suite Http,Regression,Original,Cursor,Verify -EvidencePath 'PATH_TO_NEW_EVIDENCE_DIR'
```

The runner executes `mvn -B -f backend/pom.xml clean verify` and focused `clean -Dtest=... test` invocations. Add `-Offline` only if Maven's local cache is populated. Cursor rotation on the candidate can be rerun from that revision with `mvn -B -f backend/pom.xml -Dtest=DirectRestCursorTest test`.

Evidence locations below are relative to the Day 7 export root. `EVIDENCE.sha256` covers the exported logs, commands, exits, XML and runtime versions. `SOURCE.sha256` covers the implementation and selected preserved files.

- `red/Http.log` captures the confirmed baseline gap for authenticated group creation, expected 201 and actual 503.
- `accepted/Http.log`, `accepted/Http-xml/` and `c5-concurrency.txt` provide combined HTTP, transaction and PostgreSQL wait evidence.
- `accepted/Regression.log` and `accepted/Regression-xml/` provide focused Groups persistence evidence with the existing test directory.
- `accepted/Original-xml/` records the four unchanged TV1 regression methods.
- `accepted/Verify.log`, `accepted/Verify.exit` and `accepted/Verify-xml/` provide the complete Maven run.
- `rc01-candidate.log`, `rc01-candidate.exit` and `rc01-candidate.xml` record the independent candidate run.

## Remaining owners

- **TV1** owns exact Contacts Search and Friend Request/Accept/Reject wire and PostgreSQL runtime delivery, discovery/block/eligibility acceptance, and the directional Groups invitation authority contract.
- **TV2** owns realtime transport and ACK verification on two independent sessions. RC02–RC04 source is preserved.
- **TV3** owns connecting the approved invitation policy on the shared transaction and rerunning the full two-user demo. TV1/TV2 approval is still required for D4-15. Flyway V1, R08 default DENY and production DIRECT defaults are preserved.
