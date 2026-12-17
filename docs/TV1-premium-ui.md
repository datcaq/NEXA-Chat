# NEXA Chat · Android UI

## Quy ước
- Dùng màu theo vai trò trong values/colors_home.xml và values-night/colors_home.xml. Nền sáng #F5F7FC, chữ #172033, nút chính #5146DF trên cả hai chế độ. Dùng home_accent cho nhãn trên nền tối, nx_error cho lỗi. Tránh dùng màu nút làm màu chữ trên nền tối.
- values/nexa.xml cung cấp tiêu đề 29sp, tiêu đề nhóm 21sp, nội dung 16sp, chú thích 14sp. Khoảng cách 4/8/12/16/24/32dp, bán kính 14dp. Nút dùng NexaButton, NexaOutline và NexaTextAction, mục tiêu vùng chạm từ 48dp.
- nx_mark kết hợp chữ N với đuôi hội thoại. nx_small dành cho thanh ứng dụng. Launcher dùng adaptive icon, Android 12 trở lên dùng splash hệ thống.
- Home giữ bốn tab. Khi thêm màn hình vào Home, dùng một tiêu đề và tránh cộng lại insets. Chuyển tab dùng alpha 150ms. Ngôn ngữ theo lựa chọn cũ, giao diện tối theo hệ thống.
- MessageColumn không lưu hàng tin vào state. Tin gửi đặt cuối dòng, tin nhận đặt đầu. Nhóm ngày và giờ dựa trên thời gian server theo múi giờ thiết bị. Không suy luận ACK từ màu bong bóng. Thời gian DIRECT thiếu hoặc không đọc được thì bỏ qua, giữ nguyên thứ tự.
- Không suy luận quyền chat từ tab hay nút hiển thị. Giữ nguyên thao tác đăng xuất hiện tại. Không thêm số chưa đọc, tìm kiếm, bản xem trước hoặc phần trăm tải không có nguồn dữ liệu.

## Kiểm thử
PremiumLayoutTest chỉ nằm trong androidTest. Dùng exportLayouts=yes để xuất ảnh dựng tĩnh vào bộ nhớ riêng package kiểm thử. Ma trận 320dp ở font 1.3, 412 và 600dp ở font 1.0, tiếng Anh sáng và tiếng Việt tối. Kích thước mô phỏng không thay thế kiểm tra bàn phím, cutout và TalkBack trên thiết bị thật.
FakeConversationRepository ở src/sharedTest/java được JVM và instrumentation dùng chung. Không phân phối APK kiểm thử. Xác minh runtime staging riêng bằng phiên hợp lệ, kiểm tra đăng xuất, xoay màn hình, gửi tin, chặn liên hệ, quyền nhóm và MEDIA.
