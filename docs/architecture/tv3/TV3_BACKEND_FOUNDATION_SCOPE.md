# Backend Foundation — Day 1 scope

TV3 foundation coordinator, TV1 Auth/User/Friend/Security, TV2 Conversation/Message/Sequence · 29/11/2026 · **COMPLETE để review, shared integration BLOCKED**. Current tracked backend tại `2e804c033631049683cffd1d7500bb7406658bfa`. Main `8b730dccc171c6d55fd8ae127448ed2b6c5f23a4` chưa có backend tracked. Acceptance gồm reuse một application, chỉ rõ dependencies và giữ V1 integrity.

| Component | Source và status | Integration gate |
| --- | --- | --- |
| Spring Boot/Maven | `backend/pom.xml`, Boot 3.5.16, Maven single application `NexaBackend`, Java 21, Web/JPA/Validation/OAuth resource server | Giữ một bootstrap/application, tránh tạo service server thứ hai |
| DB configuration | PostgreSQL 16 local compose và Testcontainers, historical test server 16.16. Env datasource, Hibernate validate, open-in-view false | Một shared PostgreSQL, custodian/actual target versions/schema history UNKNOWN |
| Domain packages | `conversation` và `groups` entities/repos/services/controller. User UUID nền ở V1. Message/period/receipt persistence MISSING | TV1 identity, TV2 Message/sequence, TV3 Groups. Shared models chờ approved exact mapping/schema |
| Transaction boundary | Spring `@Transactional` cho create/invite/respond. Scoped pessimistic lock và write budget. Current accept atomic trước khi thêm period/floor | Production cross-module authority/facts/final disclosure protocol DEFER. Existing locks không chọn strategy chung |
| Security | `GroupConfiguration` stateless issuer/audience JWT resource server. Default fail closed, directory 503 khi thiếu adapter. Controller UUID sub | One shared security boundary, current TrustedPrincipal/sid và directory/eligibility TV1. Exact security config và production integration BLOCKED |
| Error handling | Local Groups JSON envelope/validation/status/rate controls | Common contract OPEN. D01 REST base compatible, exact endpoints/DTO/D03/D11 riêng |
| Test support | Service unit và Testcontainers PostgreSQL fixture. Historical 12 service +13 PostgreSQL theo pin | Test JWT/directory chỉ cover isolated behavior. Production DB/security/revoke runtime NOT RUN |

Dùng lại `backend` trên Groups source, one Flyway chain, shared schema approval theo [governance](TV3_FLYWAY_GOVERNANCE_HANDOFF.md). Khi chuyển sang shared target, nghiệm thu source ownership, build/start trên authorized lineage, negative ACL, race/rollback, no stale account disclosure và physical resource settlement theo accepted protocol. [Backend tree](https://github.com/datcaq/NEXA-Chat/tree/2e804c033631049683cffd1d7500bb7406658bfa/backend) · [TV1 handoff](https://github.com/datcaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/README.md).
