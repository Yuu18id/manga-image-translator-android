<div align="center">
  <img src="docs/assets/app_icon.png" alt="Manga Translator Android" width="108" />
  <h1>Manga Translator Android</h1>
  <p>
    <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.0.0-purple.svg?style=flat&logo=kotlin" alt="Kotlin" /></a>
    <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-SDK%2026%2B-green.svg?style=flat&logo=android" alt="Android" /></a>
    <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-blue.svg?style=flat&logo=jetpackcompose" alt="Jetpack Compose" /></a>
    <a href="https://onnxruntime.ai"><img src="https://img.shields.io/badge/ONNX%20Runtime-Mobile-orange.svg?style=flat&logo=onnx" alt="ONNX Runtime" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL%20v3-red.svg?style=flat" alt="License" /></a>
  </p>
</div>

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
      <td align="center"><sub>Edit text, fonts, colors, outlines, box bounds, or brush touch-ups.</sub></td>
      <td align="center"><sub>Queue multiple pages with filename sorting and chapter grouping.</sub></td>
    </tr>
  </table>
</div>

---

## Features

### On-Device Vision Pipeline
* **Text & Bubble Detection (`ogkalu_detector_v4_s_int8.onnx`):** Uses **ogkalu RT-DETR-v2 (INT8)** (`ogkalu/comic-text-and-bubble-detector`) to detect speech bubbles (`bubble`), bubble text (`text_bubble`), and floating text (`text_free`).
* **OCR (`hayai_prefill_int8.onnx` + `hayai_decode_int8.onnx`):** Uses **Hayai OCR v2.7 Supernova (INT8)** (SigLIP2 NaFlex encoder + KV-cached causal decoder). Adjacent or merged speech balloons use neighbor-aware crop clamping and overlap masking so neighboring columns don't bleed into the crop, while dense multi-line blocks split along projection valleys using adaptive 384px patch decoding.
* **Text Masking & Inpainting (`comic_text_mask.onnx` + `aot_inpainter.onnx`):** Uniform bubbles extract text strokes directly via local intensity thresholding; textured backgrounds, screentones, and full-color CG artwork fall back to lazy ROI pixel segmentation (`comic_text_mask.onnx`) before AOT-GAN erases the strokes.

### Interactive Editors
* **Bubble Review (`Review & Translate`):** Pinch-to-zoom and pan canvas to add missed boxes, drag corners or rotate handles to adjust boxes, or delete false detections (such as SFX) prior to OCR.
* **Typeset Editor (`Edit Text & Bubbles`):** Edit translated text directly over the inpainted image, choose between **Default** (system Sans-Serif), **Mango** (character-level wrapping), or locally imported `.ttf`/`.otf` fonts, customize text/background/outline colors with RGB/Hex sliders and image eyedropper, toggle bold/italic/case/outlines per block, add or resize/rotate boxes, and switch to **Inpaint Touch-Up** (`Clean` or `Restore`) to brush out leftover artifacts at high zoom.

### Batch Processing & Gallery
* Select multiple pages from storage or pick a folder via SAF, deduplicate images, sort naturally by filename, and default to unique sequential batch names (`Batch #1`, `Batch #2`, ...).
* Sequential chapter translation with per-stage progress notifications via foreground service.
* Built-in failure recovery: if a translation API call fails (timeout, rate limit, or content filter), OCR blocks and the inpainted background are kept (in memory for single pages, temporary cache for batch) so retrying or switching providers skips detection, OCR, and inpainting.
* View results grouped by chapter or individual pages with immersive single-tap fullscreen (hiding system bars alongside reader controls), quick **Edit & Re-Translate** FAB, original vs. translated toggle, batch delete, gallery export, and re-translation with another engine or target language.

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
    A[Manga Image] --> B["ogkalu RT-DETR-v2 Detection"]
    B --> C{Review Mode?}
    C -- Yes --> D[Bubble Review Editor]
    C -- No --> E[Block Preparation]
    D --> E
    E --> F["Neighbor-Aware Crop & Hayai OCR v2.7"]
    F --> G[Reading Order Sort & Bracket Balance]
    G --> H[Translation Provider]
    G --> I["Mask Refinement (Uniform / comic_text_mask)"]
    I --> J[AOT-GAN Inpainting]
    H --> K[Canvas Text Renderer]
    J --> K
    K --> L{Manual Edit?}
    L -- Yes --> M[Typeset Editor]
    L -- No --> N[Output Image]
    M --> N
