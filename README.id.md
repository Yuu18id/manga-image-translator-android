<div align="center">
  <img src="docs/assets/app_icon.png" alt="Manga Translator Android" width="108" />
  <h1>Manga Translator Android</h1>
  <p>
    <strong>Aplikasi Android Open-Source Penerjemah Manga, Manhwa, Manhua, Webtoon &amp; Komik dengan AI On-Device</strong>
  </p>
  <p>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/releases/latest"><img src="https://img.shields.io/github/v/release/Yuu18id/manga-image-translator-android?label=Release&amp;color=blue&amp;style=flat" alt="Latest Release" /></a>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/releases"><img src="https://img.shields.io/github/downloads/Yuu18id/manga-image-translator-android/total?label=Downloads&amp;color=brightgreen&amp;style=flat" alt="GitHub Downloads" /></a>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/actions/workflows/android-ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/Yuu18id/manga-image-translator-android/android-ci.yml?label=CI&amp;style=flat" alt="Android CI" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL%20v3-red.svg?style=flat" alt="License" /></a>
  </p>
  <p>
    <a href="README.md">English</a> | Bahasa Indonesia | <a href="README.ko.md">한국어</a> | <a href="README.zh.md">简体中文</a> | <a href="https://yuu18id.github.io/manga-image-translator-android/">Halaman Proyek</a>
  </p>
</div>

Aplikasi Android open-source yang terinspirasi dari [zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator). **Deteksi teks/balon dialog, OCR multibahasa, dan penghapusan teks (inpainting) berjalan langsung secara offline di perangkat** menggunakan ONNX Runtime dan OpenCV, dipadukan dengan berbagai penyedia terjemahan AI maupun lokal (Gemini, OpenAI, Claude, DeepSeek, Groq, GLM, OpenRouter, DeepL, Papago, Google Translate, serta Ollama / endpoint kustom).

Mendukung deteksi otomatis bahasa sumber CJKE (**Manga Jepang, Manhwa Korea, Manhua China, Komik Inggris**) ke 25 bahasa tujuan termasuk **Bahasa Indonesia**, Inggris, Jepang, Korea, Mandarin, dan lainnya.

> [!NOTE]
> * **Performa Perangkat:** Deteksi, OCR, dan inpainting berjalan di CPU melalui ONNX Runtime Mobile; kecepatan bergantung pada resolusi halaman dan RAM perangkat.
> * **Cakupan OCR:** Memakai **Hayai OCR v2.7 Supernova (INT8)** untuk teks komik CJK + Inggris, dengan deteksi dominansi skrip otomatis agar urutan baca RTL (manga) dan LTR (manhwa/komik barat) tertangani otomatis.
> * **Editor Manual:** Efek suara bergaya (SFX), balon miring/bertumpuk, warna teks, font, dan sisa goresan dapat disempurnakan langsung lewat editor Review & Typeset.

---

## Unduh & Instalasi

* **Unduh APK Langsung:** Ambil `app-release.apk` dari halaman [GitHub Releases](https://github.com/Yuu18id/manga-image-translator-android/releases/latest) (memerlukan Android 8.0 / API 26 ke atas).
* **Update Otomatis via [Obtainium](https://obtainium.imranr.dev/):** Buka Obtainium → **Add App** → tempel URL `https://github.com/Yuu18id/manga-image-translator-android` untuk melacak rilis langsung dari GitHub.
* **Mesin Penerjemah:** Bisa langsung digunakan memakai Google Translate gratis atau mode `None` (pratinjau bersih tanpa teks), maupun memakai API key terverifikasi dan model lokal Ollama di **Pengaturan → Kunci API**.

---

## Pratinjau

### Sebelum & Sesudah Diterjemahkan

<div align="center">
  <table>
    <tr>
      <th align="center" width="50%">Raw</th>
      <th align="center" width="50%">Hasil Terjemahan</th>
    </tr>
    <tr>
      <td align="center">
        <img src="docs/assets/before_translate.png" alt="Halaman Komik Raw" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/after_translate.png" alt="Halaman Komik Terjemahan" width="100%" />
      </td>
    </tr>
  </table>
</div>

### Editor & Mode Batch Chapter

<div align="center">
  <table>
    <tr>
      <th align="center" width="33.3%">Review Balon Teks</th>
      <th align="center" width="33.3%">Editor Typeset</th>
      <th align="center" width="33.3%">Terjemahan Batch</th>
    </tr>
    <tr>
      <td align="center">
        <img src="docs/assets/review_text_bubbles.png" alt="Editor Review Balon Teks" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/edit_text_bubbles.png" alt="Editor Typeset dan Inpaint Brush" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/batch_translate.png" alt="Terjemahan Batch Chapter" width="100%" />
      </td>
    </tr>
    <tr>
      <td align="center"><sub>Tambah, ubah ukuran, putar, atau hapus kotak deteksi sebelum OCR.</sub></td>
      <td align="center"><sub>Edit dialog, font kustom, warna/eyedropper, outline, dan kuas sentuh inpaint.</sub></td>
      <td align="center"><sub>Antrekan folder atau banyak halaman sekaligus menjadi album chapter rapi.</sub></td>
    </tr>
  </table>
</div>

---

## Fitur Utama

* **Pipeline Visi On-Device (Offline):** Deteksi teks & gelembung (`ogkalu RT-DETR-v2` + tiling vertikal untuk strip webtoon), OCR multibahasa CJKE (`Hayai OCR v2.7 INT8`), serta segmentasi & inpainting AOT-GAN langsung di HP.
* **Auto-Detect Bahasa Sumber CJKE:** Secara otomatis membedakan komik Jepang (`JPN`), Korea (`KOR`), Mandarin (`CHS`), dan Inggris (`ENG`), mengatur arah baca (RTL vs LTR), dan mencatat label bahasa sebenarnya di Galeri (`KOR → IND`, `JPN → IND`, dll.).
* **Editor Kanvas Interaktif:** Pinch-to-zoom halus berbasis GPU layer (`Modifier.graphicsLayer`), impor font `.ttf`/`.otf` lokal, pengambil warna dari gambar (*eyedropper*), serta kuas **Inpaint Touch-Up** (`Clean` / `Restore`).
* **Pemrosesan Batch & Pemulihan Kegagalan:** Pindai seluruh folder gambar lewat SAF dengan urutan nama alami; jika API terjemahan gagal/timeout, hasil OCR dan background inpainting tetap tersimpan sebagai checkpoint untuk dicoba ulang instan.
* **Verifikasi API Key & Pemilih Model Modern:** Simpan draft otomatis tanpa harus menutup kartu, verifikasi kunci resmi (termasuk OpenRouter `/api/v1/key` & DeepL `/v2/usage`), serta pilih model dari daftar hasil fetch dalam `ModalBottomSheet`.
* **Prompt Sistem Kustom LLM:** Atur gaya bahasa terjemahan (mis. gaul/santai/formal dengan `{target_lang}`) sementara format parsing `<|number|>` dijaga tetap aman di sistem.
* **Lokalisasi UI Aplikasi:** Antarmuka tersedia dalam bahasa **Inggris**, **Indonesia**, **Jepang**, **Korea**, **Mandarin (Sederhana & Tradisional)**, **Prancis**, dan **Spanyol**.

---

## Build & Lisensi

Petunjuk lengkap arsitektur, pengunduhan bobot `.onnx` (lihat [Release v1.0.0](https://github.com/Yuu18id/manga-image-translator-android/releases/tag/v1.0.0)), kompilasi Gradle, dan lisensi pihak ketiga (**GPLv3**) tersedia di [README.md](README.md) dan [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
