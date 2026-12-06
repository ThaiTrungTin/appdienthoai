# Đọc Thông Báo (Android)

Ứng dụng Android nhẹ, tối giản, hoạt động **100% ngoại tuyến**, tự động đọc thông báo đến bằng giọng nói Tiếng Việt sau tiếng chuông thông báo ("ting").

## Tính năng chính

- **Phân loại theo từng ứng dụng (3 mức) & kiểu đọc riêng**:
  - **Quan trọng** (vd: Zalo, Messenger, SMS, Ngân hàng): đọc rõ tên ứng dụng và người gửi/tiêu đề — ví dụ: `Zalo: Nguyễn Văn A vừa gửi tin nhắn`. Chạm vào tên ứng dụng để chọn riêng **Chế độ Ngân hàng** (đọc `Cộng 250.000 đồng` + nội dung chuyển khoản, tự ẩn số dư tổng) hoặc **Đọc đầy đủ nội dung** (đến 450 ký tự, hỗ trợ `EXTRA_BIG_TEXT`).
  - **Thường** (vd: FPT, Shopee...): chỉ đọc gọn tên ứng dụng — ví dụ: `Thông báo từ FPT`.
  - **Tắt**: bỏ qua hoàn toàn.
- **Đặt tên đọc ngắn gọn**: chạm vào tên ứng dụng trong danh sách để đặt tên đọc riêng (vd: `FPT Play - Truyền hình & Phim` → `FPT`).
- **Độ trễ sau tiếng "ting"**: mặc định `1.2 giây` (chỉnh được `0.0s – 3.0s`) để không nói đè lên chuông thông báo.
- **Chống đọc lặp (cooldown)**: tránh đọc liên tục khi một người gửi nhiều tin nhắn liên tiếp trong vài giây.
- **Điều kiện thông minh**:
  - Không bao giờ nói đè khi đang có cuộc gọi.
  - Tự động tôn trọng chế độ Im lặng / Rung và Không làm phiền (DND).
  - Tùy chọn không đọc khi màn hình đang bật, chỉ đọc khi kết nối tai nghe/Bluetooth, và Giờ yên lặng.
- **Nhẹ & tiết kiệm pin**:
  - Hoạt động hoàn toàn theo sự kiện (`NotificationListenerService`), không chạy vòng lặp nền.
  - Tự giải phóng bộ đọc TTS sau 25 giây không hoạt động.
  - Không xin quyền mạng (`INTERNET`), không quảng cáo, không theo dõi.

## Cài đặt trên điện thoại Android

1. Tải trực tiếp bản mới nhất: [DocThongBao-latest.apk](https://github.com/ThaiTrungTin/appdienthoai/raw/main/release/DocThongBao-latest.apk) và cài đặt (cài đè trực tiếp không mất cài đặt cũ).
2. Mở **Đọc Thông Báo** → bấm **Cấp quyền** để bật quyền **Truy cập thông báo (Notification Access)**.
3. Nếu điện thoại chưa có giọng Tiếng Việt, vào **Cài đặt TTS** → chọn **Nhận dạng và tổng hợp lời nói của Google** → Tiếng Việt.
4. *(Khuyên dùng trên Xiaomi, Oppo, Vivo, Samsung)*: Vào tab **Cài đặt → Cho phép tự khởi chạy** và **Miễn trừ giới hạn pin** để hệ điều hành không tự đóng dịch vụ khi vuốt tắt hoặc dọn RAM.
5. Từ bản **v1.1.0**, bạn có thể vào **Cài đặt → Kiểm tra cập nhật (GitHub)** để tự tải và cài đè bản mới ngay trong app.

## Tự build từ mã nguồn

Yêu cầu: JDK 17 và Android SDK (API 35).

```bash
./gradlew testDebugUnitTest
./gradlew assembleRelease
```

File APK đầu ra: `app/build/outputs/apk/release/app-release.apk`.
