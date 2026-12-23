# NEXA Chat — TV1 execution checkpoint, 2026-12-14

Theo worksheet Quốc Đạt bàn giao ngày 14/12. Android gốc `3dda558c325b223ae8274ec56f9f2c831ab62d15`, mã Android sau sửa `b0edec4605c1f4ed53f41d4013dbda9c9dcc090d`, adapter TV2 `ecd4f414ecc6e100fad34e6af35945f28ab19054`, backend mục tiêu `72bc64141f3506cbbaadcbd78b099a7270a7c36d`. PR #41 Draft, activation OFF. Không dùng revision Phase 3 thay baseline.

**Toàn bộ A01–A13 trên combined live là NOT RUN.** Cột cuối chỉ ghi bằng chứng cục bộ hoặc điều kiện còn thiếu. Không suy ra quyền production từ fixture.

| ID | Ngày | Thao tác và kết quả bắt buộc | Bằng chứng độc lập hoặc điều kiện |
|---|---:|---|---|
| A01 | 7 | A/B login, UUID khác nhau, sai thông tin bị từ chối | Đổi tài khoản qua Auth fixture. Chưa kiểm chứng sai mật khẩu live |
| A02 | 7 | Tìm E.164, gửi, nhận, accept, hai phía thấy một friendship | UI tìm kiếm và friendship qua test host. Cần đối chiếu DB |
| A03 | 7 | Mở DIRECT từ Contacts, gửi hai chiều, persisted ACK, LIVE và mở lại có lịch sử | Callback peer cục bộ. Cần TV2 và HTTPS/WSS |
| A04 | 8 | Sửa tên/bio, lưu rồi đọc lại | Chỉ kiểm tra nháp. Chờ PATCH |
| A05 | 8 | Chọn ảnh thật, xoay, hủy và logout, không rò ảnh | Picker hệ thống và cancel PASS. Recreation và hủy scope kiểm riêng, chưa chạy liền mạch với logout thật |
| A06 | 8 | Upload và reload avatar | Chờ API và storage |
| A07 | 9 | Block/unblock, backend chặn tương tác, giữ lịch sử theo policy | Chờ mutation và test C5 |
| A08 | 9 | Đổi discoverability, tài khoản khác tìm lại | Chờ API |
| A09 | 9 | Expiry/revoke, logout A → B, callback A không thể khôi phục | Loopback kiểm expiry/logout/switch. Chờ revoke thật |
| A10 | 10 | VI/EN/System, bốn tab, nhớ locale | Locale và tab kiểm riêng |
| A11 | 11 | Xoay Auth/Home/Profile/DIRECT, không gửi trùng | Host recreation và loopback. Chưa xác nhận dedup live |
| A12 | 11 | GROUP default DENY không lộ nội dung | Device B qua public factory, danh sách nhóm là fixture |
| A13 | 11 | Positive resolver, removal, rejoin, period isolation và R01–R09 | Chờ TV2/TV3. Không bật runtime |
| A14 | 13 | Pin APK, kiểm tra SHA, chữ ký và quét tracked files | Debug và AndroidTest ký cùng chứng chỉ debug. Kiểm tra mẫu khóa riêng và token phổ biến, không phải chứng nhận release |

## Thực hiện

1. Dùng [hướng dẫn Android](../app/README.md). Giữ riêng log từng lần lỗi, retry và build. Device B chỉ dùng Nexa_Device_B, emulator-5570 API 37.
2. Chốt [đề xuất API của TV1](TV1-user-api-review.md) với TV3/TV2 rồi triển khai backend riêng và Android binding.
3. Khi có HTTPS/WSS đã duyệt, CA và hai tài khoản disposable, chạy A01–A03 ngay với TV2. Không chờ GROUP/MEDIA.
4. Chỉ nối resolver được duyệt và chạy A13 sau khi có bằng chứng authority và tín hiệu revoke.
5. Sau P0 mới nghiệm thu APK cuối, demo, xét P1.

Mỗi lượt ghi ID, UTC hoặc giờ có múi, source SHA, SHA-256 APK/app-test/JAR, origin không kèm bí mật, serial, expected/actual, PASS/FAIL/BLOCKED/NOT RUN và đường dẫn log đã lọc. Nếu không dùng JAR, ghi N/A. Không lưu thông tin đăng nhập.
