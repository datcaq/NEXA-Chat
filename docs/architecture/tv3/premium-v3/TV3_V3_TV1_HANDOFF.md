# TV1 review • Premium V3

Do not switch the Android app to /inbox. Keep the existing DIRECT list (GET /api/v1/conversations?type=DIRECT), separate GROUP UI and exact phone lookup. Existing profile avatar access is owner-only. Do not render another user's avatar from /users/me/avatar. No V3 capabilities advertised.

Review [I1, I3 and R1](TV3_V3_CONTRACT_DECISIONS.md). Proposed immutable render scope is account + epoch + session + conversation + authority lineage + visibility revision. Invalidate before switching. A missing lastVisibleMessage means no authorized preview. Null unreadCount or readThrough means unknown. Do not infer zero or read from ACK. MEDIA should show an approved kind label only. Do not render a hidden title, stale excerpt or quote fallback. Keep controls disabled until owner decisions and server capability match.

The internal query returns conversation, type, lineage, visibility revision, visible timestamp and optional message ID, sequence, own flag and excerpt. Its internal DOM is not an Android DTO. Review [draft](TV3_V3_OPENAPI.yaml), [vectors](TV3_V3_VECTORS.json) and [security limits](TV3_V3_SECURITY_CONTRACT.md). No UI or live A/B signoff.
