# Premium V3 · Bàn giao Messaging cho TV2 và TV3

**Đề xuất để review, chưa phải hợp đồng đã chốt.** Android gốc 48b56eb15e812f1d51f56f91447e48826b4f3c3f, TV2 7a714553a53f3a55f04e2781dd05f95466f4a379, TV3 300b831873e8e2fa1fcc731e8642a19b253f304b. Không có thay đổi server hay Flyway.

Nguồn đối chiếu trong workspace (chỉ số đoạn DOCX tính từ 0, gồm ô bảng)
- MASTER SPEC v2.0, SHA-256 ef66c0bd59289556d4482089689ab65cd199559918bf96f0e5156d5c20bf9dc4. Đoạn 148, 187, 352, 931–941 CHAT-04, 976–988 MEDIA-02, 1273 và 1312. Mô tả lastMessage, unreadCount, voice và tham chiếu chưa đồng nghĩa wire hiện hành hỗ trợ.
- Document 02, SHA-256 7a6fadff261f54caee94ea83037da6decf02be03d9fa9ff89754b836f9782f14. Đoạn 7 và 79. Cần thống nhất replyToId / replyToMessageId, body / text và attachmentId(s). Không tự chọn alias khi parse.

## Inventory và trạng thái

Android dưới app/src/main/java/com/nexa/chat, M = feature/messaging. Backend dưới backend/src/main/java/com/nexa/chat/backend. Tất cả luồng qua server đều LIVE UNVERIFIED. IMPLEMENTED ở đây chỉ xác nhận mã hiện có.

|Chức năng|Trạng thái|Source, wire, lưu trữ và bằng chứng cần đối chiếu|
|---|---|---|
|Inbox DIRECT|IMPLEMENTED cho tìm tên, lịch thời gian, sắp xếp bản chụp. PARTIAL cho realtime|MainActivity, M/realtime/DirectConversationListView, M/repository/ScopedDirectConversationRepository, ui/InboxFormat, InboxAvatar, InboxTime. Không có inbox ViewModel riêng. GET /api/v1/conversations?type=DIRECT, DirectRestContracts.Conversation và DirectRestOperations dùng visiblePeerTitle, visibleUpdatedAt với sàn createdAt. Không phải lúc đọc. direct_pairs. InboxFormatTest, PremiumLayoutTest, DirectConversationListRecreationTest.|
|Avatar và lọc|PARTIAL|Initials hoặc icon cho tên dự phòng, avatarUrl chưa được mapper cung cấp. Tìm cục bộ trên tiêu đề đang được phép thấy, không truy vấn Contacts. Không có paging GROUP đồng nhất hoặc cursor unread. Groups tách tab qua HomeFragment và GroupsIntegration, RemoteGroupRepository, GET /api/v1/groups. RemoteGroupRepositoryTest.|
|Preview, số chưa đọc, receipt|BACKEND REQUIRED|Không có lastMessage, readAt, unreadCount trong DTO trên. Không lấy BODY từ socket cũ hoặc gọi N lần HISTORY để suy ra. direct_text_messages và group_candidate_text_messages không thay cursor từng thành viên. Cần test từ hai thiết bị sau khi chốt.|
|DIRECT và GROUP chat|PARTIAL|M/realtime/DirectChatDialog, DirectChatViewModel, PendingDirectSend, feature/groupshost/GroupHostNavigator, GroupHostSession, GroupSendTracker, ui/MessageColumn. GET/POST /api/v1/conversations/{id}/messages và /api/v1/groups/{id}/messages, WSS /realtime. Có ngày, giờ, trạng thái gửi và draft. Chưa có tên người gửi nhóm hoặc presence đáng tin. PendingDirectSendTest, GroupSendTrackerTest, GroupComposerDeviceTest, GroupMembershipTest.|
|Nhấn giữ và sao chép|IMPLEMENTED ở UI cho text được cấp quyền|MessageColumn chỉ nhận raw text tách khỏi prefix, chỉ khi row còn gắn, guard còn hợp lệ, GROUP còn cùng period. Clipboard hệ thống đánh dấu sensitive. Không thể thu hồi bản người dùng đã chép. PremiumInteractionTest kiểm tra menu và invalidation, không ghi đè clipboard của chủ máy.|
|Chọn tệp DIRECT|IMPLEMENTED cho menu và picker. PARTIAL cho trải nghiệm đính kèm|M/media/LocalAttachmentPanel và LocalAttachmentReader, M/realtime/DirectMediaPanel, DirectMediaRest, MediaCandidateSend, DirectChatViewModel. POST /api/v1/conversations/{conversation}/attachments, download /api/v1/conversations/{conversation}/messages/{message}/attachments/{attachment}. media_candidate_uploads/chunks và V5 projection. Ảnh PNG/JPEG 8 MiB, PDF 16 MiB, MP4 32 MiB theo AttachmentMetadata. Picker gốc có thể chọn tệp khác, validation gốc vẫn áp dụng. LocalAttachmentTest, MediaTransferClientTest, DirectMediaRestTest, DirectMediaRetirementTest. Không có viewer mới, camera, tự mở file hoặc tự retry.|
|GROUP media|CONTRACT REQUIRED|GroupChatWire.Message giới hạn TEXT. GroupIntegration và GroupChatWireTest. Không dùng quyền tải DIRECT cho GROUP.|
|Reply, reaction|BACKEND REQUIRED|Không có tham chiếu hay tổng hợp reaction trong DirectRestContracts.TextMessage / GroupChatWire.Message. Không cập nhật ViewModel hoặc DB bằng trạng thái suy đoán.|
|Location, voice|CONTRACT REQUIRED|MessageType.VOICE là enum, AttachmentMetadata.Kind chưa chấp nhận audio. Không có LOCATION wire, không xin quyền cảm biến. Không có test quyền runtime cho các thao tác chưa triển khai.|
|Dịch, presence, typing|MISSING trên candidate đã kiểm tra|Không tìm thấy HTTP translation được duyệt ở backend này. Không gửi nội dung sang dịch vụ khác. Locale hệ thống là tính năng riêng.|