```

1. **Detection:** `OgkaluDetector` predicts `bubble`, `text_bubble`, and `text_free` boxes directly (with vertical sliding-window tiling on tall strips).
2. **Bubble Review (Optional):** User adjusts, adds, rotates, or deletes boxes before OCR.
3. **Block Preparation & OCR:** Blocks go directly to `HayaiOcrEngine`, using neighbor-aware crop clamping/masking on adjacent bubbles and projection splitting on dense blocks, followed by reading-order sorting and bracket balancing.
4. **Translation & Inpainting:** Translation API calls run concurrently with mask refinement (`extractCleanUniformStrokeMask` or `comic_text_mask.onnx` for complex backgrounds) and AOT-GAN inpainting. On translation failure, OCR results and the inpainted layer are kept for retry.
5. **Rendering:** Fits and draws text inside matched bubble bounds (or detected text bounds) using the system default, Mango, or a user-imported font.
6. **Typeset Editor (Optional):** User adjusts wording, colors, outlines, layout, or inpaint touch-ups on the rendered result.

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
│   ├── Mango.otf                        # Bundled stylized comic font
│   └── YourHighschoolCrush-Regular.otf  # Glyph fallback for Mango symbols
└── models/
    ├── ogkalu_detector_v4_s_int8.onnx   # ogkalu RT-DETR-v2 detector (INT8)
    ├── comic_text_mask.onnx             # Lazy ROI stroke segmentation model
    ├── aot_inpainter.onnx               # AOT-GAN inpainting
    ├── hayai_prefill_int8.onnx          # Hayai OCR v2.7 NaFlex encoder (INT8)
    ├── hayai_decode_int8.onnx           # Hayai OCR v2.7 KV-cached decoder (INT8)
    ├── hayai_onnx_config.json           # Model & token ID metadata
    ├── hayai_pos_embedding.npy          # NaFlex positional embedding grid
    └── hayai_tokenizer.json             # Tokenizer vocabulary & merges
```

User-imported `.ttf` / `.otf` fonts are stored separately in local app storage (`filesDir/custom_fonts/`) and are not bundled into the APK.

Detection weights come from [ogkalu/comic-text-and-bubble-detector](https://huggingface.co/ogkalu/comic-text-and-bubble-detector), stroke segmentation weights from [DeWoke/comic-text-mask-onnx](https://huggingface.co/DeWoke/comic-text-mask-onnx) (`TareHimself/comic-text-mask`), Hayai OCR v2.7 INT8 files from [JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx), and the AOT-GAN inpainting ONNX model (`aot_inpainter.onnx`) from [Release v1.0.0](https://github.com/Yuu18id/manga-image-translator-android/releases/tag/v1.0.0).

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

Text detection (**ogkalu RT-DETR-v2**) and OCR (**Hayai OCR v2.7 INT8**) are fixed built-in engines, so Settings exposes translation, typography, and storage options:
* **Default Target Language:** Default output language for translations.
* **Default Translator Provider:** Translation backend used for new jobs.
* **Fonts & Typography:** Choose the default dialogue font (system Sans-Serif, Mango, or an imported font) and import/remove local `.ttf` / `.otf` font files.
* **API Keys & Base URLs:** Credentials and endpoints for each provider.
* **LLM System Prompt:** Custom system prompt toggle and template editor (`{target_lang}`).
* **Storage:** Clear saved translation history and cached images.

---

## Acknowledgements

* [zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator) — original project architecture and pipeline.
* [JustANormalTinkerer/hayai-ocr-v2.7-supernova](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova) ([ONNX weights](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx)) — Hayai OCR v2.7 Supernova model.
* [ogkalu/comic-text-and-bubble-detector](https://huggingface.co/ogkalu/comic-text-and-bubble-detector) — RT-DETR-v2 comic text and speech bubble detector.
* [TareHimself/comic-text-mask](https://huggingface.co/TareHimself/comic-text-mask) ([ONNX](https://huggingface.co/DeWoke/comic-text-mask-onnx)) — pixel-level text stroke segmentation model.
* [researchmm/AOT-GAN-for-Inpainting](https://github.com/researchmm/AOT-GAN-for-Inpainting) — AOT-GAN inpainting model.
* *Mango* and *YourHighschoolCrush* bundled fonts.

---

## License

Licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE) for details.

Third-party model weights, bundled fonts, and runtime library notices (with full license texts) are documented in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and bundled inside the APK under `app/src/main/assets/licenses/` (viewable in-app under **Settings → About → Open Source Licenses**).
