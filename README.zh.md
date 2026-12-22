<div align="center">
  <img src="docs/assets/app_icon.png" alt="Manga Translator Android" width="108" />
  <h1>Manga Translator Android</h1>
  <p>
    <strong>基于端侧 AI 的 Android 日漫 · 韩漫 · 国漫 · 条漫翻译应用</strong>
  </p>
  <p>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/releases/latest"><img src="https://img.shields.io/github/v/release/Yuu18id/manga-image-translator-android?label=Release&amp;color=blue&amp;style=flat" alt="Latest Release" /></a>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/releases"><img src="https://img.shields.io/github/downloads/Yuu18id/manga-image-translator-android/total?label=Downloads&amp;color=brightgreen&amp;style=flat" alt="GitHub Downloads" /></a>
    <a href="https://github.com/Yuu18id/manga-image-translator-android/actions/workflows/android-ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/Yuu18id/manga-image-translator-android/android-ci.yml?label=CI&amp;style=flat" alt="Android CI" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL%20v3-red.svg?style=flat" alt="License" /></a>
  </p>
  <p>
    <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.0.20-purple.svg?style=flat&amp;logo=kotlin" alt="Kotlin" /></a>
    <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-SDK%2026%2B-green.svg?style=flat&amp;logo=android" alt="Android" /></a>
    <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-blue.svg?style=flat&amp;logo=jetpackcompose" alt="Jetpack Compose" /></a>
    <a href="https://onnxruntime.ai"><img src="https://img.shields.io/badge/ONNX%20Runtime-Mobile-orange.svg?style=flat&amp;logo=onnx" alt="ONNX Runtime" /></a>
  </p>
  <p>
    <a href="README.md">English</a> | <a href="README.id.md">Bahasa Indonesia</a> | <a href="README.ko.md">한국어</a> | 简体中文 | <a href="https://yuu18id.github.io/manga-image-translator-android/">项目主页</a>
  </p>
</div>

灵感源自 [zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator) 的开源 Android 漫画翻译应用。**气泡与文字检测、多语言 OCR 识别及图像去字修复（Inpainting）均在本地设备离线运行**（基于 ONNX Runtime 与 OpenCV），可自由搭配云端或本地 LLM/翻译 API（Gemini、OpenAI、Claude、DeepSeek、Groq、GLM 智谱、OpenRouter、DeepL、Naver Papago、Google Translate、Ollama）以及交互式气泡校对与嵌字编辑器。

支持自动识别 CJKE 源语言（**日本漫画 Manga、韩国条漫 Manhwa、中文漫画 Manhua、英文漫画 Comics**），并翻译为简体中文、繁体中文、英语、日语、韩语、印尼语等 25 种目标语言。

> [!NOTE]
> * **设备性能说明：** 检测、OCR 与修复模型通过 ONNX Runtime Mobile 在 CPU 上本地推理，处理速度与内存占用取决于图片分辨率及设备 RAM。
> * **OCR 支持范围：** 采用 **Hayai OCR v2.7 Supernova (INT8)** 识别中日韩英（CJKE）漫画文本，并根据字符占比自动区分日漫从右到左（RTL）与条漫/美漫从左到右（LTR）的阅读顺序。
> * **手动微调：** 艺术字音效（SFX）、倾斜/重叠气泡、字体颜色描边及残留笔触，均可在审核与嵌字画布编辑器中手动调整。

---

## 下载与安装