## TV2 · đề nghị xác nhận

Giữ nguyên SEND, ACK, LIVE, HISTORY, socket owner, epoch, sid và grant. Cấp cho TV1 projection bất biến theo account, conversation và authority hiện hành, có revision tăng, cờ khả năng và invalidation trước khi thay scope. TV1 hiển thị preview, filter và trạng thái sau khi nhận projection. Không lưu projection qua Bundle. Mã V3 chỉ thay phần trình bày trong DirectConversationListView, DirectChatDialog và LocalAttachmentPanel của module. Không đổi repository, DirectChatViewModel, GroupIntegration.page hoặc protocol.

- Summary đề xuất gồm conversationId, type, title, visibleUpdatedAt, revision, lastVisibleMessage? {id, sequence, senderDisplayName?, own, kind, excerpt?}, unreadCount?, readThrough?, membershipPeriod?, visibilityRevision. null hoặc thiếu không được hiểu là 0. Chỉ render nội dung đã lọc, prefix của mình và sender nhóm từ projection. Dữ liệu bị thu hồi phải xóa trước khi render tiếp.
- Đồng bộ bằng snapshot và sự kiện revision mới hơn. Dedup messageId và clientMessageId theo scope, không cộng unread khi nhận lại LIVE. ACK chỉ xác nhận persist. Delivered và seen cần event riêng. Reconnect, gap và process restart phải refetch trước khi hiển thị lại. Mất quyền thì bỏ dữ liệu, không tái dùng grant sau unblock hoặc rejoin.
- Chỉ đọc khi foreground, đúng conversation, nhìn thấy tin và server chấp nhận watermark. Đề nghị TV2 xác định policy partial visibility, đa thiết bị và giới hạn refresh khi scroll. Không tự đọc lúc push.

## TV3 · đề xuất wire và lưu trữ để duyệt

Các tên sau chỉ là đề xuất có version/capability riêng, không gửi tới server hiện tại. TV3 duyệt migration riêng, không sửa V1. Mọi thao tác dùng principal từ phiên đã kiểm chứng, kiểm tra live authority, bilateral block, ACL hiện hành, membership period, visible intervals và scope gốc khi replay. Conceal khi không được phép, fail closed khi không kiểm chứng được. Không phát event hoặc tiết lộ metadata qua subscriber đã nghỉ quyền.

|Slice|REST/WSS đề xuất|Giao dịch, HISTORY, replay, test|
|---|---|---|
|Summary và đọc|GET summaries theo cursor actor; PUT read-cursor {throughSequence, period?, visibilityRevision}; SUMMARY_CHANGED, READ_ADVANCED, DELIVERY_CONFIRMED|Khóa duy nhất actor + conversation + period. max(old, valid visible sequence), từ chối future/hidden. Đếm tin nhìn thấy của người khác thay vì trừ sequence thô. Snapshot nhất quán, không bỏ qua khoảng ẩn. Test duplicate, out-of-order, multi-device, ACL đổi, logout/rejoin, restart.|
|Reaction|PUT reaction của mình {messageId, emoji, operationId, expectedRevision}; DELETE tương ứng; REACTION_CHANGED|Đề xuất tối đa một mỗi actor/message, cần chốt vì spec nói upsert theo user/emoji. Allowlist ❤️ 😆 😮 😢 😡 👍. Unique key, dedup operationId, revision và tổng hợp trong HISTORY. Test đổi, bỏ, retry, stale revision, target hidden và reconnect.|
|Reply|Tham chiếu replyToMessageId? trong SEND mới sau negotiation. ACK, HISTORY, LIVE dùng cùng projection.|FK message trong cùng conversation, kiểm tra target ở gửi và mỗi lần đọc cho từng recipient. Không lưu bản sao quote trái quyền. Trả trạng thái unavailable khi mất quyền. Test sai conversation, revoked target, period cũ, retry đổi target và scroll ngoài trang.|
|Location|Kiểu LOCATION với latitude, longitude, độ chính xác tùy chọn. Chỉ sau preview và xác nhận.|Giá trị hữu hạn trong [-90,90] và [-180,180]. Lưu payload có ACL như tin, không ghi tọa độ vào log. Test từ chối quyền, hủy, invalid, HISTORY/LIVE, background không gửi.|
|Voice và GROUP MEDIA|Thống nhất VOICE/AUDIO, MIME, codec, max bytes, durationMs và đích upload trước khi thêm UI. Metadata đính kèm có grant/period.|Server sniff, checksum, expiry, settlement theo operation, download kiểm ACL lại. Test hủy, mic denied, revoke giữa tải, replay khác tệp, không cross-period, không thu âm nền.|
|Dịch|TV3 chốt dịch theo messageId và targetLocale, chính sách bên xử lý, retention và consent.|Không cho client gửi body thay thế. Kiểm tra quyền khi yêu cầu và trả kết quả. Test target inaccessible, provider unavailable và revoke giữa chừng.|

Chỉ bật từng khả năng sau owner review, giữ client cũ đọc đúng TEXT/attachment hiện hành. Thử A/B trên mạng được duyệt, so sánh lịch sử sau reconnect và DB sau restart. Không lấy ảnh fixture làm kết quả live.
