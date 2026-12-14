# NEXA Chat Android — TV1

## Môi trường

Dùng checkout sạch, JDK 21, Android SDK Platform 37, build-tools 36.0.0, platform-tools và Gradle Wrapper của dự án. Cấu hình JAVA_HOME và ANDROID_HOME riêng trên máy. Chạy từ thư mục gốc. Không commit local.properties, thông tin đăng nhập, khóa ký hoặc CA riêng.

## Build và kiểm thử trên Windows

```powershell
.\gradlew.bat -PnexaDeviceB=true :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
$adb = "$env:ANDROID_HOME/platform-tools/adb.exe"
if ((& $adb -s emulator-5570 emu avd name)[0].Trim() -ne 'Nexa_Device_B') { throw 'Sai AVD' }
& $adb -s emulator-5570 install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s emulator-5570 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
$runner = 'com.nexa.chat.deviceb.test/androidx.test.runner.AndroidJUnitRunner'
& $adb -s emulator-5570 shell am instrument -w -r -e class com.nexa.chat.feature.profile.ProfileFragmentTest $runner
& $adb -s emulator-5570 shell am instrument -w -r -e realPicker true -e class com.nexa.chat.feature.profile.RealAvatarPickerTest $runner
```

Smoke tương tác cần AVD riêng API 37, build không đặt nexaAuthBaseUrl và không chạy đồng thời test khác. Chọn ảnh vuông xanh vừa tạo có tên NEXA-TV1-*.png, xác nhận Done. Bài test dùng hồ sơ cục bộ, kiểm tra pixel, thông báo chưa upload và nút Hủy, rồi xóa đúng ảnh thử. Nếu bị ngắt, kiểm tra tên trong log NexaPicker trước khi dọn. Không chọn ảnh cá nhân. Chỉ chạy khi đã cấp quyền dùng Device B.

## Cấu hình nghiệm thu

Bản mặc định không có backend. Chỉ dùng origin và tài khoản disposable do nhóm cấp. Với origin HTTPS đã xác minh, đặt NEXA_HTTPS_ORIGIN trong môi trường, không chứa thông tin tài khoản, query hoặc fragment.

```powershell
$origin = [uri]$env:NEXA_HTTPS_ORIGIN
if (!$origin.IsAbsoluteUri -or $origin.Scheme -ne 'https' -or $origin.UserInfo -or $origin.Query -or $origin.Fragment -or $origin.AbsolutePath -ne '/') { throw 'Cần HTTPS origin' }
.\gradlew.bat -PnexaDeviceB=true "-PnexaAuthBaseUrl=$($origin.AbsoluteUri)" -PnexaContactsRemote=true -PnexaContactsDemo=false :app:assembleDebug :app:assembleDebugAndroidTest
```

Xác minh SAN, chuỗi CA, SHA JAR và route WSS cùng origin được TV2/TV3 bàn giao. Không tự đổi host WebSocket. Nếu dùng CA riêng đã xác minh trên thiết bị thử cô lập, chỉ thêm -PnexaDisposableUserCa=true cho debug sau khi duyệt CA. Không tắt TLS, không đưa CA vào production. Loopback HTTP 127.0.0.1 chỉ dành cho fixture debug. Cài lại đúng cặp APK, ghi SHA-256 và chứng chỉ ký trước khi demo.

## Demo

Theo [worksheet TV1](../docs/TV1-P0-execution-20261214.md), đăng nhập A/B → tìm số E.164 → kết bạn → mở DIRECT → gửi hai chiều → ACK/LIVE → xoay và mở lại → logout/đổi tài khoản. Kiểm tra VI/EN/Theo thiết bị ở Cá nhân. Profile chỉ kiểm tra nháp và xem trước ảnh. Không có lưu server, block hay thay đổi discoverability trong bản này. GROUP dùng default DENY. Giữ R08 và activation hiện hành. Không tính demo, preview hoặc fixture là nghiệm thu live.
