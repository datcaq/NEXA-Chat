# Block and discoverability

Source `884ac9b00bff99b6b944dd4fd6dbaffca8e32b63`. Require a verified bearer and current session. Actor is never a client field. All paths below start with `/api/v1/users/me`. All replies are no-store. See [errors](TV3_PROFILE_API_CONTRACT.md).

| Method | Path | Body | Response |
|---|---|---|---|
| GET | /blocks/{peer} | none | 200 `{"blocked":false}` |
| PUT | /blocks/{peer} | none | 204 |
| DELETE | /blocks/{peer} | none | 204 |
| GET | /privacy | none | 200 `{"discoverable":false,"version":0}` |
| PATCH | /privacy | `{"expectedVersion":0,"discoverable":true}` | 200 `{"discoverable":true,"version":1}` |

Canonical lowercase UUID, no self, body or query on block requests. GET only reflects the caller's outgoing direction. PUT is idempotent. To prevent guessed UUID probes, a peer without an existing relationship pair must pass DISCOVER. Hidden strangers and unknown accounts both yield 404. This restriction needs owner confirmation for group-only peers. DELETE is idempotent including absent state. It clears only the owner's direction. The peer's block is never revealed. GET and DELETE can be retried. After ambiguous PUT read outgoing state. A block does not terminate Auth or change GROUP membership.

Candidate V4 adds non-negative bigint version and timestamptz updated_at to the unique per-user settings table. Existing rows retain explicit choices. Missing accounts receive false/0 during backfill. A new account without a row reads false/0, materialized on first edit. PATCH accepts exactly expectedVersion and boolean discoverable. A mismatch returns 409 PRIVACY_VERSION_CONFLICT and rolls back. Re-read before retry. No session, friendship, history or membership deletion.

Settings writes lock the owner session and eligibility row for update. DISCOVER reads lock eligibility for share and consult current settings. Contacts POST /api/v1/contacts/search and Groups POST /api/v1/groups/people/search take phoneE164 and never return it. The group picker additionally requires invitation eligibility. GET /api/v1/groups/people/friends filters before pagination and exposes items, page and hasNext without a total. Existing friendship listing and exact phone discovery have distinct policies. No new cache is introduced.

The shared block index is the existing unique (pair_id, actor_is_low). Pairs are canonical, unique and reference existing accounts. No second block table. See [delivery semantics](TV3_DIRECT_BLOCK_AUTHORIZATION.md).
