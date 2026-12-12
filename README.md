# Lumi Assistant ✨

Aplikasi Android untuk chat dengan AI dari provider API kamu sendiri (OpenRouter, SinarCloud, dan semua provider yang kompatibel OpenAI).

## Fitur
- **Solo**: chat dengan 1 model.
- **Team**: 2–10 model dengan role (Conductor, Scout, Forge, Prism, Bolt, Harbor, Scribe, Lens, Probe, Sentinel). Conductor membagi tugas, anggota bekerja paralel, Conductor menyatukan jawaban. Preset tim & model cadangan.
- Deteksi effort/reasoning otomatis, tampilan proses berpikir ("Lihat lebih banyak"), statistik token: input, output, reasoning, cache, TPS, TTFT, biaya.
- Lampiran gambar & file tanpa batas ukuran (dengan peringatan bila model tidak mampu).
- Rangkuman otomatis saat percakapan panjang (hemat token) dengan model perangkum khusus.
- Gambar & proyek hasil AI tidak terunduh otomatis — tersimpan ke `/Download/LumiAssistant` saat kamu menekan Unduh.
- GitHub: login Device Flow, satu repo publik per proyek, build APK di GitHub Actions, notifikasi saat build selesai, repo ikut terhapus saat percakapan dihapus.
- Skill dari URL GitHub (SKILL.md). Skill bisa membawa `lumi-workflow.yml` agar dijalankan di GitHub Actions — contoh: [`skills/rea`](skills/rea).

## Unduh
APK terbaru ada di halaman [Releases](../../releases/latest). Setiap push ke `main` membangun APK baru secara otomatis.

## Login GitHub
Buat OAuth App sekali di GitHub → Settings → Developer settings → OAuth Apps, centang **Enable Device Flow**, lalu
isi Client ID di Pengaturan Lumi (atau simpan sebagai repository variable `LUMI_GITHUB_CLIENT_ID` agar tertanam di APK).
