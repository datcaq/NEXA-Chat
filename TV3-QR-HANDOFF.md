# [TV3 → TV1/TV2] Nối menu Lời mời QR với quét mã và quản lý nhóm

Bàn giao Android 9a750b3a53b14b4f184e025441bb1a383395332a trên nền 9df28506. Bỏ thông báo cố định “Máy chủ chưa hỗ trợ”. Dùng luồng quét hiện có và điều hướng tới nhóm. QR cá nhân chỉ hiện khi có issuer khả dụng.

Build debug thành công, IdentityQrTest 2/2. Cài đè Redmi Note 8 và realme RMX2001 giữ phiên. Cả hai mở được menu. Đã cấp mã nhóm nhưng chưa chứng minh nhận lời mời bằng camera vì accepted_period chưa được ghi. APK SHA-256 29635257110EBC6BF3BDCF426B50E6BFF0BF26C339EF14FD1ADF351AAE74E7A9.

- TV1 (Quốc Đạt) review menu, tích hợp vào Combined và kiểm tra binding QR cá nhân. Không áp lại patch Calling.
- TV2 (Tiến Đạt) phối hợp test camera → preview → xác nhận với lời mời mới, kiểm tra sai người nhận, hết hạn và thu hồi.
- TV3 còn điều tra danh sách tạo nhóm trống một chiều dù Danh bạ vẫn hiện bạn. Cần đối chiếu GROUP_INVITE trước khi kết luận. Tên người gửi trong preview nhóm cũng chưa được sửa.

Không thay backend, Calling hoặc quyền mời nhóm trong bản sửa này.
