# AğPaylaş iOS (`v1.0.1`)

> Windows üzerinde Apple `.ipa` derlemesi yapılamaz (Xcode ve macOS gerekir). Bu klasör, Xcode ile doğrudan açılıp derlenebilen SwiftUI istemci kaynak kodunu içerir.

## Seçenek 1 — Hemen Kullan (Kurulumsuz PWA)
iPhone / iPad Safari'den aynı ağdaki Windows, Linux veya macOS cihazın adresini açın (`http://<IP>:45455`), ardından **Paylaş → Ana Ekrana Ekle** seçin. Özel simge ve tam ekran arayüzle çalışır.

## Seçenek 2 — Xcode ile Yerel iOS Derleme (macOS)
1. macOS üzerinde Xcode'da yeni bir **iOS App (SwiftUI)** projesi (`AgPaylas`) oluşturun.
2. `apps/ios/AgPaylas/*.swift` dosyalarını projeye ekleyin.
3. `Info.plist` içine yerel ağ izni ekleyin:
   - `NSLocalNetworkUsageDescription`: `AğPaylaş yerel ağdaki cihazlarla dosya paylaşımı yapar.`
   - `NSAppTransportSecurity` → `NSAllowsLocalNetworking = YES`
4. `assets/branding/icon-512.png` görselini `AppIcon` içine ekleyin ve cihazınıza yükleyin.

Geliştirici: **Erol Dizdar** — https://www.eroldizdar.tr · MIT License
