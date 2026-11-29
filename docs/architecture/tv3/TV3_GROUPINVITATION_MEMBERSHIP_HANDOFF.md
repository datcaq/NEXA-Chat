# GroupInvitation và membership period — handoff

TV3 domain, TV1 eligibility/principal, TV2 sequence/wire/publication · 29/11/2026 · **COMPLETE để review**. Source `2e804c033631049683cffd1d7500bb7406658bfa`, policy `89dbc824c76618d278398a96dd4777dcf8ee3f3b`, TV2 `c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0`. Acceptance của handoff là state transitions và races có kết quả mong đợi/gate rõ. Toàn bộ future integrated lifecycle runtime NOT RUN.

| Transition | Existing và policy | Invariant cần kiểm |
| --- | --- | --- |
| Create → PENDING | Current OWNER create. Separate resource. No auto TTL phase này | Pending recipient chỉ thấy lời mời hợp lệ của mình, zero membership grant |
| PENDING → ACCEPTED | Existing inviter ACTIVE và insert MEMBER. Policy yêu cầu inviter vẫn ACTIVE OWNER, current invitee/account/block eligibility | Consume cùng transaction với stable member, fresh period, committed floor và durable facts. Commit trước publish. Rollback cả cụm |
| PENDING → REJECTED | Invitee hợp lệ được reject | Không tạo member/period. Duplicate/loser nhận processed409 |
| PENDING → CANCELLED | Enum hiện có. Policy current ACTIVE OWNER quản lý cancel. Route OPEN | Cancel thắng thì accept deny. Accept thắng thì cancel không thành remove |
| PENDING → EXPIRED | DEFER. No automatic expiry, chưa chọn enum hoặc transition mới | Không thêm TTL semantics hoặc expire-based reissue trong phase này |
| Processed → reissue | Fresh ID sau rejection/cancel khi được phép. Existing ACTIVE member giữ409 | Không recycle identity. Missing-row revoke, stale invitation hoặc inviter mất OWNER cần authoritative fence |
| LEFT/REMOVED → ACTIVE | Current code từ chối existing rows. Approved policy rejoin qua new invite và period mới | Stable M, fresh P2, không carry P1 grant/receipt/cache/token. Accept/remove cả hai thứ tự. Removal thắng invalidate stale invite |
| Account revoke trước accept | TV1 authority và shared protocol OPEN | Deny admission sau revoke. Nếu accept đã commit thì projection/fanout phải đi qua current authorisation |

J là committed message watermark tại join. L là committed watermark tại leave/remove. Floor J+1 inclusive, close L inclusive chỉ để audit. Với J41/S41/H900 giữ floor42 và kết quả rỗng. H là event snapshot. Rollback hoặc reserved sequence không xác lập J. Previous-period receipt/cursor không chuyển sang period mới.

Duplicate accept cùng invitation chỉ một terminal commit. Lỗi response sau dispatch giữ unknown commit. Existing `409 INVITATION_PROCESSED` không tự xác minh outcome trước đó. C4 cần exact current-authorized reconciliation. C5 **DEFER**. Ordered locks, transactional outbox và các lựa chọn thay thế vẫn là candidate. Acceptance sau joint sign-off gồm accept/accept, accept/reject, accept/cancel, accept/remove, demotion, revoke, loss và rollback, với committed rows/facts và final disclosure assertions. [Existing respond](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/backend/src/main/java/com/nexa/chat/backend/groups/GroupService.java#L182-L208) · [Policy](https://github.com/datcaq/NEXA-Chat/blob/89dbc824c76618d278398a96dd4777dcf8ee3f3b/docs/architecture/tv3/TV3_OWNER_DECISION_RECORD_01E3.md) · [TV2 acceptance](https://github.com/datcaq/NEXA-Chat/blob/c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0/docs/architecture/tv2/day1/MESSAGING_CONTRACT_V1_ACCEPTANCE_MATRIX.md).
