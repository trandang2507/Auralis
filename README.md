<div align="center">
  <img src="desktop/assets/auralis.png" alt="Auralis Music Logo" width="96" height="96" />

  <h1>Auralis Music</h1>

  <p>
    <strong>Trình phát nhạc đa nền tảng (Android &amp; Windows Desktop)</strong><br />
    Giao diện Obsidian Dark &amp; Porcelain Light · Nền MV chính chủ khớp lời · EQ 6 băng tần · Đồng bộ 1:1 giữa điện thoại và máy tính
  </p>

  <p>
    <a href="https://github.com/trandang2507/Auralis/releases/latest">
      <img src="https://img.shields.io/github/v/release/trandang2507/Auralis?label=Latest%20Release&color=f59e0b&style=for-the-badge" alt="Latest Release" />
    </a>
    <img src="https://img.shields.io/badge/Android-Kotlin%20%7C%20Compose%20%7C%20Media3-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android" />
    <img src="https://img.shields.io/badge/Windows-Electron%2035%20%7C%20SMTC-0078D4?style=for-the-badge&logo=electron&logoColor=white" alt="Windows Desktop" />
  </p>

  <p>
    <a href="#tải-về">Tải về</a> ·
    <a href="#giao-diện">Giao diện</a> ·
    <a href="#tính-năng-chính">Tính năng</a> ·
    <a href="#dự-án-tham-khảo">Dự án tham khảo</a> ·
    <a href="#build-từ-mã-nguồn">Build từ mã nguồn</a>
  </p>
</div>

<p align="center">
  <img src="docs/screenshots/desktop-home.png" alt="Auralis Desktop — Obsidian Dark" width="100%" />
</p>

---

## Tải về

