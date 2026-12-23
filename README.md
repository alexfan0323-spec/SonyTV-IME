# SonyTV-IME（大屏极简电视输入法）

一款专为索尼及各类 Android TV（含 Android 14 / 32 位 `armeabi-v7a`）打造的开源极简大屏输入法。

## 核心特性

- **三栏大屏布局**：左侧常驻扫码卡片 + 中间 7 列拼音/字母键盘 + 右侧数字与快捷控制键，专为电视遥控器方向键优化。
- **离线中文拼音**：内置全音节常用汉字与影视搜索高频词库，支持全拼、前缀联想与首字母简拼，纯离线毫秒级响应。
- **局域网手机扫码跨屏输入**：内置轻量 HTTP 服务（端口 `18888`），手机（iPhone 相机 / 微信）扫码即可直接打字、粘贴长网址或使用手机自带语音输入同步上屏，无需安装手机 App，不依赖任何云端服务器。
- **纯净零干扰**：开源免费，无广告、无后台驻留、无正版弹窗，支持 GitHub Actions 云端自动编译 APK。

## 云端编译（GitHub Actions）

本仓库已配置 `.github/workflows/build.yml`：
1. 推送代码到 `main` 分支，或在 GitHub 仓库的 **Actions** 页面点击 **Run workflow**；
2. 等待约 1–2 分钟编译完成，在 Workflow 运行页的 **Artifacts** 中下载 `SonyTV-IME-APK` 即可得到 `SonyTV-IME-v1.0.0.apk`；
3. 推送 `v*` 标签（如 `git tag v1.0.0 && git push origin v1.0.0`）时会自动创建 GitHub Release 并附带 APK 安装包。

## 安装与启用（ADB）

```bash
adb install -r SonyTV-IME-v1.0.0.apk
adb shell ime enable com.sonytv.ime/.TvImeService
adb shell ime set com.sonytv.ime/.TvImeService
```

## 开源协议

MIT License
