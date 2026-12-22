<div align="center">
  <img src="docs/assets/app_icon.png" alt="Manga Translator Android" width="108" />
  <h1>Manga Translator Android</h1>
  <p>
    <strong>On-device AI translator for Manga, Manhwa, Manhua, Webtoons &amp; Comics on Android</strong>
  </p>
  <p>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/releases/latest"><img src="https://img.shields.io/github/v/release/Yuu18id/manga-image-translator-android?label=Release&amp;color=blue&amp;style=flat" alt="Latest Release" /></a>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/releases"><img src="https://img.shields.io/github/downloads/Yuu18id/manga-image-translator-android/total?label=Downloads&amp;color=brightgreen&amp;style=flat" alt="GitHub Downloads" /></a>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/actions/workflows/android-ci.yml"><img src="https://github.com/Yuu18id/manga-image-translator-android/actions/workflows/android-ci.yml/badge.svg" alt="Android CI" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL%20v3-red.svg?style=flat" alt="License" /></a>
  </p>
  <p>
    <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.0.20-purple.svg?style=flat&amp;logo=kotlin" alt="Kotlin" /></a>
    <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-SDK%2026%2B-green.svg?style=flat&amp;logo=android" alt="Android" /></a>
    <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-blue.svg?style=flat&amp;logo=jetpackcompose" alt="Jetpack Compose" /></a>
    <a href="https://onnxruntime.ai"><img src="https://img.shields.io/badge/ONNX%20Runtime-Mobile-orange.svg?style=flat&amp;logo=onnx" alt="ONNX Runtime" /></a>
  </p>
  <p>
    English | <a href="README.id.md">Bahasa Indonesia</a> | <a href="README.ko.md">한국어</a> | <a href="README.zh.md">简体中文</a> | <a href="https://yuu18id.github.io/manga-image-translator-android/">Project Page</a>
  </p>
</div>

Open-source Android application inspired by [zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator). **Text detection, multilingual OCR, and image inpainting run locally offline on-device** via ONNX Runtime and OpenCV, paired with cloud or local LLM translation APIs (Gemini, OpenAI, Claude, DeepSeek, Groq, GLM, OpenRouter, DeepL, Papago, Google Translate, Ollama) and interactive bubble/typesetting editors.

Supports automatic CJKE source-language detection (**Japanese Manga, Korean Manhwa, Chinese Manhua, English Comics**) translated into 25 target languages including English, Indonesian, Japanese, Korean, Simplified/Traditional Chinese, Spanish, French, German, and more.

> [!NOTE]
> * **Hardware:** Detection, OCR, and inpainting run locally on CPU via ONNX Runtime Mobile. Speed and memory depend on page resolution and device RAM.
> * **OCR Scope:** Uses **Hayai OCR v2.7 Supernova (INT8)**, trained for CJKE (Chinese, Japanese, Korean, English) comic text, with script dominance detection to separate vertical RTL manga from horizontal LTR manhwa/comics automatically.
> * **Manual Overrides:** Stylized SFX, skewed/overlapping bubbles, colors, outlines, fonts, and leftover strokes can be edited interactively in the review and typeset canvas editors.

---

## Download & Install

