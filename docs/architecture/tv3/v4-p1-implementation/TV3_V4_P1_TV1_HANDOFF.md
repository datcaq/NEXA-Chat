# TV1 · account UI

Discover session-management.v1 on authenticated startup. List active sessions by id, current, createdAt and state. No device labels or lastSeen. DELETE an owned id, refetch after 204 and clear credentials if the caller was selected. Foreign and unknown IDs return 404. Repeated retirement by another active session returns 204. No bulk revoke. The existing WSS revalidation loop closes idle sockets asynchronously.

Keep password-change.v1 hidden. Approve the [reauthentication proposal](TV3_PASSWORD_CHANGE_CONTRACT.md), current-device confirmation UX and archive badge rule. No Android acceptance claimed.
