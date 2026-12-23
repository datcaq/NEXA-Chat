# Package 2 approved product policy and technical direction

Source of approval is the TV1 policy and TV2 direction supplied with the final Package 2 implementation request. All rows are POLICY_APPROVED. Public activation requires separate executable evidence. No changes to Final APK.

| Scope | Approved decision | Remaining gates |
|---|---|---|
| A1/A2 | Seven days pending, 24 hours after rejection or expiry. Reverse 409. Explicit accept permits initiator OPEN only. Separate incoming unread. No friendship, messaging or calling grant. Deny on block or privacy retirement. | TV2 transport, current-scope tests and discovery |
| B1 | Registered verified number, single-use SMS proof at most 300 seconds, account and purpose binding, revoke all sessions and require login. | TV1 and TV3 provider, durable encrypted dispatch and abuse controls |
| B2 | Reauthenticate, prove new unique canonical phone, atomically update and invalidate every session, old QR and proof. Preserve identity. | Same provider gate |
| B3 | 30-day grace, prohibit OWNER deletion and pending owner promotion. Deny ordinary access. Specialized cancel with reauthentication only. Never restore retired grants. Retain message IDs and sequence. | Recovery, field-level erasure schedule and historical deleted-account projection |
| C1 | Fresh committed TEXT receives only four-field ACK with current valid session. Retirement denies access, replay and stale subscription. End calls on disband. | Actual call transport and media termination |
| C2 | Current OWNER with current period may cancel former OWNER invitations. 204 on valid retries, 409 processed, deny stale actors. | Android refetch |
| D1 | One opaque token per issuer for 300 seconds. Repeat scans require current discoverability and valid issuing session. Rotate or revoke. No implicit authority. | TV1 scanner |
| E1/E2 | DIRECT P2P with TLS TURN, GROUP SFU. One active call per user. Current participant and session authority. | TV2 transport and SFU authorization |
| E3 | Existing /realtime only. INVITE, ACCEPT, REJECT, CANCEL, JOIN, LEAVE, HANGUP, SDP and ICE. Bind operationId, callId, connectionGeneration, session and authority. Ring 30 seconds, replay at most 60 seconds, history metadata 90 days. Terminal calls stay terminal. | Exact event serialization, generation-bound dispatch, replay and retirement acceptance |
| E4 | Leases at most 90 seconds. Never persist media or signaling secrets. Client shutdown required for P2P. | Device and infrastructure acceptance |

No paid provider, public ingress, production enablement or destructive personal-data worker is authorized by these decisions.
