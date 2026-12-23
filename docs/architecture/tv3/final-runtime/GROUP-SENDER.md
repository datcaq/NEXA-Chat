# GROUP Inbox sender preview candidate

Keep NEXA_V4_GROUP_SENDER_ENABLED absent until TV1 and TV2 confirm compatibility. Android 0ed103021615fe7b1acaba623f8018d07edd184a PremiumInboxWire throws on every non-null sender. On both private serving-candidate premium replicas only, set NEXA_PACKAGE2_ISOLATED=true and NEXA_V4_GROUP_SENDER_ENABLED=true for testing. Verify authenticated GET /api/v1/capabilities includes group-inbox-sender.v1=true. The key is absent by default.

Apply group-sender-openapi.patch.json as RFC 6902 to serving-openapi.json for the candidate. The preview fragments in group-sender-vectors.json use synthetic values. GET /api/v1/inbox retains the required nullable lastVisibleMessage.senderDisplayName. Accept a string of 1–120 Unicode code points only on negotiated GROUP rows with own=false. Render the name as plain text before the existing kind-specific preview. Keep the local Bạn prefix for own messages and existing fallback for null. DIRECT always requires null.

The server reuses current directional DIRECT metadata disclosure and an active grant under pair and account locks. Shared membership alone is insufficient. The original sender period must still be active. A viewer must still be authorized for the exact message. No fallback to phone, bio or avatar. An unavailable name leaves the message and its retention unchanged.

On refetch replace cached names even if sequence is unchanged, including clearing the label on null. A changed name invalidates snapshotRevision. Restart pagination from the first page after invalidation. The server sends no new profile-specific push. Clear account data on session retirement.

Run serving_premium.py DIR --group-sender then group_sender.py DIR on a disposable serving premium package2 stack with group closure enabled. The latter restarts replica, mutates membership and preferences, blocks a fixture peer and logs out. Never target a device stack.