* **直接下载 APK：** 前往 [GitHub Releases](https://github.com/Yuu18id/manga-image-translator-android/releases/latest) 下载 `app-release.apk`（需要 Android 8.0 / API 26 及以上系统）。
* **通过 [Obtainium](https://obtainium.imranr.dev/) 自动追踪更新：** 打开 Obtainium → **Add App** → 粘贴 `https://github.com/Yuu18id/manga-image-translator-android` 即可自动检测 GitHub 新版本。
* **翻译后端：** 开箱即可使用免费 Google Translate 或 `None` 模式（仅执行本地检测 + OCR + 去字预览），也可在 **Settings → API Keys** 中验证自己的 API Key 或填写本地 Ollama 地址。

---

## 效果预览

### 翻译前后对比

<div align="center">
  <table>
    <tr>
      <th align="center" width="50%">原图 (Raw)</th>
      <th align="center" width="50%">翻译与嵌字结果</th>
    </tr>
    <tr>
      <td align="center">
        <img src="docs/assets/before_translate.png" alt="翻译前原图" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/after_translate.png" alt="翻译嵌字后效果" width="100%" />
      </td>
    </tr>
  </table>
</div>

### 交互式编辑器与批量章节翻译

<div align="center">
  <table>
    <tr>
      <th align="center" width="33.3%">气泡校对 (Review)</th>
      <th align="center" width="33.3%">嵌字编辑器 (Typeset)</th>
      <th align="center" width="33.3%">批量章节处理</th>
    </tr>
    <tr>
      <td align="center">
        <img src="docs/assets/review_text_bubbles.png" alt="气泡检测校对界面" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/edit_text_bubbles.png" alt="嵌字编辑与修图笔刷界面" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/batch_translate.png" alt="批量章节翻译队列" width="100%" />
      </td>
    </tr>
    <tr>
      <td align="center"><sub>在 OCR 前自由新增、缩放、旋转、拖动或删除检测框。</sub></td>
      <td align="center"><sub>修改译文、自定义字体、颜色描边，或用修图画笔擦除/还原。</sub></td>
      <td align="center"><sub>通过系统目录一次导入整话图片，按自然文件名排序归档。</sub></td>
    </tr>
  </table>
</div>

---

## 核心特性

* **纯本地离线视觉管线：**
  * `ogkalu_detector_v4_s_int8.onnx`（**ogkalu RT-DETR-v2 INT8**）直接区分气泡、气泡内文字与自由文字，并针对长条韩漫/条漫启用纵向滑动窗口切片检测。
  * `hayai_prefill_int8.onnx` + `hayai_decode_int8.onnx`（**Hayai OCR v2.7 INT8**）结合相邻气泡分段接缝裁剪（`OcrPreProcessor`），避免紧邻对话气泡之间串字。
  * `comic_text_mask.onnx` + `aot_inpainter.onnx`（**AOT-GAN**）保留网点与彩色画面纹理进行去字修复。
* **CJKE 源语言自动检测：** `LanguageDetector` 根据 OCR 结果自动判断每页主语种（`JPN`、`KOR`、`CHS`、`ENG`），自动配置阅读排序、翻译引擎源语言提示及图库语言标签（如 `JPN → CHS`、`KOR → ENG`）。
* **流畅画布编辑器：** 基于 `Modifier.graphicsLayer` 的 GPU 加速双指缩放拖拽；支持系统 Sans-Serif、`Mango`（带连字符智能换行）及导入本地 `.ttf`/`.otf` 字体；配备 RGB/Hex 调色盘、图片吸管与 **Inpaint Touch-Up**（`Clean` / `Restore`）局部补涂画笔。
* **批量翻译与断点重译：** 通过 Android SAF 选择文件夹并用前台通知追踪进度（`BatchTranslationService`）；OCR 结果与去字底图作为检查点持久化保存，网络失败重试或切换翻译引擎时无需重新跑本地视觉模型。
* **多翻译引擎与现代密钥管理：** 支持 Gemini、OpenAI、Claude、Groq、DeepSeek、GLM、OpenRouter、DeepL（Free/Pro）、Naver Papago、Google Translate（`gtx`）、`None` 以及 Ollama / LM Studio / vLLM 自定义 OpenAI 兼容接口（含 SSRF/重定向校验、SHA-256 密钥状态验证及 `ModalBottomSheet` 可搜索模型选择器）。
* **安全的自定义 LLM 提示词：** 用户可自定义 `{target_lang}` 的翻译风格与语气指令，而 `<|number|>` 结构化输出协议由底层强校验保护。
* **界面语言：** 支持英语、印度尼西亚语、日语、韩语、简体中文、繁体中文、法语及西班牙语。

---

## 编译与开源许可

完整的架构分层、流水线流程图、`.onnx` 权重文件下载（参见 [Release v1.0.0](https://github.com/Yuu18id/manga-image-translator-android/releases/tag/v1.0.0)）、Gradle 构建命令及第三方声明（**GNU GPLv3**），请参阅英文 [README.md](README.md) 与 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
