# Manga Translator Android

[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.0-purple.svg?style=flat&logo=kotlin)](https://kotlinlang.org)
[![Android](https://img.shields.io/badge/Android-SDK%2026%2B-green.svg?style=flat&logo=android)](https://developer.android.com)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-blue.svg?style=flat&logo=jetpackcompose)](https://developer.android.com/jetpack/compose)
[![ONNX Runtime](https://img.shields.io/badge/ONNX%20Runtime-Mobile-orange.svg?style=flat&logo=onnx)](https://onnxruntime.ai)
[![License](https://img.shields.io/badge/License-GPL%20v3-red.svg?style=flat)](LICENSE)

Android application inspired by [zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator). Text detection, OCR, and image inpainting run locally on-device via ONNX Runtime and OpenCV, paired with configurable translation APIs and manual bubble/typesetting editors.

Designed for comics in CJK and English (Japanese, Chinese, Korean, English) translated into English, Indonesian, and other supported target languages.

> [!NOTE]
> * **Hardware:** Detection, OCR, and inpainting run on CPU via ONNX Runtime. Processing time and memory usage depend on page resolution and device RAM.
> * **OCR Scope:** Uses **Hayai OCR v2.7 Supernova (INT8)**, trained for CJK + English comic text. Scripts outside CJK/Latin are not targeted.
> * **Manual Overrides:** Stylized sound effects (SFX), heavily skewed/overlapping text, or low-resolution scans can be adjusted in the bubble review and typeset editors.

---

## Showcase

### Before & After Translation

<div align="center">
  <table>
    <tr>
      <th align="center" width="50%">Raw</th>
      <th align="center" width="50%">Translated</th>
    </tr>
    <tr>
      <td align="center">
        <!-- Place raw manga sample image at docs/assets/before_translate.png -->
        <img src="docs/assets/before_translate.png" alt="Original Raw Manga" width="100%" />
      </td>
      <td align="center">
        <!-- Place translated output image at docs/assets/after_translate.png -->
        <img src="docs/assets/after_translate.png" alt="Translated Manga Page" width="100%" />
      </td>
    </tr>
  </table>
</div>

### Editors & Batch Mode

<div align="center">
  <table>
    <tr>
      <th align="center" width="33.3%">Bubble Review</th>
      <th align="center" width="33.3%">Typeset Editor</th>
      <th align="center" width="33.3%">Batch Translation</th>
    </tr>
    <tr>
      <td align="center">
        <!-- Place screenshot at docs/assets/review_text_bubbles.png -->
        <img src="docs/assets/review_text_bubbles.png" alt="Review Text Bubbles Editor" width="100%" />
      </td>
      <td align="center">
        <!-- Place screenshot at docs/assets/edit_text_bubbles.png -->
        <img src="docs/assets/edit_text_bubbles.png" alt="Edit Text & Bubbles Editor" width="100%" />
      </td>
      <td align="center">
        <!-- Place screenshot at docs/assets/batch_translate.png -->
        <img src="docs/assets/batch_translate.png" alt="Batch Chapter Translation" width="100%" />
      </td>
    </tr>
    <tr>
      <td align="center"><sub>Add, resize, move, or delete detected text boxes before OCR.</sub></td>
      <td align="center"><sub>Edit translated text, font family, size, alignment, and box bounds.</sub></td>
      <td align="center"><sub>Queue multiple pages with filename sorting and chapter grouping.</sub></td>
    </tr>
  </table>
</div>

---

## Features

### On-Device Vision Pipeline
* **Text Detection (`ctd_detector.onnx`):** Comic Text Detector (CTD) segments text regions and produces textline boxes plus an inpainting mask.
* **OCR (`hayai_prefill_int8.onnx` + `hayai_decode_int8.onnx`):** Uses **Hayai OCR v2.7 Supernova (INT8)** as the sole built-in OCR engine (SigLIP2 NaFlex visual prefill encoder + KV-cached 12-layer causal GQA decoder). Textlines are grouped into speech bubbles first so each bubble is decoded in one pass, with line-by-line fallback for large dense multi-column blocks.
* **Inpainting (`aot_inpainter.onnx`):** AOT-GAN erases detected text strokes to produce a clean background layer before rendering.

### Interactive Editors
* **Bubble Review (`Review & Translate`):** Pinch-to-zoom and pan canvas to add missed boxes, drag corners to resize, or delete false detections (such as SFX) prior to OCR.
* **Typeset Editor (`Customize Comic Text`):** Edit translated strings directly on top of the inpainted image, switch fonts (**Wild Words** or **Badaboom BB**), toggle bold/italic, adjust alignment and font size, reposition boxes, and save updates back to local storage.

### Batch Processing & Gallery
* Select multiple pages from storage or gallery and sort by filename.
* Sequential chapter translation with per-stage progress reporting.
* View results grouped by chapter or individual pages, toggle original vs. translated view, batch delete, share/export to gallery, and re-translate using another provider without re-running detection, OCR, or inpainting.

### Translation Providers
* **Supported APIs:** Claude, GLM, DeepL, Google Gemini, OpenAI, DeepSeek, Groq, OpenRouter, Naver Papago, and custom OpenAI-compatible endpoints.
* Local storage for API keys and optional custom LLM system prompts with `{target_lang}` placeholder support.

### Localization
* Interface strings available in English (default), Indonesian, Japanese, and Simplified Chinese.

---

## Architecture

Follows a layered MVVM + Clean Architecture layout:

```text
┌───────────────────────────────────────────────────────────┐
│                    Presentation Layer                     │
│  Jetpack Compose • Material 3 • Navigation • ViewModels   │
│  Canvas Editors (Bubble Detection & Typeset Rendering)    │
└─────────────────────────────┬─────────────────────────────┘
                              │
┌─────────────────────────────▼─────────────────────────────┐
│                       Domain Layer                        │
│   UseCases • Repository Interfaces • Pipeline Models      │
└─────────────────────────────┬─────────────────────────────┘
                              │
┌─────────────────────────────▼─────────────────────────────┐
│                        Data Layer                         │
│  ONNX Runtime • OpenCV • Room DB • DataStore • Retrofit   │
└───────────────────────────────────────────────────────────┘
```

* **UI:** Jetpack Compose (Material 3)
* **DI:** Hilt
* **Inference:** ONNX Runtime Mobile (CPU execution provider)
* **Image Processing:** OpenCV Android SDK
* **Persistence:** Room + DataStore Preferences
* **Async:** Kotlin Coroutines & Flow

---

## Pipeline Flow

```mermaid
graph TD
    A[Manga Image] --> B[CTD Text Detection]
    B --> C{Review Mode?}
    C -- Yes --> D[Bubble Review Editor]
    C -- No --> E[Merge Textlines into Blocks]
    D --> E
    E --> F["Hayai OCR v2.7 (INT8)"]
    F --> G[Reading Order Sort & Bracket Balance]
    G --> H[Translation Provider]
    G --> I[AOT-GAN Inpainting]
    H --> J[Canvas Text Renderer]
    I --> J
    J --> K{Manual Edit?}
    K -- Yes --> L[Typeset Editor]
    K -- No --> M[Output Image]
    L --> M
```

1. **Detection:** CTD generates textline bounding polygons and a segmentation mask.
2. **Bubble Review (Optional):** User edits or filters boxes before grouping.
3. **Textline Merging:** Groups nearby textlines into speech-bubble `TextBlock`s.
4. **OCR:** `HayaiOcrEngine` decodes each bubble block (or individual lines for dense blocks), then applies reading-order sorting and bracket balancing.
5. **Translation & Inpainting:** Translation API calls and AOT-GAN inpainting run concurrently after OCR finishes.
6. **Rendering:** Wraps text inside each block's bounds and draws strokes/fills with *CC Wild Words Roman* or *Badaboom BB*.
7. **Typeset Editor (Optional):** User adjusts wording, layout, or typography on the rendered result.

---

## Build & Setup

### Prerequisites
* Android Studio Ladybug (2024.2.1+) or newer
* JDK 17 or JDK 21
* Android SDK 35 (`minSdk = 26`, `targetSdk = 35`)

### 1. Clone Repository
```bash
git clone https://github.com/Yuu18id/manga-image-translator-android.git
cd manga-image-translator-android
```

### 2. Model Assets
The `.onnx` weights are excluded by `.gitignore` due to file size, while the tokenizer and metadata files are included in the repository. Place the `.onnx` files in `app/src/main/assets/models/` before building (kept uncompressed in the APK via `noCompress` in `app/build.gradle.kts`, then extracted to `filesDir/models/` on first use):

```text
app/src/main/assets/
├── fonts/
│   ├── cc-wild-words-roman.ttf   # Default dialogue font
│   └── BADABB__.TTF              # Action / shouting font
└── models/
    ├── ctd_detector.onnx         # Comic Text Detector (FP32)
    ├── aot_inpainter.onnx        # AOT-GAN Inpainting (FP32)
    ├── hayai_prefill_int8.onnx   # Hayai OCR v2.7 NaFlex encoder (INT8)
    ├── hayai_decode_int8.onnx    # Hayai OCR v2.7 KV-cached decoder (INT8)
    ├── hayai_onnx_config.json    # Model & token ID metadata
    ├── hayai_pos_embedding.npy   # NaFlex positional embedding grid
    └── hayai_tokenizer.json      # Tokenizer vocabulary & merges
```

Hayai OCR v2.7 INT8 files come from [JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx). Helper scripts for exporting CTD and AOT models live under `models/`.

### 3. Build & Test
```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build release APK
./gradlew assembleRelease
```

APK outputs:
* Debug: `app/build/outputs/apk/debug/app-debug.apk`
* Release: `app/build/outputs/apk/release/app-release.apk`

---

## Settings

OCR runs exclusively with the built-in **Hayai OCR v2.7 (INT8)** engine, so there is no OCR model selector in Settings. Configurable options in **Settings**:
* **Default Target Language:** Default output language for translations.
* **Default Translator Provider:** Translation backend used for new jobs.
* **API Keys & Base URLs:** Credentials and endpoints for each provider.
* **LLM System Prompt:** Custom system prompt toggle and template editor (`{target_lang}`).
* **Storage:** Clear saved translation history and cached images.

---

## Acknowledgements

* [zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator) — original project architecture and pipeline.
* [JustANormalTinkerer/hayai-ocr-v2.7-supernova](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova) ([ONNX weights](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx)) — Hayai OCR v2.7 Supernova model.
* [dmMaze/ComicTextDetector](https://github.com/dmMaze/ComicTextDetector) — Comic Text Detector (CTD).
* [researchmm/AOT-GAN-for-Inpainting](https://github.com/researchmm/AOT-GAN-for-Inpainting) — AOT-GAN inpainting model.
* *CC Wild Words Roman* and *Badaboom BB* fonts.

---

## License

Licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE) for details.