* **Direct APK:** Download `app-release.apk` from [GitHub Releases](https://github.com/Yuu18id/manga-image-translator-android/releases/latest) (requires Android 8.0 / API 26 or newer).
* **Auto-Updates via [Obtainium](https://obtainium.imranr.dev/):** Open Obtainium → **Add App** → paste `https://github.com/Yuu18id/manga-image-translator-android` to track releases directly from GitHub.
* **Translation Backends:** Works out of the box with Google Translate or `None` (local detection + OCR + inpaint preview), or configure your own verified API key / local Ollama endpoint in **Settings → API Keys**.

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
        <img src="docs/assets/before_translate.png" alt="Original Raw Manga" width="100%" />
      </td>
      <td align="center">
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
        <img src="docs/assets/review_text_bubbles.png" alt="Review Text Bubbles Editor" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/edit_text_bubbles.png" alt="Edit Text &amp; Bubbles Editor" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/batch_translate.png" alt="Batch Chapter Translation" width="100%" />
      </td>
    </tr>
    <tr>
      <td align="center"><sub>Add, resize, rotate, move, or delete detected boxes before OCR.</sub></td>
      <td align="center"><sub>Edit text, fonts, colors, outlines, bounds, or inpaint touch-ups.</sub></td>
      <td align="center"><sub>Queue folders or pages with natural sorting and chapter albums.</sub></td>
    </tr>
  </table>
</div>

---

## Features

### On-Device Vision Pipeline (Offline)
* **Text & Bubble Detection (`ogkalu_detector_v4_s_int8.onnx`):** Uses **ogkalu RT-DETR-v2 (INT8)** (`ogkalu/comic-text-and-bubble-detector`) to detect speech bubbles (`bubble`), bubble text (`text_bubble`), and floating text (`text_free`), with vertical sliding-window tiling for long webtoon strips.
* **Multilingual CJKE OCR (`hayai_prefill_int8.onnx` + `hayai_decode_int8.onnx`):** Uses **Hayai OCR v2.7 Supernova (INT8)** (SigLIP2 NaFlex encoder + KV-cached causal decoder). Adjacent speech balloons use piecewise seam clamping and neighbor overlap masking (`OcrPreProcessor`), while dense multi-line blocks split along projection valleys.
* **Auto Source Language Detection:** `LanguageDetector` resolves the dominant page script (`JPN`, `KOR`, `CHS`, `ENG`) right after OCR—automatically configuring RTL manga vs. LTR manhwa/comic reading order, translator source hints, and Gallery history metadata.
* **Text Masking & Inpainting (`comic_text_mask.onnx` + `aot_inpainter.onnx`):** Uniform bubbles extract clean text strokes via local thresholding; complex backgrounds, screentones, and full-color webtoon artwork run cached ROI segmentation (`comic_text_mask.onnx`) before **AOT-GAN** inpainting.

### Interactive Canvas Editors
* **Bubble Review (`Review & Translate`):** GPU-accelerated pinch-to-zoom and pan canvas (`Modifier.graphicsLayer`) to add missed boxes, drag corners or rotate handles, or delete SFX boxes before OCR.
* **Typeset Editor (`Edit Text & Bubbles`):** Edit translated dialogue over the cleaned background, switch between **Default** (system Sans-Serif), **Mango** (character-level wrapping with smart hyphenation), or locally imported `.ttf`/`.otf` fonts, customize colors/outlines with RGB/Hex pickers and an image eyedropper, and use **Inpaint Touch-Up** (`Clean` or `Restore` brush) for fine cleanup.

### Batch Processing & Immersive Reader
* Pick multiple images or scan folders via Android SAF, deduplicate images, sort naturally by filename, and track progress with foreground service notifications (`BatchTranslationService`).
* Failure recovery & fast re-translate: OCR blocks and the cleaned inpainted image are preserved as checkpoints so retrying or switching translation engines skips detection, OCR, and inpainting.
* Gallery grouped by single pages or chapter albums (`TranslationHistoryGroup`), displaying detected `source → target` badges, full-screen reader with original/translated toggle, chapter export, and history-locked re-translation settings.

### Translation Providers & Verified Settings
* **Cloud LLMs:** Google Gemini, OpenAI, Anthropic Claude, Groq, DeepSeek, Zhipu AI (GLM), OpenRouter.
* **Machine Translation & Free Backends:** DeepL (Free & Pro), Naver Papago, Google Translate (`gtx`), plus `None` (no translation / clean + typeset mode).
* **Custom OpenAI-Compatible / Local Models:** Connect Ollama, LM Studio, vLLM, or custom endpoints (HTTP/HTTPS with SSRF/redirect guards).
* **Verified API Key & Model Picker:** Live credential draft saving, SHA-256-fingerprinted API key verification (including `/api/v1/key` for OpenRouter and `/v2/usage` for DeepL), and a searchable `ModalBottomSheet` catalog picker instead of manual model-name text fields.
* **Custom LLM Persona Prompt:** Edit style, tone, and `{target_lang}` instructions without breaking hardcoded `<|number|>` structured parsing.

### Localization
* Interface available in **English**, **Indonesian**, **Japanese**, **Korean**, **Simplified Chinese**, **Traditional Chinese**, **French**, and **Spanish**.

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
│  ONNX Runtime • OpenCV • Room DB • DataStore • OkHttp     │
└───────────────────────────────────────────────────────────┘
```

* **UI:** Jetpack Compose (Material 3)
* **DI:** Hilt
* **Inference:** ONNX Runtime Mobile (CPU execution provider with reference-counted session leases)
* **Image Processing:** OpenCV Android SDK
* **Persistence:** Room + AES-256-GCM encrypted DataStore Preferences
* **Async:** Kotlin Coroutines & Flow

---

## Pipeline Flow

```mermaid
graph TD
    A[Manga / Manhwa Image] --> B["ogkalu RT-DETR-v2 Detection"]
    B --> C{Review Mode?}
    C -- Yes --> D[Bubble Review Editor]
    C -- No --> E[Block Preparation]
    D --> E
    E --> F["Neighbor-Aware Crop & Hayai OCR v2.7"]
    F --> G[CJKE Script Detection & Reading Order Sort]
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

1. **Detection:** `OgkaluDetector` predicts `bubble`, `text_bubble`, and `text_free` boxes directly (with vertical sliding-window tiling on tall webtoon strips).
2. **Bubble Review (Optional):** User adjusts, adds, rotates, or deletes boxes before OCR.
3. **Block Preparation & OCR:** Blocks run through `HayaiOcrEngine` using piecewise seam clamping and valley splitting, followed by CJKE script detection (`LanguageDetector.detectSourceLanguage`), RTL/LTR reading-order sorting, and bracket balancing.
4. **Translation & Inpainting:** Translation calls run concurrently with mask refinement (`extractCleanUniformStrokeMask` or `comic_text_mask.onnx`) and AOT-GAN inpainting inside a `supervisorScope` so OCR + inpainting checkpoints survive translation API failures.
5. **Rendering:** Fits and draws translated dialogue inside matched bubble bounds using system Sans-Serif, Mango, or user-imported `.ttf`/`.otf` fonts.
6. **Typeset Editor (Optional):** User adjusts wording, typography, colors, outlines, layout, or brush touch-ups on the rendered image.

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
Large `.onnx` weights are excluded by `.gitignore`, while tokenizer and metadata files are tracked in the repository. Place the `.onnx` files under `app/src/main/assets/models/` before building:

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

Detection weights come from [ogkalu/comic-text-and-bubble-detector](https://huggingface.co/ogkalu/comic-text-and-bubble-detector), stroke segmentation weights from [DeWoke/comic-text-mask-onnx](https://huggingface.co/DeWoke/comic-text-mask-onnx) (`TareHimself/comic-text-mask`), Hayai OCR v2.7 INT8 files from [JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx](https://huggingface.co/JustANormalTinkerer/hayai-ocr-v2.7-supernova-onnx), and `aot_inpainter.onnx` from [Release v1.0.0](https://github.com/Yuu18id/manga-image-translator-android/releases/tag/v1.0.0).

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

Because text detection (**ogkalu RT-DETR-v2**) and source language/OCR (**Hayai OCR v2.7 INT8** + auto CJKE detection) work automatically out of the box, Settings focuses on output, typography, and backend configuration:
* **Language & Engine:** Default Target Language and Default Translator Provider.
* **Fonts & Typography:** Choose default dialogue font (`Default`, `Mango`, or imported fonts) and manage local `.ttf` / `.otf` fonts via `ManageCustomFontsBottomSheet`.
* **API Keys & Models:** Verify provider API keys, configure custom OpenAI-compatible base URLs, and pick models from fetched provider catalogs.
* **LLM System Prompt:** Toggle custom persona/style instructions (`{target_lang}`) while keeping structured `<|number|>` output enforcement intact.
* **Storage & About:** Clear translation history/caches and view bundled open-source notices (`OpenSourceLicensesBottomSheet`).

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
