# Audit SDK & Dependency Pihak Ketiga

Audit ini mencatat setiap dependency runtime aplikasi, tujuannya, dan apakah ia mengumpulkan
atau mengirim data pengguna. Sumber: `gradle/libs.versions.toml` + `app/build.gradle.kts`.

## Ringkasan

- **Tidak ada** SDK analitik (Firebase Analytics, Google Analytics, Mixpanel, Amplitude, dll).
- **Tidak ada** SDK iklan (AdMob, AppLovin, Unity Ads, dll).
- **Tidak ada** SDK crash reporting (Crashlytics, Sentry, Bugsnag, dll).
- **Tidak ada** SDK identitas/sosial (Google Sign-In, Facebook SDK, dll).
- **Tidak ada** SDK pihak ketiga yang memprofilkan pengguna.
- Semua dependency berlisensi open source (Apache-2.0 / MIT / BSD).

## Dependency runtime

| Dependency | Versi | Fungsi | Data keluar |
| --- | --- | --- | --- |
| AndroidX Core KTX | 1.18.0 | Fondasi Android | — |
| Lifecycle (runtime, compose, viewmodel) | 2.9.2 | Siklus hidup & ViewModel | — |
| Activity Compose | 1.10.1 | Activity + Compose | — |
| Compose BOM / UI / Material3 | 2026.09.00 | Antarmuka | — |
| Material Icons Extended | (BOM) | Ikon | — |
| Navigation Compose | 2.9.3 | Navigasi layar | — |
| Room (runtime, ktx, compiler) | 2.7.2 | Database lokal (favorit, riwayat, unduhan) | — (lokal) |
| DataStore Preferences | 1.1.7 | Penyimpanan pengaturan | — (lokal) |
| Kotlin Coroutines | 1.10.2 | Konkurensi | — |
| Coil Compose + Coil OkHttp | 3.4.0 | Pemuatan gambar poster/thumbnail | Mengambil gambar dari host katalog pihak ketiga (IP, UA) |
| OkHttp | 4.12.0 | Transport HTTP katalog & stream | Header permintaan (UA) |
| Moshi (+ codegen) | 1.15.2 | Parsing JSON | — |
| Media3 ExoPlayer (+ HLS, OkHttp datasource, UI, session) | 1.11.1 | Pemutaran video | Streaming langsung dari sumber video pihak ketiga |
| WorkManager | 2.10.0 | Pemeriksaan episode baru (6 jam) | Permintaan ke katalog pihak ketiga |
| Glance AppWidget | 1.1.1 | Widget "Lanjutkan Nonton" | — (lokal) |
| Palette KTX | 1.0.0 | Warna dinamis dari poster | — |
| Material Kolor | 4.0.5 | Tema Material You | — |
| Haze | 1.7.3 | Efek blur antarmuka | — |
| Profile Installer | 1.4.1 | Baseline profile | — |
| ZXing Core | 3.5.3 | Generate/decode QR transfer cadangan | — |
| CameraX (core, camera2, lifecycle, view) | 1.4.2 | Kamera pemindai QR | Gambar kamera diproses di perangkat |
| JUnit / Robolectric / AndroidX Test | test-only | Unit test | — |

## Permukaan jaringan

| Tujuan | Dipanggil oleh | Data |
| --- | --- | --- |
| `https://tv13.lk21official.cc` dan `https://tv1.nontondrama.vip` | OkHttp (katalog, detail, stream), WorkManager, DownloadManager | IP, User-Agent, permintaan katalog/stream |
| `https://gudangvape.com` | OkHttp (pencarian judul) | IP, User-Agent, kata kunci |
| `https://stash.dafton.de` | OkHttp (metadata post) | IP, User-Agent, ID post |
| `https://videonode.de`, `https://playcdn.de` | OkHttp (resolusi aliran video) | IP, User-Agent, permintaan stream |
| CDN poster/thumbnail | Coil | IP, User-Agent, permintaan gambar |
| `https://api.github.com` | UpdateRepository | IP, User-Agent, path repositori |
| Host video pihak ketiga | ExoPlayer / DownloadManager | IP, User-Agent, permintaan byte-range |

Tidak ada endpoint milik pengembang. Tidak ada telemetri.

## Temuan

1. **DownloadManager** mengunduh langsung dari host video pihak ketiga; file disimpan di
   penyimpanan privat aplikasi (`getExternalFilesDir(Movies)`).
2. **Coil** menyimpan cache gambar di `cacheDir/image_cache` (maks 256 MB) — dapat dihapus lewat
   Pengaturan sistem atau "Hapus semua data".
3. **CameraX** hanya aktif saat pengguna memindai QR untuk memulihkan cadangan; gambar diproses
   di perangkat dan tidak dikirim.
4. Tidak ada dependency yang meminta akses ke kontak, lokasi, mikrofon, atau penyimpanan
   eksternal publik.
