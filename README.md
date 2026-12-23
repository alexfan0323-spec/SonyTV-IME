# SonyTV-IME（大屏极简电视输入法）

<p align="center">
  <b>简体中文</b> | <a href="README_EN.md">English</a>
</p>

[![Release](https://img.shields.io/github/v/release/alexfan0323-spec/SonyTV-IME?color=2563eb&label=Release)](https://github.com/alexfan0323-spec/SonyTV-IME/releases)
[![Downloads](https://img.shields.io/github/downloads/alexfan0323-spec/SonyTV-IME/total?color=059669&label=Downloads)](https://github.com/alexfan0323-spec/SonyTV-IME/releases)
[![Build](https://github.com/alexfan0323-spec/SonyTV-IME/actions/workflows/build.yml/badge.svg)](https://github.com/alexfan0323-spec/SonyTV-IME/actions)
[![License](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%20TV%205.0%2B-orange.svg)](#安装与启用adb)

一款专为 **索尼 BRAVIA（含 Android 14 / 32 位 `armeabi-v7a`）及各类 Android TV / 电视盒子** 打造的开源极简大屏输入法。纯净无广告、无正版弹窗、无需云端账号，集 **离线中英双语语音 + 动态拼音切分简拼 + 局域网手机扫码跨屏输入** 于一身。

---

## 界面与功能预览

### 1. 紧凑 1/3 屏三栏大屏键盘
![SonyTV-IME 大屏键盘界面预览](docs/images/tv-keyboard-preview.svg)

### 2. 手机扫码跨屏输入 & 核心亮点
![SonyTV-IME 手机扫码与核心特性预览](docs/images/features-overview.svg)

---

## 核心特性

| 功能模块 | 说明 |
| :--- | :--- |
| **紧凑 1/3 屏大屏 UI** | 左侧常驻扫码卡片 + 中间 7 列字母键盘 + 右侧数字与语音键，高度约占 1/3 屏幕，不遮挡上方搜索结果。 |
| **遥控器方向键深度接管** | 呼出输入法后完整接管方向键、确定键、删除键与返回键，键盘内部 4×12 虚拟光标无缝滑行，绝不串回底层 App。 |
| **离线中文拼音（全拼 + 简拼）** | 支持多字连续全拼动态切分（如 `huangyan` → `谎言`）、无限长逐音节连续选字，以及高频首字母简拼联想（如 `hy` → 谎言/欢迎/海洋，`wm` → 我们/完美/外卖）。 |
| **纯离线中英双语实时语音** | 内置开源 [Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx) + `streaming-zipformer-small-bilingual-zh-en`（int8）流式模型，点击键盘右侧 **「语音」** 按钮直接调用电视内置麦克风，支持中文、英文及中英混说实时出字，不抢占遥控器系统语音键。 |
| **局域网手机扫码跨屏输入** | 内置极轻量 HTTP 服务（端口 `18888`），iPhone 相机 / 微信扫码即开网页，支持打字、粘贴长网址、手机语音输入秒上屏，以及退格/清空/搜索/收起键盘控制。 |
| **中英文符号独立区分** | 符号面板支持一键切换 **`中文符号`**（全角标点）与 **`英文符号`**（半角符号），顶部状态栏清晰标识当前模式。 |

---

## 工作原理

```mermaid
flowchart LR
    TV["📺 Android TV 输入框"]
    IME["SonyTV-IME 核心服务"]
    PY["离线拼音切分引擎<br/>全拼 / 简拼 / 词库"]
    ASR["Sherpa-ONNX 离线语音<br/>中英双语流式识别"]
    LAN["局域网 HTTP 服务 :18888<br/>二维码扫码跨屏网页"]
    PHONE["📱 手机浏览器 / 微信"]

    PHONE -- "扫码打字 / 粘贴 / 语音" --> LAN
    LAN --> IME
    PY --> IME
    ASR --> IME
    IME -- "InputConnection 实时上屏" --> TV
```

---

## 安装与启用（ADB）

1. 前往 [**Releases 页面**](https://github.com/alexfan0323-spec/SonyTV-IME/releases/latest) 下载最新版 `SonyTV-IME-v*.apk`。
2. 通过 ADB 安装并启用（同时授予麦克风权限以开启离线语音）：

```bash
adb install -r SonyTV-IME-v1.1.0.apk
adb shell pm grant com.sonytv.ime android.permission.RECORD_AUDIO
adb shell ime enable com.sonytv.ime/.TvImeService
adb shell ime set com.sonytv.ime/.TvImeService
```

> 也可将 APK 拷贝至 U 盘在电视端安装，随后进入 **设置 → 系统 → 语言与输入法** 启用「大屏极简输入法」并设为默认，同时在应用权限中允许麦克风权限。

---

## 遥控器操作指南

- **方向键**：在 4×12 键盘网格中自由移动（字母区与数字区左右互通）；输入拼音后，在第一行按 **「上」** 进入顶部候选词栏选字。
- **确认键**：输入字母 / 选词上屏；移至右侧 **「语音」** 按一下开始说话，说完停顿约 1.3 秒自动上屏，或再按一下手动结束。
- **返回键**：录音中停止录音 → 有未上屏拼音时逐个删字母 → 符号模式下退出符号页 → 收起输入法。

---

## 云端编译（GitHub Actions）

本仓库已内置 [.github/workflows/build.yml](.github/workflows/build.yml)，无需本地配置 Android SDK：
1. Fork 本仓库并推送代码到 `main` 分支，或在 **Actions** 页面手动点击 **Run workflow**；
2. 云端自动拉取 Sherpa-ONNX AAR 与中英双语 int8 语音模型并编译 APK；
3. 推送 `v*` 标签（如 `git tag v1.1.0 && git push origin v1.1.0`）时会自动发布 GitHub Release 并附带 APK 安装包。

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。离线语音引擎感谢 [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 开源社区。
