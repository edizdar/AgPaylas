<p align="center">
  <img src="assets/branding/logo.svg" alt="AğPaylaş Logo" width="112" height="112" />
</p>

<h1 align="center">AğPaylaş (LanShare)</h1>

<p align="center">
  <strong>Masaüstü / Desktop: v1.0.3 · Android/TV &amp; iOS: v1.0.2</strong> · Windows · Linux · macOS · Android · Android TV · iOS (SwiftUI + PWA) · Web<br/>
  Aynı ağda PIN olmadan otomatik tanıma, klasör paylaşımı, indirme ve düzenleme.<br/>
  Zero-config, PIN-free LAN folder sharing, browsing, downloading, and editing.
</p>

<p align="center">
  <a href="https://github.com/edizdar/AgPaylas/releases/latest"><strong>İndir / Download (v1.0.2)</strong></a> ·
  <a href="https://github.com/edizdar/AgPaylas/wiki"><strong>Wiki</strong></a> ·
  <a href="CHANGELOG.md"><strong>Changelog</strong></a> ·
  <a href="LICENSE"><strong>MIT License</strong></a>
</p>

---

## İndirmeler / Downloads

| Platform | Sürüm / Version | Dosya / File | Not / Note |
| --- | --- | --- | --- |
| Windows (x64) | `v1.0.3` | `AgPaylas-v1.0.3-windows-amd64.exe` | Taşınabilir tek dosya / Portable single binary |
| Linux (x64) | `v1.0.3` | `AgPaylas-v1.0.3-linux-amd64` | `chmod +x` ile çalıştırın (`zenity`/`kdialog`) |
| Linux (ARM64) | `v1.0.3` | `AgPaylas-v1.0.3-linux-arm64` | Raspberry Pi / ARM sunucular |
| macOS (Intel) | `v1.0.3` | `AgPaylas-v1.0.3-macos-amd64` | `osascript` yerel klasör seçici |
| macOS (Apple Silicon) | `v1.0.3` | `AgPaylas-v1.0.3-macos-arm64` | M1/M2/M3/M4 |
| Android / Android TV | `v1.0.2` | `AgPaylas-v1.0.2.apk` | Evrensel APK (değişmedi / unchanged) |
| iOS | `v1.0.2` | `apps/ios/` veya Safari PWA | macOS+Xcode veya **Paylaş → Ana Ekrana Ekle** |
| Windows Güvenlik Duvarı | `v1.0.3` | `agpaylas-firewall.bat` | TCP `45455` + UDP `45454` izin yardımcısı |

---

## TR — Türkçe

### Nedir?
**AğPaylaş**, aynı yerel ağdaki (Wi-Fi / Ethernet) Windows, Linux, macOS, Android telefon/tablet, Android TV ve web tarayıcısı olan diğer cihazların **internet ve PIN gerektirmeden** birbirini otomatik tanımasını, eşleştirmesini ve seçilen klasörleri karşılıklı görmesini, indirmesini, yüklemesini ve düzenlemesini sağlar.

### Özellikler
- **Otomatik Keşif & Eşleştirme (PIN Yok):** Cihazlar UDP `45454` üzerinden birbirini otomatik bulur, kalıcı `deviceId` (UUID) ile tanır ve eşleştirir.
- **Çift Yönlü Paylaşım:** Windows/Linux/macOS'tan paylaşılan dizini Android ve Android TV görür; Android'den paylaşılan dizini masaüstü cihazlar indirip düzenleyebilir.
- **Dosya Yönetimi ve Düzenleme:** İndirme, çoklu yükleme, klasör oluşturma, yeniden adlandırma, silme, `.zip` indirme ve çakışma kontrollü (`409`) metin düzenleme.
- **Video Akışı & Canlı Yenileme:** `Accept-Ranges` ile Android TV'de indirmeden video oynatma ve SSE ile anlık liste yenileme.
- **Android TV Uyumu:** Evrensel APK hem dokunmatik ekran hem de Leanback banner + D-Pad kumanda odağı ile çalışır.
- **Kurulumsuz Web Erişimi:** Aynı ağdaki herhangi bir cihaz tarayıcıdan `http://<CIHAZ-IP>:45455` adresine giderek erişebilir.
- **Güvenli Yerel Mimari:** Path traversal ve symlink kaçış koruması (`403`), atomik yazma, yalnızca `127.0.0.1` yönetim uç noktaları, isteğe bağlı `Tam Erişim` / `Okuma ve Yükleme` / `Salt Okunur` modları.
- **Çift Dil (`TR` / `EN`) ve Tema:** Koyu/Açık tema, mobil/tablet/masaüstü/TV responsive tasarım, çevrimdışında sessiz güncelleme kontrolü.

