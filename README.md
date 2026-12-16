<h1 align="center">QuickDrop v1.0.0</h1>

<p align="center">
  <b>Truyền file gốc không nén tốc độ mạng LAN &amp; Đồng bộ Clipboard 2 chiều (Android ↔ Windows / Mac / iPhone)</b><br/>
  Không cần cài app trên máy tính/iPhone • Giao diện iOS 26 Liquid Glass tán sắc cầu vồng
</p>

<p align="center">
  <a href="https://github.com/anhdttlop9a8-hue/QuickDrop/releases/latest/download/QuickDrop-v1.0.0.apk">
    <b>⬇️ Tải QuickDrop v1.0.0 (.APK)</b>
  </a>
</p>

---

## ✨ Tính năng chính

1. **Truyền file gốc không nén qua Wi-Fi LAN (30–100 MB/s)**
   - Điện thoại chạy Embedded HTTP/1.1 Streaming Server (`LanHttpServer` + `LanServerService`) dùng buffer 64KB, truyền video/file nhiều GB mà RAM chỉ tốn ~15–20 MB.
   - Máy tính (Windows/Mac/Linux) hoặc iPhone chỉ cần quét **mã QR** hoặc mở địa chỉ `http://<LAN-IP>:8080` trên trình duyệt.
   - Hỗ trợ **nhận Share trực tiếp (`ACTION_SEND` / `SEND_MULTIPLE`)** từ mọi app trên Android.
   - Ảnh/Video nhận về tự động lưu vào `Pictures/QuickDrop` / `Movies/QuickDrop`, tệp khác vào `Downloads/QuickDrop`; tab **Lịch sử** có sẵn nút **Tải về** (lưu sang thư mục tùy chọn qua SAF) và **Mở**.
2. **Đồng bộ Clipboard 2 chiều**
   - Dán link, mã OTP, đoạn code từ trình duyệt PC/iPhone → đồng bộ thẳng vào Clipboard điện thoại và ngược lại.
3. **Bảo mật phiên cục bộ**
   - Tự sinh **mã PIN 4 số** cho mỗi phiên (hoặc nhúng sẵn trong QR), an toàn khi dùng Wi-Fi công cộng.
4. **Giao diện iOS 26 Liquid Glass + Tán sắc cầu vồng**
   - **AGSL GPU `RuntimeShader` (Android 13+):** khúc xạ Snell, làm mờ 9-tap, và **tán sắc quang phổ cầu vồng (Cauchy Dispersion)** lan tỏa khi chạm/kéo trượt trên thẻ kính & giọt kính thanh đáy (`LiquidTabBar`).
   - **Vật lý lò xo giảm chấn (`Spring1D`):** đồng bộ `Choreographer` 60/120Hz.

---

## ⚙️ Hướng dẫn sử dụng nhanh

1. Mở **QuickDrop** trên điện thoại (Server LAN tự bật tại cổng `8080`).
2. Đảm bảo điện thoại và máy tính/iPhone **chung mạng Wi-Fi**.
3. Quét **mã QR** hoặc gõ địa chỉ hiển thị trên màn hình (vd: `http://192.168.1.x:8080`) và nhập **mã PIN 4 số**.
4. *(Mẹo dùng qua cáp USB khi khác mạng Wi-Fi):*
   ```powershell
   adb forward tcp:8080 tcp:8080
   ```
   Sau đó mở `http://127.0.0.1:8080` trên trình duyệt máy tính.

---

## 🛠️ Tự Build từ mã nguồn

Yêu cầu: **JDK 17**, **Android SDK 35**, **Gradle 8.10.2**.

```powershell
# Tạo local.properties trỏ tới Android SDK của bạn, sau đó chạy:
gradle assembleDebug --no-daemon
```

---

## 📄 Bản quyền & Liên hệ

- **Tác giả:** **Tuấn Anh** (`© 2026 Tuấn Anh`)
- **Điện thoại / Zalo:** `0355824060`
- **Email:** `anhdtt.lop9a8@gmail.com`
