# TV2 messaging handoff

Backend source `884ac9b00bff99b6b944dd4fd6dbaffca8e32b63`. Compatibility **NOT VERIFIED** on Android. No TV2 acceptance recorded. No separate cross-owner User API review file was found in fetched Git history.

| Boundary | Implementation and review |
|---|---|
| DIRECT | Either direction blocks OPEN, new messages and disclosure. Stale grants stay retired. Original operation and requested scope are independent. HISTORY requires current authorization. |
| WSS | Existing sync.error NOT_FOUND on denied SEND. Pending LIVE is discarded. Reconnect rechecks current rights. No new unsolicited event. Local retirement is synchronous before block commit. Idle Android observation is unbounded. |
| GROUP | No forced loss of group access. Existing invitation policy still applies. |
| MEDIA | Admission before staging, in the write transaction and on response. Download rechecks each chunk. Previously admitted bytes cannot be recalled. Pending attachment SEND and its LIVE projection remain outside this slice. |
| Concurrency | Reproduce userRaceBlockBeforeRestAndWss, userWssBlockQueuedDelivery, userMediaBlockWhileStaging and mediaActualHttpTransferStopsOnLogoutBlockRetirementAndAuthorityFailure. |

[Locking, exact payload and recovery](TV3_DIRECT_BLOCK_AUTHORIZATION.md) · [HTTP contract](TV3_BLOCK_PRIVACY_API_CONTRACT.md) · [Evidence](TV3_P0_USER_API_TEST_MATRIX.md).

TV2 should verify reconnect and foreground behavior with fresh generations and subscription IDs, confirm the current error envelope and decide whether idle clients require a negotiated event or a bounded refresh. Do not restore pending sends automatically on unblock.