### Adım Adım Kullanım
1. **Windows / Linux / macOS:** İlgili dosyayı çalıştırın, **Klasör Seç** ile paylaşılacak dizini belirleyin. Windows'ta gerekirse `agpaylas-firewall.bat` dosyasını bir kez yönetici olarak çalıştırın.
2. **Android / Android TV:** `AgPaylas-v1.0.2.apk` dosyasını kurun, bir klasör seçin; paylaşım otomatik başlar.
3. **Otomatik Eşleşme:** Aynı ağdaki cihazlar **Ağdaki Cihazlar** listesinde PIN sormadan görünür. Modem AP Isolation açıksa **IP ile Bağlan** seçeneğini kullanın.
4. **iOS / Diğer Tarayıcılar:** Safari veya herhangi bir tarayıcıdan `http://<CIHAZ-IP>:45455` adresini açın.

### Wiki & Geliştirici
- **Kullanım Rehberi (Wiki):** https://github.com/edizdar/AgPaylas/wiki
- **Geliştirici:** [Erol Dizdar](https://www.eroldizdar.tr)
- **Lisans:** [MIT License](LICENSE)

---

## EN — English

### Overview
**AğPaylaş (LanShare)** lets Windows, Linux, macOS, Android phones/tablets, Android TVs, and any web browser on the same local network (Wi-Fi / Ethernet) **automatically discover and pair with each other without a PIN or internet connection**, then browse, download, upload, and edit shared folders bidirectionally.

### Features
- **Auto-Discovery & Pairing (No PIN):** Devices discover each other via UDP `45454` and automatically pair using persistent `deviceId` (UUIDs).
- **Bidirectional Sharing:** Mobile and TV devices browse/edit desktop shares; desktop devices download/upload/edit mobile shares.
- **File Management & Editor:** Download, multi-file upload, create folder, rename, delete, streaming folder `.zip`, and conflict-safe (`409`) text editing.
- **Media Streaming & Live Sync:** HTTP `Accept-Ranges` for direct video playback on Android TV and SSE live refresh.
- **Universal Android & Android TV APK:** Supports touch screens and Leanback D-Pad remote focus rings.
- **Zero-Install Web Access:** Open `http://<DEVICE-IP>:45455` from any browser on the LAN.
- **Safety:** Path-traversal and symlink-escape guards (`403`), atomic writes, loopback-only admin API, and `Full Access` / `Read & Upload` / `Read Only` modes.
- **Bilingual (`TR` / `EN`) & Responsive:** Light/Dark themes and offline-safe non-blocking update checks.

### Step-by-Step Usage
1. **Windows / Linux / macOS:** Run the binary for your OS and click **Choose Folder**. On Windows, run `agpaylas-firewall.bat` once as Administrator if Defender blocks LAN traffic.
2. **Android / Android TV:** Install `AgPaylas-v1.0.2.apk`, pick a folder, and sharing starts automatically.
3. **Auto-Pairing:** Active peers appear automatically under **Network Devices** without a PIN. If router AP Isolation blocks broadcast, use **Connect by IP**.
4. **iOS / Other Browsers:** Open `http://<DEVICE-IP>:45455` in Safari (optional **Share → Add to Home Screen** PWA).

### Wiki & Developer
- **Documentation (Wiki):** https://github.com/edizdar/AgPaylas/wiki
- **Developer:** [Erol Dizdar](https://www.eroldizdar.tr)
- **License:** [MIT License](LICENSE)
