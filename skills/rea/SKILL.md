---
name: rea
description: Reverse engineer file aplikasi (APK Android, EXE/DLL Windows, ELF/.so Linux, Mach-O, aplikasi Electron/ASAR, bundle JavaScript, firmware) dengan REA yang dijalankan di GitHub Actions, lalu jelaskan hasilnya berdasarkan bukti.
---

# REA — Reverse Engineer Anything (versi Lumi)

Skill ini menjalankan [REA](https://github.com/morluto/rea) (`rea-agents`, lisensi MIT) di **GitHub Actions**,
bukan di HP. Alurnya:

1. Pengguna melampirkan file target (mis. `app.apk`, `program.exe`, `libfoo.so`, `app.asar`, `bundle.zip`).
2. Pengguna menekan tombol **"Jalankan rea di GitHub"** pada pesan berisi lampiran.
3. Lumi mengunggah file ke folder `input/` di repo percakapan, workflow menjalankan perintah CLI REA yang sesuai
   jenis file, dan laporan `report.md` (berisi keluaran JSON REA) dikirim kembali ke percakapan.

## Saat pengguna meminta analisis tetapi belum menjalankan REA

- Jelaskan singkat apa yang akan dianalisis, lalu minta pengguna menekan tombol "Jalankan rea di GitHub".
- Jangan mengarang isi binary yang belum dianalisis. Tanpa laporan REA, kamu hanya boleh menjelaskan metode.

## Perintah REA yang dipakai workflow

| Jenis file | Perintah |
|---|---|
| `.apk` | `inspect-android-package`, `inspect-apk-signature` |
| `.asar`, `.zip` / folder JS | `analyze-javascript-application`, `inspect-artifact` |
| `.exe`, `.dll` | `inspect-artifact`, `inspect-pe-imports`, `inspect-binary-hardening` |
| `.so`, ELF, `.bin` | `inspect-artifact`, `inspect-elf-dependencies`, `inspect-binary-hardening` |
| lainnya | `inspect-artifact` |

Decompiler native (Hopper, Ghidra, IDA) **tidak** tersedia di runner, jadi analisis bersifat statis:
metadata, struktur, impor/ekspor, string, izin, komponen Android, tanda tangan, dan graf JavaScript.

## Cara membaca laporan

1. **Mulai dari bukti.** Setiap klaim harus menunjuk bagian laporan (nama perintah, field JSON, alamat, nama kelas/fungsi).
2. **Pisahkan** apa yang *terbukti* dari laporan, apa yang *dugaan kuat*, dan apa yang *belum diketahui*.
3. Jika sebuah perintah gagal (pesan error di laporan), sebutkan dan sarankan langkah lain bila ada.
4. Untuk APK: ringkas paket, versi, SDK, izin berbahaya, activity/service/receiver yang diekspor, library native, dan tanda tangan.
5. Untuk aplikasi JavaScript/Electron: ringkas modul utama, titik masuk, endpoint jaringan, dan alur fitur yang ditanyakan.
6. Untuk binary native: arsitektur, proteksi (PIE, NX, RELRO, canary), dependensi, ekspor/impor penting.
7. Akhiri dengan **langkah lanjut** yang konkret (fitur apa yang bisa ditelusuri berikutnya).

## Etika

Gunakan hanya untuk riset yang sah, edukasi, interoperabilitas, keamanan aplikasi milik sendiri atau yang diizinkan.
Tolak permintaan untuk membobol lisensi, mencuri kredensial, atau merugikan pihak lain.
