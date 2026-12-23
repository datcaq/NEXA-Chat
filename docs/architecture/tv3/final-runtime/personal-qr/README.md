# Personal QR for Android Combined

At Android 0ed103021615fe7b1acaba623f8018d07edd184a, DirectConversationListView.connect still passes null to QrInvitationAdapter. MainActivity has no call to HomeFragment.bindIdentityIssuer. No Android files were changed.

Use the authenticated HTTPS origin and current account/session scope. On the isolated serving-candidate with premium serving, discovery, contacts and receipts enabled, set NEXA_PACKAGE2_ISOLATED=true, NEXA_PACKAGE2_QR_ENABLED=true and NEXA_PACKAGE2_QR_TTL_SECONDS=300 on both replicas. Keep production off.

1. GET /api/v1/capabilities with the current bearer. Require literal true at capabilities["personal-qr.v1"]. This single contract covers identity and availability of the explicit contacts invitation transport. Use it for identityEnabled and invitationsEnabled within the matching live scope. It grants no permission on an individual peer. Missing, stale or failed discovery disables both. Group invitations are independent.
2. Bind Package2Ports.Identity via HomeFragment.bindIdentityIssuer(issuer, scope). POST /api/v1/identity-codes with no body issues or rotates. Pass only opaque as char[] to Display.show with expiresAt in Unix milliseconds. DELETE the same resource for explicit revocation (204). Clear local data on scope change, expiry or revocation. Never log, persist or embed a credential.
3. Supply QrInvitationAdapter.Verifier in DirectConversationListView.connect. POST /api/v1/identity-codes/verify with the scan body in vectors.json. Construct Identity(peer, expiresAt) from the verified UUID. POST /api/v1/identity-codes/preview with the same scan for the authorized contacts name. Require matching peer and expiry and a current scope on completion. Both calls apply DISCOVER, block, account and issuing-session checks. Scans are reusable until invalidated. A denied or expired scan yields 404. Discard pending state on denial or 401.
4. Only after explicit user confirmation, send POST /api/v1/contacts/friend-requests with recipientId from Invitation.verified.peer and operationId from Invitation.operation. Reuse that operation for retries. The existing endpoint checks current session and relationship authority independently. PENDING still requires the recipient to accept. Handle conflict (409) and authority failure (503) without assuming friendship.

## Reproduce

From the repository root run python docs/architecture/tv3/final-runtime/runtime/personal_qr.py <private-stack-directory> once on a fresh disposable start.ps1 -Serving -Premium -Package2 stack. The executable rotates and expires test codes, restarts both backends, rejects a test request, blocks B from C and retires sessions. Use a dedicated stack.

Targeted evidence in probe.txt comes from the Java 21 IdentityCodeTest package build on 7326ceb5669f8040b45763720d8e91f193e54e45 with this backend delta. Loopback ports 40443–40445 and subnet 10.239.231 were assigned to the private launcher copy. The three mounts had the same SHA-256. Vectors are synthetic and expired. Physical binding remains pending.
