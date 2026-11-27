# Offline Launcher (kerangka)

Launcher Android (Kotlin + Jetpack Compose, minSdk 31 / Android 12): Home, Base Files
(impor folder instalasi milik pemain lewat pemilih folder), Play, Settings, Credits.

**Status:** kode belum pernah dikompilasi. Tombol Mulai belum menyalakan engine
(`GameLauncher.bridge` masih kosong), jadi APK hasil build baru berupa kerangka launcher.
Tidak ada aset Nexon/Valve di dalam project ini.

## Membangun APK

### A. GitHub Actions (tanpa Android Studio)
1. Buat repo GitHub baru, lalu unggah seluruh isi folder ini (termasuk folder `.github`).
2. Buka tab **Actions** → **Build APK** → **Run workflow** (juga jalan otomatis saat push ke `main`).
3. Setelah hijau, buka run-nya → **Artifacts** → `OfflineLauncher-debug-apk` → ekstrak → `app-debug.apk`.

### B. Android Studio
Open folder ini, tunggu Gradle sync, lalu **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
Hasil: `app/build/outputs/apk/debug/app-debug.apk`.

### C. Command line
Butuh JDK 17, Android SDK, dan Gradle 8.9: `gradle assembleDebug`.

APK debug memakai kunci debug. Aktifkan "pasang dari sumber tidak dikenal" untuk memasangnya.
Kalau build gagal, kirim log error-nya.
