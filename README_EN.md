# SonyTV-IME (Minimalist Android TV Input Method)

<p align="center">
  <a href="README.md">简体中文</a> | <b>English</b>
</p>

[![Release](https://img.shields.io/github/v/release/alexfan0323-spec/SonyTV-IME?color=2563eb&label=Release)](https://github.com/alexfan0323-spec/SonyTV-IME/releases)
[![Downloads](https://img.shields.io/github/downloads/alexfan0323-spec/SonyTV-IME/total?color=059669&label=Downloads)](https://github.com/alexfan0323-spec/SonyTV-IME/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/alexfan0323-spec/SonyTV-IME/build.yml?label=Build)](https://github.com/alexfan0323-spec/SonyTV-IME/actions)
[![License](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%20TV%205.0%2B-orange.svg)](#installation--setup-adb)

An open-source, lightweight, ad-free Input Method Editor (IME) designed for **Sony BRAVIA (including Android 14 / 32-bit `armeabi-v7a`)** and all **Android TV / TV Box** devices. Combines **Offline Bilingual (ZH/EN) Streaming Voice Recognition**, **Offline Pinyin Engine with Dynamic Segmentation & Initials Prediction**, and **Zero-App LAN QR Code Remote Typing** in one clean package.

---

## UI & Feature Previews

### 1. Compact 1/3-Screen Three-Column TV Keyboard
![SonyTV-IME TV Keyboard Preview](docs/images/tv-keyboard-preview.svg)

### 2. Mobile QR Cross-Screen Typing & Highlights
![SonyTV-IME Mobile QR & Features Overview](docs/images/features-overview.svg)

---

## Key Features

| Module | Description |
| :--- | :--- |
| **Compact 1/3-Screen TV UI** | Three-column dark layout (QR card + 7-column QWERTY + numpad & voice key), occupying only ~1/3 of screen height so search results remain clearly visible. |
| **Full D-Pad Remote Control** | Intercepts `DPAD_UP/DOWN/LEFT/RIGHT`, `DPAD_CENTER`, `DEL`, and `BACK` while visible, with a unified 4×12 virtual cursor that never leaks focus back to the underlying app. |
| **Offline Pinyin Engine (Full & Initials)** | Dynamic forward-maximum syllable segmentation (e.g. `huangyan` → `谎言`), continuous multi-character typing with partial consumption, and high-frequency initials prediction (`hy`, `wm`, etc.). |
| **Offline Bilingual (ZH/EN) Voice ASR** | Powered by [Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx) (`streaming-zipformer-small-bilingual-zh-en` int8). Click the on-screen **Voice** key to speak Chinese, English, or mixed sentences via the TV's built-in microphone—100% offline, no cloud API, no conflict with system assistant keys. |
| **LAN QR Code Cross-Screen Input** | Built-in lightweight HTTP server (port `18888`). Scan the on-screen QR code with your phone's camera or WeChat to type, paste long URLs, or dictate with your phone's voice keyboard directly into the TV input box. |
| **Separated Chinese / English Symbols** | Dedicated full-width Chinese punctuation and half-width English symbol pages with one-click toggle and clear top-bar status indicator. |

---

## Architecture

```mermaid
flowchart LR
    TV["📺 Android TV Input Box"]
    IME["SonyTV-IME Service"]
    PY["Offline Pinyin Engine<br/>Segmentation / Initials / Dict"]
    ASR["Sherpa-ONNX Offline ASR<br/>Bilingual ZH/EN Streaming"]
    LAN["LAN HTTP Server :18888<br/>QR Web Input Page"]
    PHONE["📱 Phone Browser / WeChat"]

    PHONE -- "Type / Paste / Voice" --> LAN
    LAN --> IME
    PY --> IME
    ASR --> IME
    IME -- "InputConnection" --> TV
```

---

## Installation & Setup (ADB)

1. Download the latest `SonyTV-IME-v*.apk` from the [**Releases page**](https://github.com/alexfan0323-spec/SonyTV-IME/releases/latest).
2. Install, grant microphone permission for offline voice input, and enable via ADB:

```bash
adb install -r SonyTV-IME-v1.1.0.apk
adb shell pm grant com.sonytv.ime android.permission.RECORD_AUDIO
adb shell ime enable com.sonytv.ime/.TvImeService
adb shell ime set com.sonytv.ime/.TvImeService
```

> You can also sideload the APK via USB drive, then enable **大屏极简输入法** under **Settings → System → Keyboard** and grant Microphone permission.

---

## Remote Control Guide

- **D-Pad**: Navigate seamlessly across the 4×12 grid; press **Up** on the top row while composing Pinyin to select candidates.
- **Center / OK**: Commit letter or candidate; press on the **Voice** key to start speaking—auto-commits after ~1.3s pause or press again to stop immediately.
- **Back**: Stops recording → deletes composing letter → exits symbol page → hides keyboard.

---

## Cloud Build (GitHub Actions)

No local Android SDK required—[.github/workflows/build.yml](.github/workflows/build.yml) handles everything:
1. Fork this repository and push to `main`, or trigger **Run workflow** in the **Actions** tab;
2. GitHub Actions automatically fetches the Sherpa-ONNX AAR and bilingual int8 ASR model and builds the APK;
3. Push a `v*` tag (e.g. `git tag v1.1.0 && git push origin v1.1.0`) to automatically publish a GitHub Release with the APK attached.

---

## License

Released under the [MIT License](LICENSE). Offline speech recognition is powered by [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).
