# Third-Party Licenses & Notices

**Manga Translator Android** is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE) and [`app/src/main/assets/licenses/GPL-3.0.txt`](app/src/main/assets/licenses/GPL-3.0.txt).

The same notices and full license texts below are also bundled directly inside the Android APK under `app/src/main/assets/licenses/` and viewable offline in-app via **Settings → About → Open Source Licenses**.

---

## 1. On-Device ML Models (`app/src/main/assets/models/`)

> Large `.onnx` model weights are excluded from Git via [`.gitignore`](.gitignore) and placed in `app/src/main/assets/models/` when building the APK.

| Asset | Upstream Source | License | Modification / Packaging Notice |
| :--- | :--- | :--- | :--- |
| `ogkalu_detector_v4_s_int8.onnx` | [ogkalu/comic-text-and-bubble-detector](https://huggingface.co/ogkalu/comic-text-and-bubble-detector) (RT-DETR-v2 `r50vd`) | **Apache License 2.0** ([APACHE-2.0.txt](app/src/main/assets/licenses/APACHE-2.0.txt)) | Packaged as INT8-quantized ONNX model with vertical sliding-window tiling in [OgkaluDetector.kt](app/src/main/java/com/yuu18id/mangatranslator/data/ml/detection/OgkaluDetector.kt). |
| `hayai_prefill_int8.onnx`<br>`hayai_decode_int8.onnx`<br>`hayai_onnx_config.json`<br>`hayai_pos_embedding.npy`<br>`hayai_tokenizer.json` | [JustANormalTinkerer/hayai-ocr-v2.7-supernova](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova)<br>[ONNX export](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx)<br>(uses Google SigLIP 2 NaFlex encoder, Apache-2.0) | **Apache License 2.0** ([APACHE-2.0.txt](app/src/main/assets/licenses/APACHE-2.0.txt)) | Bundled as split INT8 ONNX prefill/decoder graphs with NaFlex positional embedding grid, tokenizer vocabulary, and config executed by [HayaiOcrEngine.kt](app/src/main/java/com/yuu18id/mangatranslator/data/ml/ocr/HayaiOcrEngine.kt). |
| `comic_text_mask.onnx` | [TareHimself/comic-text-mask](https://huggingface.co/TareHimself/comic-text-mask)<br>[DeWoke/comic-text-mask-onnx](https://huggingface.co/DeWoke/comic-text-mask-onnx) | **MIT License** ([MIT.txt](app/src/main/assets/licenses/MIT.txt)) | Used as ONNX ROI pixel stroke segmenter in [ComicTextMaskSegmenter.kt](app/src/main/java/com/yuu18id/mangatranslator/data/mask/ComicTextMaskSegmenter.kt). |
| `aot_inpainter.onnx` | Architecture: [researchmm/AOT-GAN-for-Inpainting](https://github.com/researchmm/AOT-GAN-for-Inpainting)<br>Checkpoint: [zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator) (`beta-0.3/inpainting.ckpt`) | **Apache License 2.0** (architecture)<br>**GPL-3.0 / MIT** (checkpoint) | Exported and wrapped from PyTorch checkpoint into a 4-channel `[mask, r, g, b]` ONNX graph (opset 17) executed by [AotInpainter.kt](app/src/main/java/com/yuu18id/mangatranslator/data/ml/inpainting/AotInpainter.kt); prebuilt ONNX binary is hosted at [Release v1.0.0](https://github.com/Yuu18id/manga-image-translator-android/releases/tag/v1.0.0) (original export scripts archived under tag [`v1.0.0`](https://github.com/Yuu18id/manga-image-translator-android/tree/v1.0.0/models)). |

---

## 2. Bundled Fonts (`app/src/main/assets/fonts/`)

| Font Asset | Author / Attribution | License & Terms |
| :--- | :--- | :--- |
| `YourHighschoolCrush-Regular.otf` | Copyright (c) 2020, Vixen (`@manko_gush`)<br>Reserved Font Name: `Your High School Crush` | **SIL Open Font License 1.1** ([OFL-1.1.txt](app/src/main/assets/licenses/OFL-1.1.txt)). May be bundled/distributed with software; may not be sold by itself. |
| `Mango.otf` | Vixen (`@manko_gush`), 2018 | Embedded OpenType copyright notice: *"Not for sale, free to use any way you want!"*. Note: due to the author's *"Not for sale"* restriction, any commercial redistribution or strict GPL-3.0 commercial distribution should seek explicit permission from the author or replace this font with an OFL/Apache/MIT alternative. |

---

## 3. Core Runtime & Third-Party Libraries

| Library | Attribution | License |
| :--- | :--- | :--- |
| Microsoft ONNX Runtime for Android (`com.microsoft.onnxruntime:onnxruntime-android`) | Copyright (c) Microsoft Corporation | **MIT License** ([MIT.txt](app/src/main/assets/licenses/MIT.txt)) |
| OpenCV for Android (`com.quickbirdstudios:opencv`, OpenCV 4.5.3.0) | Copyright (c) OpenCV team / QuickBird Studios | **Apache License 2.0** ([APACHE-2.0.txt](app/src/main/assets/licenses/APACHE-2.0.txt)) |
| AndroidX, Jetpack Compose, Material 3, Room, DataStore, Navigation, Google Material, Dagger / Hilt | Copyright (c) Google LLC / AOSP | **Apache License 2.0** ([APACHE-2.0.txt](app/src/main/assets/licenses/APACHE-2.0.txt)) |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Copyright (c) JetBrains s.r.o. | **Apache License 2.0** ([APACHE-2.0.txt](app/src/main/assets/licenses/APACHE-2.0.txt)) |
| OkHttp, Retrofit | Copyright (c) Square, Inc. | **Apache License 2.0** ([APACHE-2.0.txt](app/src/main/assets/licenses/APACHE-2.0.txt)) |
| Coil | Copyright (c) Coil Contributors | **Apache License 2.0** ([APACHE-2.0.txt](app/src/main/assets/licenses/APACHE-2.0.txt)) |

---

## 4. Bundled Full License Texts

- [`LICENSE`](LICENSE) / [`GPL-3.0.txt`](app/src/main/assets/licenses/GPL-3.0.txt) — GNU General Public License v3.0
- [`APACHE-2.0.txt`](app/src/main/assets/licenses/APACHE-2.0.txt) — Apache License, Version 2.0
- [`MIT.txt`](app/src/main/assets/licenses/MIT.txt) — MIT License
- [`OFL-1.1.txt`](app/src/main/assets/licenses/OFL-1.1.txt) — SIL Open Font License, Version 1.1
- [`THIRD_PARTY_NOTICES.txt`](app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt) — Plain-text in-APK notice file
