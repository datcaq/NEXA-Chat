# Translation API P1 — scoped design

TV3 feature owner, TV1 privacy/security, TV2 message/version and transport · 29/11/2026 · **PROPOSED design / DEFERRED implementation**. Pins `89dbc824c76618d278398a96dd4777dcf8ee3f3b` and `c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0`. Acceptance của scope là có thể review contract options và evidence trước activation. Provider và runtime NOT RUN.

| Surface | Proposed scope | Open/deferred condition |
| --- | --- | --- |
| API | Request translation của existing authorized message theo target language, trả derived result hoặc safe status. Có thể expose qua Messaging boundary đã chọn | HTTP path/method, sync-vs-async/job transport và client registration OPEN. Không tạo endpoint qua doc này |
| DTO | Candidate input message identity, expected source content version, normalized target language. Candidate result source identity/version/language + derived text/status | Exact names, error envelope, nullability, job ID và language normalization chờ owner review |
| Original | Translation chỉ sinh derived projection. Original message và frozen send identity giữ nguyên. Current source version/tombstone quyết định khả dụng | TV2 cung cấp exact projection/version boundary |
| Authority | Current actor/account/period, message visible và provider/consent trước dispatch. Recheck version/consent/ACL khi result và tại use/cache hit/render | Former/P1/removed/revoked/source hidden deny. Current final admission và privacy cần TV1/TV2 sign-off |
| Cache | Key message/version/language, partition theo account hoặc authorized scope. Recheck ACL độc lập với cache key. Edit/revoke/new period invalidate eligibility | Provider/config version, locality, capacity, eviction và cross-account strategy OPEN. Discard stale callbacks, avoid durable old result exposure |
| Retention/provider | Data minimization, redact logs, encrypt approved stores, deletion/invalidation on policy. Send tối thiểu authorized source | Provider, consent, locality, retention/TTL, deletion proof và cancellation residual OPEN. Provider dispatch đã xảy ra cần policy bên ngoài để xử lý |
| Rate limits | Bounded per-account and worker/conversation budgets, request coalescing only within same authorized scope, backpressure | Units, budget numbers, retry/timeout và fair scheduling OPEN |
| Errors | Candidate conceal hidden/missing, explicit stale version khi disclosable, unavailable/quota/invalid language mapping | Exact code/status/header và unknown provider outcome wire OPEN. Pipeline không dùng error để lộ message/receipt |
| P0/P1 | P1 opt-in surface, separate from send/read/replay, full P0 obligations retained | No P0 startup/send dependency hoặc activation trước scoped provider/privacy decisions |

Acceptance tương lai: immutable source and frozen metadata, cache hit reauth, D09 valid period, revoke/edit before dispatch and during result, account switch/delayed callback, stale cache version/language, provider outage/overload, privacy log review. Evidence phải gắn SHA và scoped provider contract. [TV3 proposal](https://github.com/datcaq/NEXA-Chat/blob/89dbc824c76618d278398a96dd4777dcf8ee3f3b/docs/architecture/tv3/TV3_FORMAL_OWNER_RESPONSE_FIX3.md) · [TV2 contract](https://github.com/datcaq/NEXA-Chat/blob/c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0/docs/architecture/tv2/day1/MESSAGING_CONTRACT_V1_SCOPED.md).
