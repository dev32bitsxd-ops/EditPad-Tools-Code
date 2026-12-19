# EditPad Text Editor

Editor teks/kode Android yang ringan (Kotlin, tanpa library berat).

## Fitur
- 25 bahasa: Kotlin, Java, Python, JS, TS, C, C++, C#, Go, Rust, PHP, Ruby, Swift, Dart, Lua, SQL, Shell, HTML, XML, CSS, JSON, YAML, Markdown, Teks Biasa
- Pewarnaan sintaks hanya untuk area yang terlihat (cepat untuk file besar)
- Panel Output: Error / Warning / Info (filter chip, ketuk untuk lompat ke baris)
- Tema Terang / Gelap / Ikuti sistem
- Nomor baris, auto-indent, undo/redo, cari & ganti, bungkus baris, ukuran font
- Buka/Simpan lewat Storage Access Framework (tanpa izin storage)

## Build
1. Buka folder ini di Android Studio (Koala atau lebih baru), tunggu sync.
2. Run, atau Build > Build APK(s).
   CLI: `gradle assembleDebug` (butuh Android SDK 34 + JDK 17).

## Build lewat GitHub Actions
1. Push proyek ke repo GitHub (branch `main` atau `master`).
2. Buka tab **Actions** > **Build APK** (atau klik *Run workflow* untuk menjalankan manual).
3. Setelah selesai, unduh APK dari bagian **Artifacts** (`EditPad-debug-apk`).

APK yang dihasilkan adalah build debug (ditandatangani kunci debug), langsung bisa diinstal.
