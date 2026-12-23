# Tài liệu NEXA Chat

[Trang chính](../README.md) · [Kế hoạch 14 ngày](PROJECT_14_DAY_CHECKLIST.md) · [PR tích hợp](https://github.com/datcaq/NEXA-Chat/pull/45)

Khi đối chiếu một kết quả, hãy kiểm tra commit, cấu hình và thiết bị ghi trong chính tài liệu đó. Các bản đề xuất và kết quả cũ không xác nhận tính năng đã được bật trong bản hiện tại.

| Chủ đề | Đọc trước | Đối chiếu |
|---|---|---|
| Kiến trúc | [Thiết kế TV3](architecture/tv3/) | [Runtime](architecture/tv3/final-runtime/) |
| API và hợp đồng | [OpenAPI](architecture/tv3/final-runtime/openapi.json) · [Sự kiện](architecture/tv3/final-runtime/events.schema.json) | [Hợp đồng Premium trước V4](contracts/TV2-PREMIUM-PUBLIC-CONTRACT-FREEZE.md) |
| Xác thực và hồ sơ | [User API](TV1-user-api-review.md) | [Avatar](architecture/tv3/TV3_AVATAR_STORAGE_CONTRACT.md) · [Block và Privacy](architecture/tv3/TV3_BLOCK_PRIVACY_API_CONTRACT.md) |
| Nhắn tin | [Quy ước WebSocket](TV2-D7-WEBSOCKET-WIRE-R1.md) · [Tin nhắn chờ](TV1-V4-MESSAGE-REQUESTS-POLICY.md) | [Bàn giao Message Requests](handoffs/tv2/TV2-P2-MESSAGE-REQUESTS.md) · [DIRECT 404](contracts/TV2-TV3-V4-DIRECT-404.md) |
| Nhóm | [Vòng đời GROUP](handoffs/tv2/TV2-V4-GROUP-LIFECYCLE.md) | [Quyền thành viên](architecture/tv3/TV3_GROUP_AUTHORITY_FINAL_CONTRACT.md) |
| Đa phương tiện | [Media backend](architecture/tv3/TV3_MEDIA_BACKEND_HANDOFF.md) | [Gắn tệp vào tin nhắn](architecture/tv3/TV3_MEDIA_ATTACHMENT_SETTLEMENT_FINAL.md) |
| Cuộc gọi | [Đề xuất hợp đồng](contracts/TV2-TV3-V4-CALLING-CONTRACT.md) | [Android Calling](handoffs/tv2/TV2-V4-CALLING-HANDOFF.md) |
| Kiểm thử nghiệm thu | [Android theo phiên bản](acceptance/tv2/) | [PostgreSQL](tv3-full-p0/TV3_POSTGRESQL_TEST_MATRIX.md) · [Thiết bị B](TV1-DAY7-DEVICE-B.md) |
| Bằng chứng | [G14 Android](evidence/tv2/TV2-G14-ANDROID-EVIDENCE.txt) | [TV3 và nhật ký gốc](tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md) |
| Mốc lịch sử | [GROUP-01](group-01/historical-overview.md) · [Ảnh Espresso](group-01/verification.md) | [P0](TV1-P0-execution-20261214.md) · [TV3 Full P0](tv3-full-p0/) |

## Bàn giao theo thành viên

- **TV1** — [Giao diện](TV1-premium-ui.md), [đề xuất tích hợp](TV1-premium-v3-messaging-contract-request.md), [nghiệm thu điện thoại](handoffs/tv1/TV1-PHYSICAL-HANDOFF.md).
- **TV2** — [Bàn giao Android](handoffs/tv2/TV2-FINAL-DELIVERY.md), [Package 2](handoffs/tv2/TV2-PACKAGE2-ANDROID.md), [giới hạn public](handoffs/tv2/TV2-V4-PUBLIC-READINESS.md), [tất cả handoff](handoffs/tv2/).
- **TV3** — [Tài liệu máy chủ](architecture/tv3/), [nghiệm thu P0](architecture/tv3/TV3_FINAL_P0_ACCEPTANCE_REPORT.md), [bàn giao kiểm thử](tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md).
