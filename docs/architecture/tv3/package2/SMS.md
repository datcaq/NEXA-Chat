# SMS cho khôi phục mật khẩu và đổi số +84

Kiểm tra tài liệu và giá ngày 22/12/2026 theo đồng hồ máy lab. Giá USD là giá công khai, chưa có báo giá theo tài khoản. Không đăng ký, mua dịch vụ, gửi SMS hay thử giao nhận thực tế.

**Demo giữ PrivateDispatch trong lab riêng.** Không coi việc xếp hàng là xác minh thành công. Giữ SMS thật và hai luồng công khai OFF. Nếu TV1 duyệt pilot thực tế, ưu tiên Twilio Verify vì có thể xác minh phía server mà vẫn giữ NEXA làm chủ tài khoản. Chỉ chọn sau khi nhà cung cấp xác nhận tuyến Verify, thương hiệu, mẫu và chi phí cho Việt Nam. Google phù hợp hơn nếu nhóm chủ động tích hợp thêm một hệ thống danh tính.

| Tiêu chí | Twilio Verify SMS | Google Identity Platform / Firebase Phone Auth |
|---|---|---|
| +84 và tuyến OTP | [Hướng dẫn Việt Nam](https://www.twilio.com/en-us/guidelines/vn/sms) xác nhận SMS di động +84, yêu cầu đăng ký trước Sender ID chữ số và mẫu, tên ứng dụng/thương hiệu trong nội dung. Cần xác nhận [sender cho Verify](https://help.twilio.com/articles/19753651809947-Alphanumeric-Sender-ID-for-Verify-and-Authy), quyền địa lý và tuyến trên tài khoản cụ thể. | [FAQ](https://firebase.google.com/docs/auth/faq-and-troubleshooting) liệt kê VN trong vùng giao nhận tốt, không bảo đảm mọi mạng. Chỉ cho phép VN qua SMS Region Policy. Chưa xác nhận tùy chọn sender riêng hoặc thủ tục brandname VN cho tuyến quản lý sẵn. |
| Giá | [Verify](https://www.twilio.com/en-us/verify/pricing) thu 0,05 USD mỗi xác minh thành công cộng phí kênh. [Trang SMS VN](https://www.twilio.com/en-us/sms/pricing/vn) không cung cấp đơn giá đọc được trong lần kiểm tra. Không lấy giá Mỹ thay thế. | [Bảng giá VN](https://cloud.google.com/identity-platform/pricing) 0,13 USD mỗi SMS, 10 SMS đầu ngày không tính phí. Kiểm tra thêm bậc MAU của dự án. |
| Thử nghiệm và hạn mức | [Trial](https://www.twilio.com/docs/usage/trials) giới hạn số đã xác minh, tối đa 5 số. Không mặc định trial gửi được tới VN. [Kiểm tra trạng thái](https://www.twilio.com/docs/verify/api/rate-limits-and-timeouts) tối đa 60 lần/phút và 180 lần/giờ, không phải hạn mức gửi. | [Giới hạn](https://firebase.google.com/docs/auth/limits) SMS thật cần Blaze, mỗi IP 50 SMS/phút và 500/giờ. Dùng số hư cấu cho test SDK, không tính là bằng chứng giao nhận. |
| Mã, quyền riêng tư | [TTL mặc định 10 phút](https://www.twilio.com/docs/verify/api/rate-limits-and-timeouts), gửi lại có thể giữ cùng mã. Không kéo dài hạn cục bộ. Số điện thoại và mục đích xác minh phải được quản lý như dữ liệu riêng tư. | [SDK Android](https://firebase.google.com/docs/auth/android/phone-auth) dùng chứng thực điện thoại và gửi, lưu số tại Google để chống lạm dụng. Cần đồng ý của người dùng. Chưa xác minh TTL mã theo tuyến, không lấy thời gian auto-retrieval làm TTL. |

**Ví dụ dự toán** cho 100 lần thành công với 120 SMS tính theo một ngày và chưa dùng suất miễn phí. Google tính (120 − 10) × 0,13 = 14,30 USD phí SMS. Twilio tính 5 USD + 120 × đơn giá VN nếu mỗi tin dùng một segment tính phí. Gửi lại hoặc chia đoạn làm tăng phí. Chưa xác minh phụ phí nhà mạng, thuế, đăng ký hoặc duy trì sender, cam kết tối thiểu hay phí cố định theo hợp đồng cho cả hai lựa chọn. Không coi các khoản này bằng 0.

## Tích hợp tối thiểu sau phê duyệt

Trong backend/auth, AccountVerificationProvider.enqueue nhận secret do NEXA sinh. AccountChallenges sinh 32 byte, kiểm tra chuỗi base64url 43 ký tự và giới hạn thời gian tối đa 300 giây. Cả hai dịch vụ OTP quản lý sẵn đều **không thay trực tiếp** vào enqueue. Không cắt ngắn secret để nhét vào OTP.

- Với Verify, tách gửi và kiểm tra mã. Worker đọc hàng đợi mã hóa sau commit, gắn ID lần xác minh vào challenge. Chỉ chấp nhận kết quả approved đúng ID, số, purpose và binding còn hiệu lực. Tiêu thụ một lần bằng cập nhật nguyên tử trong giao dịch đổi mật khẩu hoặc số. Vẫn buộc xác thực lại và kiểm tra session khi đổi số. Với Google, cần SDK Android và backend [kiểm tra ID token](https://firebase.google.com/docs/auth/admin/verify-id-tokens), project, phone, thời điểm xác thực mới và ràng buộc challenge. Không tự liên kết tài khoản từ số do client gửi.
- Tên cấu hình đề xuất cho Verify gồm TWILIO_ACCOUNT_SID, TWILIO_API_KEY_SID, TWILIO_API_KEY_SECRET, TWILIO_VERIFY_SERVICE_SID. Google dùng GOOGLE_CLOUD_PROJECT và workload identity phía server. Tách môi trường, dùng kho bí mật, thay khóa bằng cách cấp mới, kiểm tra, chuyển rồi thu hồi khóa cũ.
- Đề xuất chờ ít nhất 60 giây trước khi gửi lại, giữ chặn hiện tại khi challenge còn hiệu lực. Giới hạn theo tài khoản, số, IP và ngân sách. Không trả thông tin giúp dò tài khoản. Khi 429/5xx, chờ theo Retry-After hoặc backoff hữu hạn có jitter trong TTL. Timeout không rõ đã gửi thì đối soát trước khi thử lại. Không tự chuyển sang provider demo.
- Không ghi số, OTP, token hoặc nội dung SMS vào log. Xóa payload hết hạn theo retention đã duyệt. Yêu cầu nhà cung cấp xác nhận thời gian lưu, vùng xử lý, quy trình xóa và điều khoản dữ liệu trước pilot.

## TV1 cần duyệt trước khi triển khai

- [ ] Xác nhận provider, mẫu, sender, đầu số +84, nhà mạng, chi phí trọn gói và trần chi tiêu.
- [ ] Duyệt consent, retention, quyền truy cập bí mật, thay khóa và công tắc tắt khẩn cấp.
- [ ] Chốt contract challenge/OTP với Android cho cả hai mục đích và điều kiện thu hồi phiên.
- [ ] Kiểm thử hết hạn, sai số/mục đích, replay đồng thời hai node, logout, đổi số trùng, retry sau restart, timeout, 429, 5xx, chống dò số và rò log. Chỉ thử gửi thật tới số có đồng ý sau phê duyệt riêng.
