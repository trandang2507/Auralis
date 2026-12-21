# Auralis Music

Trình phát nhạc Android native (Kotlin · Jetpack Compose · Material 3 · Media3) với thiết kế **Obsidian Dark & Porcelain Light**, hiệu ứng blur thời gian thực, sân khấu lời đồng bộ, nhập danh sách phát đa nền tảng và tích hợp sâu hệ thống âm thanh Android / **OriginOS (Đảo Origin)**.

## Tính năng chính
- **Streaming mượt & ổn định:** lõi Zero-WebView-first kết hợp `StreamClientHealthTracker`, bộ đọc chunked 512KB (`ChunkedRangeDataSource`), `SimpleCache` 128MB, tải trước bài tiếp theo và nghe offline.
- **Giao diện chuyển cảnh liền mạch:** 3 tầng vật lý liên tục (`Ảnh bìa ↔ Lời đồng bộ ↔ Bài tiếp theo`) hỗ trợ vuốt chạm đỉnh chuyển mượt ở mọi vị trí, sóng seekbar co giãn, màu động theo bìa album 1200px HD.
- **Nhập danh sách phát không cần đăng nhập:** hỗ trợ Spotify, Apple Music, YouTube / YouTube Music, Deezer, Tidal, SoundCloud, cùng file CSV / M3U.
- **Nhận diện hệ thống ngang Spotify:** Media3 `MediaLibraryService`, ảnh bìa HD (`AuralisBitmapLoader`), nút Tim ♥ & Trộn bài trên **Đảo Origin (Origin Island)**, Màn hình khóa, Trung tâm điều khiển, AOD, tai nghe Bluetooth AVRCP, Android Auto và **vivo AudioEffect (Hi-Fi / Super Audio / EQ)**.
- **Auto-Update trong app:** tự lắng nghe `ConnectivityManager` real-time — không có mạng vẫn nghe bản cũ bình thường, có mạng tự kiểm tra `version.json`, tải APK với thanh `%`, xác thực **SHA-256** và cài đè giữ nguyên toàn bộ nhạc & playlist.

## Tải bản cài đặt
Tải file `Auralis-v*.apk` mới nhất tại mục [Releases](https://github.com/trandang2507/Auralis/releases/latest).

## Build từ mã nguồn
```bash
# Chạy toàn bộ unit test (27 tests)
./gradlew testDebugUnitTest

# Build bản cài đặt
./gradlew assembleRelease
```

> Lưu ý: Để ký bằng khóa phát hành riêng, tạo file `keystore.properties` (không commit lên Git) chứa `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. Nếu không có file này, bản build sẽ tự động ký bằng debug keystore.
