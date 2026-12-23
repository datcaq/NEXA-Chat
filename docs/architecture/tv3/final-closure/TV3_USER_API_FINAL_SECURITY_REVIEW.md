# TV1 · User API security review

TV3 source 884ac9b00bff99b6b944dd4fd6dbaffca8e32b63, published at 0ceb674fc8f1bff599b396492c966349858baf9f. Reviewed against TV1 47e44f9772de306573f82918c616ce7b1226d0f6 and TV2 8b2a9b3e7e60122d6a253d8577185b92379b6500. Android acceptance is OWNER_REVIEW_PENDING. [TLS and device setup](TV3_STAGING_RUNTIME_HANDOFF.md).

All calls require a valid bearer and live session. GET takes no body and can be repeated. Server identity selects the account. Reject unknown PATCH fields, duplicate keys, trailing JSON and invalid versions. Actor substitution is unsupported. Invalid sessions return 401. Dependency failure returns 503. A typical 409 is `{"code":"PROFILE_VERSION_CONFLICT","message":"Request could not be completed","requestId":"R"}`.

## Profile and avatar

GET /api/v1/users/me returns the current profile. PATCH the same path with application/json `{"expectedVersion":2,"displayName":"An","bio":null}`. A 200 example is `{"id":"A","displayName":"An","bio":null,"avatarUrl":null,"profileComplete":false,"version":3}`. A stripped name takes 1–80 code points, bio up to 500. Omitted fields remain unchanged. Explicit null clears bio. Replaying the old version yields 409. Refetch and reconcile the draft. No implicit last-writer-wins or account-completion mutation.

POST /api/v1/users/me/avatar uses multipart fields version and file. 200 returns an updated profile with avatarUrl /api/v1/users/me/avatar and avatar metadata such as `{"id":"I","contentType":"image/png","width":48,"height":48,"revision":4,"updatedAt":"2026-12-15T03:34:25Z"}`. Version conflicts follow the same rule. MIME, signature, decoded format, static PNG chunks and size are checked. Image limit 2 MiB and 4096 pixels on either axis. 413 PAYLOAD_TOO_LARGE, 415 UNSUPPORTED_MEDIA_TYPE or 422 INVALID_IMAGE. Re-encoding strips source metadata. TV1 must rotate pixels before upload if EXIF orientation matters. One private bytea row per user, atomically replaced with the profile version. Failure rolls back both. GET /api/v1/users/me/avatar returns owner bytes only or 404 when absent. Never cache across accounts.

## Block and privacy

GET /api/v1/users/me/blocks/{peer} returns `{"blocked":true}` for the caller's direction only. PUT and DELETE with no body or query return 204, idempotent for the same state. Self and malformed targets return 400. First PUT requires a known pair or allowed discovery. Concealed strangers get 404 NOT_FOUND. Pair lock precedes the session fence. A block in either direction denies DIRECT access, queued disclosure and further media authorization. Unblock cannot resurrect an old grant. GROUP has independent policy. The [revocation contract](TV3_H06_REVOCATION_CONTRACT.md) explains observation limits.

GET /api/v1/users/me/privacy returns e.g. `{"discoverable":false,"version":0}`. PATCH with `{"expectedVersion":0,"discoverable":true}` yields `{"discoverable":true,"version":1}` on 200. Stale retry gives 409 PRIVACY_VERSION_CONFLICT. Default is false. Search authorization must use current server facts. Cached discovery and profile metadata confer no privilege. Regression includes simultaneous privacy updates, search against opt-out, profile races, avatar rollback, directional blocking, queued delivery, MEDIA, logout and group directory concealment. [Tests](TV3_FINAL_TEST_MATRIX.md).