Tất cả bản cài đặt **Android** và **Windows** đều được gộp chung trong **1 bản phát hành Latest duy nhất** tại mục **[GitHub Releases](https://github.com/trandang2507/Auralis/releases/latest)**:

| Nền tảng | Tệp cài đặt | Ghi chú |
|---|---|---|
| **Android** | `Auralis-v*.apk` | Bản Universal (Android 8+), hỗ trợ sẵn Đảo Origin (OriginOS), Android Auto & tự cập nhật trong app |
| **Windows (Khuyến nghị)** | `Auralis-Desktop-v*-Setup.exe` | Cài đặt chuẩn vào Windows Installed Apps, Start Menu, tương thích Smooth & Windows 11 Media Flyout |
| **Windows (Di động)** | `Auralis-Desktop-v*-Portable.exe` | Chạy trực tiếp không cần cài đặt, vẫn hỗ trợ tự cập nhật in-place |

---

## Giao diện

### Chế độ Điện ảnh Toàn màn hình & Lời đồng bộ
<p align="center">
  <img src="docs/screenshots/desktop-cinema.jpg" alt="Auralis Cinema Mode & Synced Lyrics" width="100%" />
</p>

### Khám phá, Phòng âm thanh & Chế độ Sáng / Tối

<table>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/desktop-audiolab.png" alt="Phòng âm thanh EQ 6 băng tần & Hòa âm Dual-Deck" width="100%" />
      <p align="center"><sub><b>Phòng âm thanh:</b> EQ 6 băng tần thời gian thực &amp; Hòa âm Dual-Deck</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/desktop-search.png" alt="Tìm kiếm & Khám phá Tâm trạng, Thể loại" width="100%" />
      <p align="center"><sub><b>Tìm kiếm 3 luồng:</b> Gợi ý tức thì &amp; Khám phá theo tâm trạng</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/desktop-home.png" alt="Chế độ Tối Obsidian" width="100%" />
      <p align="center"><sub><b>Obsidian Dark:</b> Nền tối sâu rút sắc tố từ bìa album</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/desktop-home-light.png" alt="Chế độ Sáng Porcelain" width="100%" />
      <p align="center"><sub><b>Porcelain Light:</b> Giao diện sáng sạch, độ tương phản cao</sub></p>
    </td>
  </tr>
</table>

---

## Tính năng chính

- **Tìm kiếm 3 luồng & Phát nhạc bền bỉ:**
  - Chạy song song 3 luồng YouTube Music (Tổng hợp + tab Bài hát + full tab Video) kèm tự động dự phòng YouTube thường (`youtube.com`), bắt trọn bản thu chính thức, VEVO, demo, live, raw và đẩy bản karaoke/beat rác xuống sau.
  - Chia đoạn đọc luồng 512 KB (`ChunkedRangeDataSource` trên Android, `StreamProxyServer` trên Desktop) kết hợp kiểm tra vượt mốc 1.125 MB và xoay vòng client (`VISIONOS` ưu tiên) để vượt tường chặn `HTTP 403` của YouTube CDN.
- **Nền MV chính chủ khớp lời & Ảnh bìa động:**
  - Ghép MV chính chủ 720p H.264 qua 3 luồng tìm kiếm song song + bộ lọc nghiêm ngặt theo kênh nghệ sĩ (không bịa cover/remix/trailer cho bài không có MV), tự bù đoạn intro qua SponsorBlock để khớp lời bài hát.
  - Ưu tiên MV trực tiếp & kênh VEVO/OMV, hỗ trợ ảnh bìa động HLS từ Apple Music.
- **Phòng âm thanh & Hòa âm Dual-Deck:**
  - Parametric EQ 6 băng tần (`60Hz – 10kHz`), bộ nén cân bằng âm lượng, phổ âm thanh thời gian thực, thanh tua dạng sóng rung theo nhạc và hòa âm đều công suất (`Equal-Power Crossfade` / `Gapless`).
- **Cá nhân hóa theo gu nghe thật & Nhạc mới:**
  - Chỉ ghi nhận bài nghe trọn (`>= 75%`) để xếp hạng *Hay nghe nhất*, cá nhân hóa trang chủ (*Dành riêng cho bạn*, *Tương tự nghệ sĩ*) và tạo hàng chờ radio tự động; tab **Nhạc mới** cập nhật các phát hành mới nhất theo thị trường.
- **Tích hợp sâu với hệ điều hành:**
  - **Android:** Chuẩn Media3 `MediaLibraryService`, hiện ảnh bìa HD + nút điều khiển trên **Đảo Origin (OriginOS)**, Màn hình khóa, tai nghe Bluetooth AVRCP, Android Auto và vivo AudioEffect Hi-Fi.
  - **Windows:** Chuẩn **Windows SMTC** (`AppUserModelID = com.auralis.desktop`), tự nhận diện và hiển thị đầy đủ bìa nhạc, tiến độ & nút điều khiển trên **Smooth (Dynamic Island)**, Windows 11 Quick Settings và Màn hình khóa ngay cả khi thu gọn xuống khay hệ thống; hỗ trợ **Auralis Connect** điều khiển từ xa qua LAN.
- **Nhập danh sách phát & Tự cập nhật OTA:**
  - Nhập playlist không cần đăng nhập (Spotify, Apple Music, YouTube, Deezer, văn bản) và quét nhạc nội bộ (`FLAC`, `WAV`, `MP3`, `M4A`, `OPUS`).
  - Kiểm tra cập nhật tự động qua `version.json` / `desktop-version.json`, xác thực mã băm **SHA-256** trước khi cài đè và giữ nguyên toàn bộ thư viện.

---

## Dự án tham khảo

Auralis được xây dựng mới hoàn toàn và có học hỏi các kỹ thuật cốt lõi từ 3 dự án mã nguồn mở sau:

| Dự án | Đóng góp tham khảo vào Auralis |
|---|---|
| **[vivizzz007/vivi-music](https://github.com/vivizzz007/vivi-music)** | Cách xoay vòng danh sách client InnerTube/YouTube Music, cơ chế loại trừ client lỗi theo từng bài (`StreamClientHealthTracker`) và cấu trúc tích hợp `MediaLibraryService` trên Android. |
| **[realidkroo/Mochy-Music](https://github.com/realidkroo/Mochy-Music)** | Cơ chế đọc luồng chia đoạn 512 KB chống 403 (`ChunkedRangeDataSource` / `StreamRangeReader`), chất liệu kính mờ & hạt phim, thẻ thành viên, thanh điều hướng nổi và hiệu ứng lời bài hát / thanh tiến độ (`SquigglySeekBar`, `MiniLyricsTicker`, `LikeBurst`, `LaunchIntro`). |
| **[chthollyphile/folia-major](https://github.com/chthollyphile/folia-major)** | Chiến lược tải trước (prefetch) bài kế tiếp/trước đó trong hàng chờ để chuyển bài tức thì và hiệu ứng viền sáng nhịp thở / nghiêng 3D tương tác (`PulsingAuroraBorder`, `Kinetic Tilt`). |

---

## Cấu trúc dự án

```text
Auralis/
├── app/                     # Ứng dụng Android (Kotlin, Jetpack Compose, Material 3, Media3)
│   └── src/main/kotlin/com/auralis/music/
│       ├── data/remote/     # YouTubeMusicClient, AnimatedBannerResolver, MusicImporter, Lyrics
│       ├── playback/        # AuralisMediaService, ChunkedRangeDataSource, SmartRecommendationEngine
│       ├── ui/              # Home, Search, Library, NowPlayingOverlay, Effects
│       └── update/          # AppUpdateManager (OTA + SHA-256)
├── desktop/                 # Ứng dụng Windows Desktop (Electron 35, Web Audio 6-Band EQ)
│   ├── main.js              # Main process, Windows SMTC AUMID, Tray, IPC
│   ├── services/            # ytmClient, streamProxy, animatedBanner, recommendationEngine, desktopUpdater
│   ├── renderer/            # audioEngine (Dual-Deck + SMTC), app.js, styles.css
│   └── tests/               # Bộ kiểm thử đơn vị & kiểm thử sống (22 tests)
├── .github/workflows/       # Tự động build Windows .exe & gộp chung vào Latest Release
├── version.json             # Manifest OTA cho Android
└── desktop-version.json     # Manifest OTA cho Windows Desktop
```

---

## Build từ mã nguồn

### Android (JDK 17+ / Android SDK 35)
```bash
# Chạy toàn bộ unit test (48 tests)
./gradlew testDebugUnitTest

# Đóng gói file APK phát hành
./gradlew assembleRelease
```

> Để ký bản phát hành bằng khóa riêng, tạo file `keystore.properties` ở thư mục gốc (không commit lên Git) gồm `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.

### Windows Desktop (Node.js 22+)
```bash
cd desktop
npm ci

# Chạy toàn bộ unit test (22 tests)
npm test

# Chạy thử chế độ phát triển
npm start

# Đóng gói bộ cài Setup.exe & Portable.exe (Windows x64)
npm run build:win
```
