# TV1 → TV3 và TV2 — đề xuất duy nhất cho D08/D09

**PENDING OWNER APPROVAL.** Căn cứ MASTER SPEC AUTH-03, BLOCK-01, CONTACT-01, tài liệu 02, D08/D09 và đề xuất TV3_PHASE2_OWNER_DECISIONS.md tại 4ea3d58. Baseline thực thi vẫn là 72bc641. TV1 đề xuất sở hữu controller, service tài khoản và Android. TV3 duyệt persistence, storage và C5. TV2 xác nhận thu hồi quyền DIRECT, subscription, GROUP và MEDIA. Chưa cấp quyền triển khai hay migration.

| Đề xuất | Yêu cầu |
|---|---|
| PATCH /api/v1/users/me | JSON version bắt buộc và ít nhất một trường displayName hoặc bio. Tên trim, 1–80 Unicode code points, bio tối đa 500, null xóa bio. Bỏ qua trường vắng. Từ chối trường lạ, ID, số điện thoại. Giữ ngôn ngữ cục bộ cho đến khi duyệt đồng bộ. So sánh version khi ghi theo principal, tăng một lần, trả DTO GET mới. |
| POST /api/v1/users/me/avatar | Multipart version và một file JPEG/PNG tối đa 2 MiB, mỗi chiều tối đa 4096 px. Xác minh định dạng và decode, chuẩn hóa hướng, bỏ metadata, staging ID ngẫu nhiên. So version trước khi gắn, trả avatarUrl và version. GET cùng đường dẫn chỉ cho chủ tài khoản theo đề xuất. Không công khai blob. Xóa staging lỗi, dọn ảnh thay thế sau commit. |
| GET, PUT, DELETE /api/v1/users/me/blocks/{peer} | GET chỉ trả blocked của chiều mình. PUT/DELETE không body, 204 idempotent. Chặn self, lấy actor từ Auth. Tái sử dụng PostgresRelationshipWriter.block/unblock với account/pair fence, giữ chiều ngược, không hồi sinh grant hay xóa lịch sử. Giữ Auth session, đánh giá lại DIRECT, tìm kiếm và lời mời theo policy hiện hành. Không tự đặt ngoại lệ GROUP. |
| GET/PATCH /api/v1/users/me/privacy | DTO discoverable boolean và version. Mặc định false khi chưa có bản ghi. So version để tránh ghi đè. Search luôn kiểm tra DISCOVER, không tạo ngoại lệ tìm số cho bạn bè. Không tự xóa tình bạn. |

Mọi request cần verified principal và session còn hiệu lực, no-store, lỗi code/message/requestId. Đề xuất 400 INVALID_REQUEST, 401 UNAUTHENTICATED, 404 che giấu peer, 409 PROFILE_VERSION_CONFLICT hoặc PRIVACY_VERSION_CONFLICT, 413 ảnh quá lớn, 429 giới hạn, 503 khi thiếu authority. Không suy ra quyền từ cache. TV3 kiểm tra lại profile_version, user_blocks và user_discovery_settings. Chỉ đề xuất bổ sung version privacy và metadata blob nếu thiếu qua migration riêng được TV3 duyệt. Không sửa V1.

Nghiệm thu PostgreSQL/HTTP: principal A không sửa B, hai PATCH cùng version chỉ một thành công, ảnh giả/oversize/rollback, reload sau thay ảnh, block đồng thời SEND và invite, unblock hai chiều, retry, revoke, R08, tìm kiếm trước/sau opt-in và authority unavailable. TV2/TV3 cần xác nhận thay đổi ACL khi đang mở socket và quyền đọc avatar của bạn bè trước khi mở public projection.
