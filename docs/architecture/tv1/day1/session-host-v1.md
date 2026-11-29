# TV1 Navigation / Session / Host V1

**PROPOSED host contract.** Public Session V2 giữ nguyên. Căn cứ MASTER AUTH-02/PREF-01, [Composition Root #16](https://github.com/datcaq/NEXA-Chat/blob/c48f75eacf3b9f428c1f683e4a612d7ec9638d63/docs/architecture/tv1/composition-root-integration.md), [Coordinator #13](https://github.com/datcaq/NEXA-Chat/pull/13) và [Shell Admission #21](https://github.com/datcaq/NEXA-Chat/pull/21).

```mermaid
flowchart LR
 S[Splash] --> R[Restore và đọc snapshot mới nhất]
 R -->|CHECKING| P[Chờ xác minh]
 R -->|SIGNED_OUT hoặc bị từ chối| A[Auth]
 R -->|UNAVAILABLE| F[Retry, giữ vùng bảo vệ đóng]
 R -->|AUTHENTICATED và đúng UUID/epoch| H[Home]
 H --> M[Messages]
 H --> C[Contacts]
 H --> G[Groups]
 H --> U[Profile]
 H -->|Logout hoặc đổi account| R
```

| Tình huống | Admission / lifecycle | Bằng chứng |
| --- | --- | --- |
| Không có phiên | Auth; không mount Home | #21 fixture và smoke launcher candidate |
| Restore pending | Màn hình chờ; không mount Home từ cache | #21 fixture |
| Phiên hợp lệ | Mount khi snapshot mới nhất khớp UUID/epoch và scope chuẩn bị thành công | #21 marker fixture; runtime NOT RUN |
| Invalid/expired | Auth sau definitive reject; thời gian không xác minh giữ fail-closed | #21 simulated reject; JWT expiry NOT RUN |
| Logout | Invalidate epoch ngay trước khi trả; retire view/callback/credential | #21 fixture; server revoke NOT RUN |
| A → B | Detach scope A, xóa dữ liệu hiển thị cũ, chỉ mount đúng B | #21 fixture; production storage/transport NOT RUN |
| Callback muộn | Reread latest snapshot tại dispatch/apply/render; không mở lại scope cũ | #21 kiểm từng queued callback; REST/WSS NOT RUN |
| Activity recreation | Tái gắn view theo snapshot; không lưu hoặc tạo phiên từ UI | #21 fixture; process restore thật NOT RUN |
| Không xác minh được | Retry và đóng protected UI; suspend nếu epoch còn phù hợp | #21 fixture |

- **TV1** sở hữu Shell/window, tab và Back cấp host, session/credential runtime. **TV2** sở hữu Messaging runtime/router và navigation nội bộ. **TV3** sở hữu Groups lifecycle và caller. Một shared conversation entry đang chờ exact signature, factory và status. Adapter kiểm account UUID/epoch trước công việc và trước khi áp dụng callback, backend kiểm principal/current ACL độc lập.
- TV1 áp system bars/cutout/IME theo một owner ở host hoặc quy định rõ phần insets chuyển cho module; kiểm không double padding khi IME, gesture/ba nút, rotation và unmount. #15 chỉ test host. `FLAG_SECURE` đề xuất host tổng hợp nhiều yêu cầu. Test Host bật trước Auth, Auth bật trước Host, release/unmount đúng thứ tự và recreation. #18 kiểm trường hợp Host bật trước; arbitration chung pending.
- Logical invalidation đóng quyền ngay; yêu cầu cancel tách khỏi terminal HTTP/WS thực tế. Giữ accounting cho retiring scopes, chỉ giải phóng khi terminal hoặc chứng minh chưa enqueue. Kiểm sid/exp/principal tại REST, WSS pre/post-ready và subscribe, dispatch/replay theo account. Token trong URL bị loại. Shared wire, runtime và physical transport acceptance còn pending.

[Handoff](README.md) · [Auth/User/Friend](auth-user-friend-v1.md)
