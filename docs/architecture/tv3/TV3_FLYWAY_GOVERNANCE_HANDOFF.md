# Flyway governance handoff — D08/C6

TV3 administrative coordinator · 29/11/2026 · source `2e804c033631049683cffd1d7500bb7406658bfa`, policy `89dbc824c76618d278398a96dd4777dcf8ee3f3b`. **COMPLETE để review, shared lineage UNKNOWN, deploy BLOCKED**. Acceptance của handoff là preserve V1, externalize custody và phân biệt source evidence với installed target.

- One canonical migration history và one version registry. TV1 sở hữu Auth/User/Friend/Security, TV2 Conversation/Message/Sequence, TV3 Foundation/Groups/Membership. Affected owners ký đúng revision trước schema/version action. Custodian riêng cấp environment authority và cung cấp evidence. Không có reservation hoặc allocated version trong hồ sơ này. [Historical ADR proposal](https://github.com/datcaq/NEXA-Chat/blob/89dbc824c76618d278398a96dd4777dcf8ee3f3b/docs/architecture/tv3/ADR-D08-SHARED-FLYWAY-REGISTRY.md).
- V1 path `backend/src/main/resources/db/migration/V1__shared_conversations_and_group_invitations.sql`. Raw blob `03e3057ee5c6bbaaf0696ed271767991c205eb8c`, 2297 bytes, SHA-256 `BDE9DCD689CBC86D4966A6C0E1327950AE89D67440E6986C0B054BAB19018E60`. Git raw bytes là source identity. Installed Flyway checksum là trường riêng do custodian chứng minh. [Migration source](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/backend/src/main/resources/db/migration/V1__shared_conversations_and_group_invitations.sql).
- Boot-managed Flyway core + PostgreSQL module, default location và canonical history naming. WP-001 Surefire classpath xác nhận Flyway 11.7.2, isolated PostgreSQL 16.16 và apply V1. Source initializer chưa xác minh installed history ở local persistent DB, shared dev hay production. [WP-001 evidence](TV3_DAY2_READINESS.md#wp-001-execution-record) · [Historical test evidence](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/docs/group-01/PHASE2A_LIFECYCLE_REPORT.md#L259).

| Gate | Required closure |
| --- | --- |
| Governance | Exact affected-owner adoption, canonical inventory/ordering, serialized reservation policy, approved file/change scope |
| Lineage | Named authorized custodian, sanitized environment/tool versions/config/history location, installed rank/version/script/checksum/success và drift mapping |
| Readiness | Fresh installation, representative populated upgrade, restart/failure and restore exercise on authorized isolated environment. Record commands/exits/actual rows. Future runtime NOT RUN |
| Deployment | Separate authorization, backup + restore readiness, exact approved migrations, verification/rollback/forward plan. BLOCKED |
