# Private avatar storage

Source `884ac9b00bff99b6b944dd4fd6dbaffca8e32b63`. Bearer authentication and the active owner session are required. Avatar and DIRECT attachment permissions are separate.

POST `/api/v1/users/me/avatar` expects multipart/form-data with exactly two parts. Use decimal text `version` from GET profile and one file part `file`. Neither the filename nor a URL selects storage. Send image/jpeg or image/png, up to 2,097,152 bytes and 1–4096 pixels per dimension. The service checks bounded stream length, signatures, final markers, decoder format, dimensions before pixel allocation and decoded dimensions. PNG requires valid chunk CRCs and excludes APNG, iCCP, iTXt and zTXt chunks. Decoder concurrency is one per JVM. Re-encoded bytes must also fit the limit. JPEG re-encoding may change quality. Metadata is stripped. No EXIF orientation transform is implemented. Normalize rotation on the client pending TV1 agreement.

POST returns 200 with the updated [profile](TV3_PROFILE_API_CONTRACT.md). The avatar fields then look like this fragment.

```json
{"avatarUrl":"/api/v1/users/me/avatar","version":3,"avatar":{"id":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","contentType":"image/png","width":128,"height":128,"revision":3,"updatedAt":"2026-12-14T10:00:00Z"}}
```

When absent, avatar is omitted and avatarUrl is null in candidate mode. Revision is the profile version at the last upload. GET `/api/v1/users/me/avatar` returns 200 with private image bytes and the stored content type or 404. Retry GET safely. Repeating a successful POST with the previous version returns 409. Other statuses follow the [error table](TV3_PROFILE_API_CONTRACT.md).

## Atomic storage

Candidate V3 creates nexa_auth_candidate.private_avatars. Its primary key is the account foreign key. A unique random UUID identifies the current image. Checks bound MIME, width, height, positive revision and bytea length. Server timestamp uses timestamptz. Conditional profile UPDATE and one-row UPSERT share the session transaction. A storage failure rolls back both. Replacing a row leaves no detached object to reap. PostgreSQL handles obsolete MVCC versions. No durable temporary file, filesystem path or external object lifecycle is involved. A new application context reads the same blob and metadata in the regression. A database volume, backup/restore policy and bounded servlet spool are deployment prerequisites.
