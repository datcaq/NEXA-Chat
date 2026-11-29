# Groups permission matrix V1

TV3 · 29/11/2026 ICT · **COMPLETE để review**. Source `2e804c033631049683cffd1d7500bb7406658bfa`, policy `89dbc824c76618d278398a96dd4777dcf8ee3f3b`. Acceptance là every row có current authority, phạm vi rõ và yêu cầu evidence. Production verification NOT RUN. ROLE áp dụng sau current principal và resource authorization.

| Action | ACTIVE OWNER | ACTIVE ADMIN | ACTIVE MEMBER | Pending invitee / former |
| --- | --- | --- | --- | --- |
| Xem GROUP metadata và active members | Allow hiện có | Allow với tư cách ACTIVE member | Allow hiện có | Deny nếu không ACTIVE. Pending own invite không cấp access |
| Quản lý/list/create invites | Allow hiện có | Deny | Deny | Deny |
| Cancel pending invite | TV3 policy allow current ACTIVE OWNER, implementation OPEN | Deny | Deny | Deny |
| Accept/reject invitation của chính mình | Chỉ khi là invitee hợp lệ. Already ACTIVE conflict khi accept | Cùng điều kiện invitee | Cùng điều kiện invitee | Pending đúng invitee được respond. Former cần fresh eligible invite cho rejoin |
| View GROUP history | Latest authorized ACTIVE period sau G1 | Cùng period policy | Cùng period policy | Deny. Không có P1 inheritance |
| View receipt | Sender eligible per-message hoặc own receipt | Cùng policy | Cùng policy | Deny former disclosure. Pending không cấp quyền |
| Leave/remove/transfer owner/disband | OPEN chi tiết action, lifecycle và last owner | OPEN, chưa cấp quyền mới | OPEN, chưa cấp quyền mới | No self-rejoin. Fresh authorized invite mới có thể mở period mới |
| Access GROUP messaging/media/translation | Current ACL và eligible message, triển khai có gate | Cùng policy | Cùng policy | Deny hiện hành mặc định nếu inactive hoặc chỉ pending |

Actor ngoài resource scope nhận response theo concealment policy. Visible but unauthorized action và known processed invite cần status phù hợp theo approved error mapping. DIRECT, friendship, chat consent và block do TV1/TV2 chốt riêng. Acceptance sau này dùng matrix role/status/respond, inviter demotion, wrong actor, account switch và former/P2 ACL. [Groups service](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/backend/src/main/java/com/nexa/chat/backend/groups/GroupService.java) · [Owner decision](https://github.com/datcaq/NEXA-Chat/blob/89dbc824c76618d278398a96dd4777dcf8ee3f3b/docs/architecture/tv3/TV3_OWNER_DECISION_RECORD_01E3.md).
