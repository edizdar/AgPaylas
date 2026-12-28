# Changelog / Sürüm Geçmişi

All notable changes to **AğPaylaş (LanShare)** are documented here.

---

## [v1.0.3] — 2026-12-28 (Masaüstü & Android/TV / Desktop & Android/TV)

### Yeni Özellikler / New Features
- **TR:** Paylaşılan klasör ve alt klasörlerinde (2000 öğeye kadar) Windows Explorer / OS üzerinden kopyala-yapıştır, yeniden adlandırma ve silme işlemlerini **1.5 sn** içinde algılayıp SSE ile anlık yenileyen `StartFolderWatcher` eklendi.
- **EN:** Added `StartFolderWatcher` to detect external OS changes (copy/paste, rename, delete) inside the shared folder and subfolders within **1.5s** and push SSE refreshes automatically.
- **TR:** Android / Android TV uygulamasına uygulama içi güncelleme kontrolü ve APK indirme/kurulum (`FileProvider` + `REQUEST_INSTALL_PACKAGES` + ilerleme çubuğu) eklendi.
- **EN:** Added in-app Android / Android TV update checking and direct APK download/install (`FileProvider` + `REQUEST_INSTALL_PACKAGES` + progress bar).

### Hata Düzeltmeleri / Bug Fixes
- **TR:** Android güncelleme kontrolünün `.apk` içermeyen masaüstü sürümlerinde yanlış uyarı vermesi düzeltildi; artık yalnızca `.apk` dosyası içeren en son sürüm kontrol edilir.
- **EN:** Fixed Android update checker showing false updates for desktop-only releases; it now only checks the latest release containing an `.apk` asset.

### İyileştirmeler / Improvements
- **TR:** Masaüstü/Web arayüzü sadeleştirildi: sol ayar formu, cihaz adı/kaydet butonu ve erişim modu açılır menüsü kaldırıldı; tek **Paylaşım Çubuğu** (`Klasör Seç`, `Aç`, kopyalanabilir LAN adresi) + kompakt **Ağdaki Cihazlar** şeridi + temiz dosya listesi bırakıldı.
- **EN:** Simplified the desktop/web UI: removed the cluttered sidebar settings form, device name/save button, and access mode dropdown; replaced with a single **Share Bar**, compact **Network Devices** strip, and clean file list.
- **TR:** Web arayüzüne 3 sn yedek canlı liste yenilemesi eklendi.
- **EN:** Added a 3s fallback live file list refresh in the Web UI.

> **Not / Note:** iOS SwiftUI kaynak kodu (`apps/ios/`) bu sürümde değişmediği için **`v1.0.2`** sürümünde kalmıştır.

---

## [v1.0.2] — 2026-12-28

### Hata Düzeltmeleri / Bug Fixes
- **TR:** Android `ShareForegroundService` ile `MainActivity` arasındaki UDP `45454` port çakışması giderildi (`listen = false` ile servis yalnızca beacon yayını yapar).
- **EN:** Fixed UDP port `45454` collision between `ShareForegroundService` and `MainActivity` (`listen = false` keeps the service beacon-only).
- **TR:** Android `PeerClient` dosya yüklemesinde Türkçe karakterlerin (`ğ, ü, ş, ı, ö, ç`) bozulmasına yol açan `writeBytes` hatası UTF-8 ile düzeltildi.
- **EN:** Fixed corrupted UTF-8 filenames during Android multipart uploads by writing headers in UTF-8 bytes instead of `DataOutputStream.writeBytes`.
- **TR:** Android `.zip` indirme sırasında bağlantı kesilmesinin yol açabileceği yakalanmamış `IOException` hatası kapatıldı.
- **EN:** Caught stream errors safely in Android `.zip` export thread when a client disconnects mid-transfer.
- **TR:** Android gömülü bilgi sayfasına HTML kaçışı (`escapeHtml`) ve geçersiz `Range` başlıklarına `416` yanıtı eklendi.
- **EN:** Added HTML escaping (`escapeHtml`) to the Android status page and proper `416` bounds handling for invalid `Range` headers.
- **TR:** Web arayüzünde güncelleme bandı `innerHTML` yerine güvenli DOM düğümleriyle oluşturuldu; otomatik yenilemenin aktif `deviceName` / `accessMode` alanlarını ezmesi engellendi.
- **EN:** Replaced `innerHTML` in the Web UI update banner with safe DOM nodes and prevented 4-second polling from overwriting focused settings inputs.
- **TR:** iOS SwiftUI istemcisinde `&`, `+`, `#` karakterli dosya adları için RFC 3986 sorgu kodlaması uygulandı.
- **EN:** Applied strict RFC 3986 query value encoding in the iOS SwiftUI client for filenames containing `&`, `+`, or `#`.

### İyileştirmeler / Improvements
- **TR:** Güncelleme kontrolü API adresi gerçek depoya (`edizdar/AgPaylas`) yönlendirildi.
- **EN:** Updated the in-app release check endpoint to `edizdar/AgPaylas`.

---

## [v1.0.1] — 2026-12-28

### Yeni Özellikler / New Features
- **TR:** Linux (`amd64`, `arm64`) ve macOS (`amd64`, `arm64`) yerel çapraz derleme desteği eklendi (`zenity`/`kdialog`/`xdg-open` ve `osascript`/`open`).
- **EN:** Added native cross-compiled binaries for Linux (`amd64`, `arm64`) and macOS (`amd64`, `arm64`).
- **TR:** iOS için Xcode'a hazır SwiftUI istemci kaynak projesi (`apps/ios/`) ve Safari PWA desteği eklendi.
- **EN:** Added an Xcode-ready SwiftUI iOS client (`apps/ios/`) alongside instant Safari PWA support.

### İyileştirmeler / Improvements
- **TR:** `169.254.x.x` (APIPA) adresleri yerel URL listesinden filtrelendi; platform adı `runtime.GOOS` ile dinamik raporlandı.
- **EN:** Filtered APIPA (`169.254.x.x`) addresses from LAN URL listings and detected platform dynamically via `runtime.GOOS`.

---

## [v1.0.0] — 2026-12-28 — İlk Sürüm / Initial Release

### Yeni Özellikler / New Features
- **TR:** PIN gerektirmeyen, UDP `45454` otomatik cihaz keşfi ve kalıcı `deviceId` eşleştirme.
- **EN:** Zero-config, PIN-free UDP `45454` device discovery and persistent `deviceId` auto-pairing.
- **TR:** Windows (`AgPaylas.exe`) ve evrensel Android / Android TV (`AgPaylas.apk`) çift yönlü klasör paylaşımı, dosya yükleme/indirme, klasör `.zip`, video akışı (`Range`), çakışma kontrollü metin editörü ve gömülü responsive Web UI.
- **EN:** Bidirectional LAN folder sharing for Windows (`AgPaylas.exe`) and universal Android / Android TV (`AgPaylas.apk`), with upload/download, streaming `.zip`, `Range` video playback, conflict-safe text editing, and embedded responsive Web UI.
- **TR:** `TR` / `EN` çift dil, koyu/açık tema, özel logo/simgeler, MIT lisansı ve çevrimdışında sessiz güncelleme kontrolü.
- **EN:** Bilingual `TR` / `EN` UI, light/dark themes, custom branding assets, MIT license, and non-blocking offline-safe update checks.
