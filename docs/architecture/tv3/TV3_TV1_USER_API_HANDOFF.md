# TV1 Android handoff

Backend source `884ac9b00bff99b6b944dd4fd6dbaffca8e32b63`. Integration branch `integration/tv3-user-api-p0-completion`. Android compatibility **NOT VERIFIED**. The proposal at [7f8cd1a](https://github.com/datcaq/NEXA-Chat/blob/7f8cd1a7ddd6712fd1b35f95dbd014d4f431a763/docs/TV1-user-api-review.md) remains subject to review.

| Android operation | Wire behavior |
|---|---|
| Load own account | GET /api/v1/users/me. Retain version as a 64-bit integer. Scope cached state to active account and session. |
| Edit | PATCH /api/v1/users/me with `{"expectedVersion":0,"bio":null}`. The current task specifies expectedVersion in JSON, replacing the draft field version. Apply the returned profile directly. |
| Upload | POST /api/v1/users/me/avatar with multipart text version and binary file. JPEG/PNG up to 2 MiB and 4096 per dimension. Re-read on 409. |
| Load avatar | Authenticated GET /api/v1/users/me/avatar. The relative path is owner-only. Never supply a bearer to an external image host. Use avatar.id and avatar.revision to invalidate old display state. |
| Block | GET /api/v1/users/me/blocks/{peer} returns only outgoing blocked. PUT and DELETE have no body and return 204. Hidden strangers without a pair get concealed PUT denial. |
| Discoverability | GET /api/v1/users/me/privacy defaults to false/0. PATCH with `{"expectedVersion":0,"discoverable":true}`. Privacy has a separate version. Refresh search after mutation. |

See [profile validation, response and errors](TV3_PROFILE_API_CONTRACT.md), [avatar DTO and storage](TV3_AVATAR_STORAGE_CONTRACT.md), [block and privacy](TV3_BLOCK_PRIVACY_API_CONTRACT.md), [candidate migrations](TV3_P0_USER_API_REPORT.md) and [test mapping](TV3_P0_USER_API_TEST_MATRIX.md).

TV1 should confirm the JSON field name, hidden group-only peer policy, image rotation and strict PNG subset, profileComplete ownership and stale-write UX. App language remains local. No Android source or trusted device origin was changed.
