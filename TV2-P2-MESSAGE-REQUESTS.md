# TV2 P2 Message Requests handoff

Baseline f5ca6ff9cfc3e4cceba7aa9e495d1e9a36311207. Test sources only. Production transport remains OFF.

## Publication boundary

TV1 approval was reported to TV2. The exact decision text was not located in TV1 22eeb56c869c0d58b921ee31432ffbfa065660fc or the [PR discussion](https://github.com/datcaq/NEXA-Chat/pull/41#issuecomment-7864358647).
At TV3 5f5d02c169aa96ca4ef030a352cb2dc4a91f17d4 the [proposal](https://github.com/datcaq/NEXA-Chat/blob/5f5d02c169aa96ca4ef030a352cb2dc4a91f17d4/docs/architecture/tv3/v4-p1-readiness/TV3_V4_P1_MESSAGE_REQUEST_ARCHIVE_CONTRACT.md) and [handoff](https://github.com/datcaq/NEXA-Chat/blob/5f5d02c169aa96ca4ef030a352cb2dc4a91f17d4/docs/architecture/tv3/v4-unified/README.md) leave status mapping unresolved.
Neither final-runtime OpenAPI defines this resource. No corresponding contract vectors were found in the published TV3 vector files, including v4-unified/policy-vectors.json. GROUP invitation operations are unrelated.

## TV1 integration boundary

* Keep controls and badge unavailable pending an authenticated Requests source. PreferenceSource passes an empty request list for Archive. A resulting zero is not server evidence of zero requests. Never add Requests to Global Unread.
* Only a complete authorized request snapshot can drive the fixture badge. Count incoming unread pending rows only in this model. No preview, friendship mutation, or DIRECT authority follows from a row or a successful command. Require independent current server consent and grant before opening DIRECT.
* REJECT and REJECTED are existing proposal symbols only. Await final refusal spelling, expiry boundary and TTL, cooldown, reverse-pair outcome, unread initialization and clearing, and consent direction. The fixture supplies eligibility directly and has no local timer.
* Reuse the same command for ambiguous retries. Actor, operation and fingerprint deduplication are proposed. The fixture checks command identity locally and cannot prove backend persistence or conflict semantics. Reconnect requires an authoritative refresh. Dispose the owner on account or session retirement.
* Before activation obtain the approved policy reference, serving OpenAPI, capability and vectors. Test actual expiry races, reverse requests, cooldown, atomic grant issuance, replay and independent badge synchronization with authenticated clients.

## Evidence

Focused JVM 45 passed, zero failures or skips. MessageRequestPolicyTest 8, MessagingRepositoryTest 8, MessagingContractTest 13, UnifiedTransportTest 12 including MockWebServer network denial, GlobalUnreadTest 4. No shared transport or auth edits. Broader regression skipped. Android executable acceptance blocked pending public contract and runtime.
