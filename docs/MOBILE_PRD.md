# Hangar Zero Android — MOBILE PRD (Phase 1)

## 1. 产品定位
**Hangar Zero 手机版**（纯原生 Kotlin + Jetpack Compose + Material 3）是桌面端微内核工具箱在 Android 上的轻量延伸，聚焦高频移动端场景：

1. **零打扰系统分享入口（`ShareSheetActivity`）**：在 B 站、X / Twitter 或系统相册点「分享 → Hangar Zero」，弹出透明背景底部半屏面板，自动清洗链接与识别平台，点「开始保存」立即收起转后台执行。
2. **后台保活与可观测任务总线（`TaskForegroundService`）**：前台服务常驻通知栏进度条 + 一键取消按钮，主界面提供实时进度卡片与可折叠等宽原始日志流。
3. **即存即转发（`MediaStore`）**：下载的视频、音频与高质量 GIF 自动写入系统公开相册/音乐目录（`Movies/HangarZero`、`Pictures/HangarZero`、`Music/HangarZero`），微信 / QQ 立即可转发。

## 2. 素雅克制视觉红线
严格延续桌面端设计语言：
- **浅灰主题（Light）**：画布 `#F8F8F7`、卡片 `#FFFFFF`、细边框 `#E5E5E3`、主文本 `#18181B`、次文本 `#52525B`、弱文本 `#71717A`。
- **炭灰主题（Dark）**：画布 `#141415`、卡片 `#1C1C1E`、细边框 `#2C2C2E`、主文本 `#F4F4F5`、次文本 `#A1A1AA`、弱文本 `#71717A`。
- **强调色**：单一克制蓝色 `#2F6FEB`（深色模式 `#3B82F6`），状态色仅用克制绿 `#16A34A` / 红 `#DC2626`。
- **禁止项**：严禁渐变、严禁发光/重阴影、严禁毛玻璃、严禁 Emoji 图标；统一使用 1dp 细边框、4–8dp 小圆角与 `MaterialIcons.Outlined.*` 细线矢量图标。
- **排版**：进度百分比、耗时、文件大小与原始日志强制等宽 + `fontFeatureSettings = "tnum"`。

## 3. 核心架构与依赖
- **工具链**：JDK 17、Gradle `8.10.2`、AGP `8.7.3`、Kotlin `2.1.0` + Compose Compiler Plugin `2.1.0`、`compileSdk = 35`、`minSdk = 26`、`targetSdk = 35`。
- **包体控制**：`abiFilters += "arm64-v8a"`，并开启 `packaging.jniLibs.useLegacyPackaging = true` 与 `android:extractNativeLibs="true"`。
- **核心依赖（Maven Central / Google Maven）**：
  - `io.github.junkfood02.youtubedl-android:library:0.18.1`
  - `io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1`
  - `androidx.compose:compose-bom:2025.02.00`
  - `androidx.datastore:datastore-preferences:1.1.7`

## 4. Phase 1 范围与 Phase 2 规划
- **Phase 1（本次上线）**：
  - 系统分享半屏面板（`text/plain` 与 `video/*`）
  - 链接清洗与平台识别（`UrlExtractor`：清理 B 站等分享标题与末尾粘连标点）
  - X / Twitter 自动识别 `/tweet_video/`（两遍调色板 GIF）与普通视频（MP4），支持「自动 / 强制转 GIF / 强制存 MP4」
  - B 站 / 通用平台清晰度选择（最高 / 1080p / 720p / 仅音频 MP3 / 仅音频 M4A）与排除 `danmaku` 弹幕
  - 本地视频转高清 GIF（`palettegen` + `paletteuse`）
  - 3 Tab 主界面（工作台 / 任务 / 设置）、代理透传、`yt-dlp` 稳定版更新与缓存清理
  - GitHub Actions 云端自动构建 APK（`ubuntu-latest` + Upload Artifact）
- **Phase 2（占位待接通）**：
  - 格式转换（音视频/图片批量转换）
  - 视频压制（H.264 / H.265 / AV1）
  - 文本转码（字符集检测与转换）
