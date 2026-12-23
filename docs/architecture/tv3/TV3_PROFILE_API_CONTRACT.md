# Profile API

Source `884ac9b00bff99b6b944dd4fd6dbaffca8e32b63`. Opt-in candidate. Requests use a bearer access token. The account is always the verified subject. GET uses the existing Auth service. PATCH and the owner subresources use the resource server, verified JWT projection and a current account/session lock inside the shared PostgreSQL transaction. Responses use no-store.

| Method and route | Input | Result |
|---|---|---|
| GET /api/v1/users/me | No body | 200 own profile |
| PATCH /api/v1/users/me | application/json up to 16384 bytes | 200 new profile, 409 PROFILE_VERSION_CONFLICT on stale version |

Example edit

```json
{"expectedVersion":0,"displayName":"An","bio":null}
```

Example response without avatar

```json
{"id":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","displayName":"An","bio":null,"avatarUrl":null,"profileComplete":false,"version":1}
```

Use a non-negative JSON integer for expectedVersion. A PATCH must include displayName or bio. Aliases, repeated keys, unknown fields, IDs, phone numbers, trailing JSON and non-string edits are invalid. Display name uses Java strip, 1–80 Unicode code points, no control characters. Bio accepts 0–500 Unicode code points. Empty string stays empty, null clears bio, omission preserves the column. Neither field accepts NUL or unpaired surrogate code points. profileComplete remains the Auth-owned value. Language is local.

The update uses user_id, enabled and profile_version in a single conditional UPDATE. Every successful edit increments once even for an equal value. Refresh GET after conflicts or uncertain network outcomes. Do not replay a mutation with a new version without checking the current state. GET is safe to retry. Avatar replacement shares this version.

## Errors across the new owner routes

The JSON error shape is `{"code":"INVALID_REQUEST","message":"Request could not be completed","requestId":"<uuid>"}`. Messages can vary. Handle codes and HTTP statuses. The original GET retains Auth error handling.

| Status | Meaning |
|---|---|
| 400 INVALID_REQUEST | Invalid field, missing version, malformed ID or forbidden body |
| 401 UNAUTHENTICATED | Invalid, expired or revoked credentials |
| 404 NOT_FOUND | Concealed peer or missing own avatar |
| 409 PROFILE_VERSION_CONFLICT / PRIVACY_VERSION_CONFLICT | Fetch and reconcile |
| 413 PAYLOAD_TOO_LARGE | JSON or avatar limit |
| 415 UNSUPPORTED_MEDIA_TYPE | Unsupported Content-Type |
| 422 INVALID_IMAGE | Invalid content, dimensions or mismatched type |
| 429 RATE_LIMITED | Decoder busy, back off |
| 503 AUTHORITY_UNAVAILABLE | Authority or persistence failure, fail closed |

Multipart container rejection can precede the controller. Deployment must verify proxy/servlet error mapping for bodies beyond container limits. No public avatar projection. See [avatar](TV3_AVATAR_STORAGE_CONTRACT.md) and [block and privacy](TV3_BLOCK_PRIVACY_API_CONTRACT.md).
