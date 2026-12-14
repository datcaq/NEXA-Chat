# Profile PATCH for TV1

Backend source 884ac9b00bff99b6b944dd4fd6dbaffca8e32b63, published 0ceb674fc8f1bff599b396492c966349858baf9f with identical backend. READY FOR OWNER REVIEW. TV1 23eedc381fc333503ade20f03c2252c8da722fb2 parses a numeric version and skips unknown fields, so additional avatar metadata is ignored until bound. No Android execution claimed.

| Owner | Files and dependency |
|---|---|
| TV1 | Android feature/auth/session/ForegroundAuthSession.java, feature/profile/ProfileFragment.java, ProfileViewModel.java, AvatarPreview.java and their tests. Use current authenticated transport and clear state on session change. |
| TV3 | auth/UserApi.java, PostgresAuthStore.java, AuthRestController.java, AvatarImage.java and user-api-candidate V3/V4. |
| TV2 | GROUP resolver, subscription and media client acceptance. No change to Android in this branch. |

PATCH /api/v1/users/me with bearer and JSON `{"expectedVersion":2,"displayName":"An","bio":null}` clears bio. Omission preserves the column. Name is stripped, 1–80 code points. Bio allows 0–500 code points. At least one edit, exact keys, no identity, local language only.

200 example `{"id":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","displayName":"An","bio":null,"avatarUrl":null,"profileComplete":false,"version":3}`. profileComplete is stored by Auth, initially false. Neither mutation recalculates it. The account and session fence, owner/version conditional update, increment and DTO read share one transaction. Concurrent equal versions yield one success and one 409. On `{"code":"PROFILE_VERSION_CONFLICT","message":"Request could not be completed","requestId":"<uuid>"}` reload GET and reconcile. [Error table](TV3_PROFILE_API_CONTRACT.md).

POST /api/v1/users/me/avatar with multipart version and file. JPEG/PNG 2 MiB, 4096 per dimension, owner GET only. V3 private bytea UPSERT and version update roll back together. Re-encoding strips EXIF. Rotate on Android before encoding because the backend does not rotate. [Image rules](TV3_AVATAR_STORAGE_CONTRACT.md). No new migration for PATCH. Enable candidate with existing prerequisites in [runbook](TV3_P0_USER_API_REPORT.md).

PostgreSQL 16.16 at identical source, focused 13/13 including userProfilePatch, userProfileRace and userProfileAvatar, full verify 347/347, both exit 0. [Original matrix](TV3_P0_USER_API_TEST_MATRIX.md) and [checksums](TV3_USER_API_EVIDENCE.sha256). JAR f52a46dc7efc9f580cf1945e952d7265d00eceedd65ff06a3836dfd6f66811ed.
