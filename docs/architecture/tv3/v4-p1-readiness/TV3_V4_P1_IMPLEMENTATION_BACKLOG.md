# V4 sequencing · proposals, no reserved versions

|Order|Owner and prerequisites|Independent slice and acceptance|Decision still required|
|---|---|---|---|
|P1 A|TV1 Auth + TV3, existing sessions|Scoped list/revoke, concurrent refresh fails after revoke|Device labels and current-session UX|
|P1 B|TV1 + TV3, A|Password rotation and single-use proof, old family denied|Reauthentication strength|
|P1 C|TV1 + TV3, B|Recovery digest CAS and phone uniqueness race offline|Verification provider, abuse budgets|
|P1 D|TV1 + TV3, A|Dry-run deletion inventory, owner guard|Succession, retention and erasure|
|P1 E|TV3 + TV1 privacy, current pair fences|Request transition race and rollback, no grant from pending|Consent direction, expiry and friendship|
|P1 F|TV3 + TV2 Inbox|Per-actor archive partition and stale cursor rejection|Incoming and badge behavior|
|P1 G|TV3 signaling, TV2 WebRTC, TV1 host|DIRECT timeout/revoke simulation then private TURN trial|Channel, deadlines and relay budget|
|P1 H|Same owners after G|GROUP retirement under reconnect, SFU capacity measurement|Topology, privacy and cost|

Migration order after final V3 registry reconciliation: validate history checksums and version uniqueness in each target first. Use existing sessions for A. Add purpose-bound proofs and unique digests for B/C, separate retention jobs for D. E adds directional requests with partial unique pending pair and actor operation journal referencing existing relationship pairs. F independently adds actor/conversation archive preferences and revision index. G adds calls, participant intervals and terminal deadline index. H extends participants with GROUP periods. Allocate unused versions only after review. Neither A nor F depends on G. Preserve V1, R08 and existing grants. Rehearse each on disposable clone, compare row and constraint digests, force transaction failure, reapply, restore isolated backup with sessions retired. All V4 flags off.

## Consent update and next slice

TV1 approved bilateral minimum messaging consent from accepted friendship. Future Message Requests need a separate authority source, without manufacturing friendship. Preserve block priority, session retirement, R08 denial and fresh grant issuance. Archive remains independent.

Start P1-A in isolation with existing Auth sessions. TV1 owns UI and reauthentication, TV3 owns account-scoped list and transactionally revoking a selected session and refresh family. Test foreign ID concealment, two independent devices, idempotent revoke, concurrent refresh, stale JWT and WSS retirement. No credential material in responses. Password rotation follows A. Password reset and phone changes await verification policy. Deletion awaits retention and owner succession. DIRECT and GROUP calling stay behind signaling and infrastructure decisions. No V4 activation.
