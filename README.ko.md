<div align="center">
  <img src="docs/assets/app_icon.png" alt="Manga Translator Android" width="108" />
  <h1>Manga Translator Android</h1>
  <p>
    <strong>온디바이스 AI 기반 Android 만화 · 웹툰 · 망가 · 코믹스 번역기</strong>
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
    <a href="README.md">English</a> | <a href="README.id.md">Bahasa Indonesia</a> | 한국어 | <a href="README.zh.md">简体中文</a> | <a href="https://yuu18id.github.io/manga-image-translator-android/">프로젝트 페이지</a>
  </p>
</div>

[zyddnys/manga-image-translator](https://github.com/zyddnys/manga-image-translator)에서 영감을 받아 제작한 오픈소스 Android 앱입니다. **말풍선 및 텍스트 검출, 다국어 OCR, 배경 복원(인페인팅)이 외부 서버 없이 기기 내부(오프라인)에서** ONNX Runtime과 OpenCV로 실행되며, 클라우드·로컬 LLM/번역 API(Gemini, OpenAI, Claude, DeepSeek, Groq, GLM, OpenRouter, DeepL, Naver Papago, Google Translate, Ollama) 및 대화형 식자 편집기와 연동됩니다.

CJKE 원문 언어(**일본 만화(Manga), 한국 웹툰/만화(Manhwa), 중국 만화(Manhua), 영어 코믹스**)를 자동으로 판별하여 한국어, 영어, 일본어, 중국어, 인도네시아어 등 25개 대상 언어로 번역합니다.

> [!NOTE]
> * **하드웨어 참고:** 검출, OCR, 인페인팅은 ONNX Runtime Mobile CPU 백엔드에서 로컬 실행되므로 페이지 해상도와 기기 RAM에 따라 속도가 달라집니다.
> * **OCR 지원 범위:** **Hayai OCR v2.7 Supernova (INT8)** 를 사용해 CJKE(한·중·일·영) 만화 텍스트를 인식하며, 스크립트 비율 분석을 통해 우측→좌측(RTL) 일본 만화와 좌측→우측(LTR) 웹툰·코믹스 읽기 순서를 자동 전환합니다.
> * **수동 보정:** 개성 있는 효과음(SFX), 기울어지거나 겹친 말풍선, 글꼴·색상·외곽선, 남은 획은 Review 및 Typeset 캔버스 편집기에서 직접 수정할 수 있습니다.

---

## 다운로드 및 설치

* **APK 직접 설치:** [GitHub Releases](https://github.com/Yuu18id/manga-image-translator-android/releases/latest)에서 `app-release.apk`를 받아 설치하세요 (Android 8.0 / API 26 이상 필요).
* **[Obtainium](https://obtainium.imranr.dev/) 자동 업데이트:** Obtainium 실행 → **Add App** → `https://github.com/Yuu18id/manga-image-translator-android` 입력 시 GitHub 릴리스를 직접 추적합니다.
* **번역 엔진:** 별도 키 없이도 Google Translate 또는 `None`(번역 없이 검출·OCR·배경 지우기 미리보기)으로 바로 사용할 수 있으며, **Settings → API Keys**에서 API 키나 로컬 Ollama 엔드포인트를 등록할 수 있습니다.

---

## 스크린샷

### 번역 전후 비교

<div align="center">
  <table>
    <tr>
      <th align="center" width="50%">원본 (Raw)</th>
      <th align="center" width="50%">번역 결과</th>
    </tr>
    <tr>
      <td align="center">
        <img src="docs/assets/before_translate.png" alt="번역 전 원본 만화 페이지" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/after_translate.png" alt="번역 및 식자 적용 후 페이지" width="100%" />
      </td>
    </tr>
  </table>
</div>

### 편집기 및 배치 번역

<div align="center">
  <table>
    <tr>
      <th align="center" width="33.3%">말풍선 검수</th>
      <th align="center" width="33.3%">식자 편집기</th>
      <th align="center" width="33.3%">배치 챕터 번역</th>
    </tr>
    <tr>
      <td align="center">
        <img src="docs/assets/review_text_bubbles.png" alt="말풍선 검수 편집기" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/edit_text_bubbles.png" alt="식자 편집기 및 브러시 보정" width="100%" />
      </td>
      <td align="center">
        <img src="docs/assets/batch_translate.png" alt="배치 챕터 번역 화면" width="100%" />
      </td>
    </tr>
    <tr>
      <td align="center"><sub>OCR 실행 전 검출 박스를 추가·크기 조절·회전·이동 또는 삭제합니다.</sub></td>
      <td align="center"><sub>번역문, 글꼴, 색상, 외곽선, 영역 및 인페인트 브러시를 편집합니다.</sub></td>
      <td align="center"><sub>폴더나 여러 페이지를 자연 정렬 순서로 대기열에 넣고 챕터 앨범으로 관리합니다.</sub></td>
    </tr>
  </table>
</div>

---

## 주요 기능

* **온디바이스 비전 파이프라인 (오프라인):**
  * `ogkalu_detector_v4_s_int8.onnx`(**ogkalu RT-DETR-v2 INT8**)로 `bubble`, `text_bubble`, `text_free` 영역을 검출하며 세로로 긴 웹툰 이미지는 수직 슬라이딩 윈도우 타일링으로 처리합니다.
  * `hayai_prefill_int8.onnx` + `hayai_decode_int8.onnx`(**Hayai OCR v2.7 INT8**)와 인접 말풍선 경계 클램핑(`OcrPreProcessor`)으로 맞닿은 대사 간 문자 번짐을 방지합니다.
  * `comic_text_mask.onnx` + `aot_inpainter.onnx`(**AOT-GAN**)로 배경과 톤을 자연스럽게 지워 줍니다.
* **CJKE 원문 자동 감지:** `LanguageDetector`가 OCR 결과의 지배적 문자를 분석해 `JPN`, `KOR`, `CHS`, `ENG`를 판별하고 읽기 방향(RTL/LTR), 번역기 힌트, 갤러리 배지(`KOR → IND`, `JPN → ENG` 등)를 자동 설정합니다.
* **대화형 캔버스 편집기:** `Modifier.graphicsLayer` 기반 부드러운 핀치 줌·팬, 사용자 `.ttf`/`.otf` 글꼴 가져오기, RGB/Hex 및 이미지 스포이드 색상 선택기, **Inpaint Touch-Up**(`Clean` / `Restore` 브러시)을 지원합니다.
* **배치 처리 & 체크포인트 복구:** Android SAF 폴더 스캔 및 포그라운드 진행 알림(`BatchTranslationService`)을 지원하며, 번역 API 오류가 나도 OCR 및 인페인팅 배경이 체크포인트로 보존되어 엔진만 바꿔 재번역할 수 있습니다.
* **지원 번역기 & API 키 UX:** Gemini, OpenAI, Claude, Groq, DeepSeek, GLM, OpenRouter, DeepL(Free/Pro), Naver Papago, Google Translate(`gtx`), `None`, Ollama / OpenAI 호환 커스텀 엔드포인트를 지원하며 SHA-256 키 검증 상태와 `ModalBottomSheet` 모델 선택기를 제공합니다.
* **커스텀 LLM 시스템 프롬프트:** `<|number|>` 구조 파싱은 코드로 안전하게 고정한 채 `{target_lang}` 문체·말투 지시만 자유롭게 수정할 수 있습니다.
* **앱 UI 언어:** 영어, 인도네시아어, 일본어, 한국어, 중국어(간체·번체), 프랑스어, 스페인어를 지원합니다.

---

## 빌드 및 라이선스

전체 아키텍처, 파이프라인 흐름, `.onnx` 모델 파일 배치([Release v1.0.0](https://github.com/Yuu18id/manga-image-translator-android/releases/tag/v1.0.0) 참고), Gradle 빌드 방법 및 서드파티 라이선스(**GNU GPLv3**) 안내는 영문 [README.md](README.md)와 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)에서 확인할 수 있습니다.
