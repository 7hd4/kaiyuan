# ResourceSearch（资源搜索）— 原生 Android

整理自 DeepSeek 分享对话的定稿完整版，并合并了后续「内置播放」与「加密/防盗链播放」的改动。

## 功能

- 100% 原生 Android：Kotlin + Jetpack Compose
- 分类搜索：全部 / 小说 / 动漫
- 规则引擎（JSON 远程热更新）+ 内置 OpenLibrary、Jikan
- 免费兜底：Google HTML 直抓、Bing、DuckDuckGo、SearXNG
- 可选 Consumet（自建服务，默认 `gogoanime`）
- 多源并发搜索、按标题合并、源失败 3 次熔断 10 分钟
- 每日自动搜索（WorkManager + AlarmManager 保底）
- 自动写入本地书架 / 追番，更新检测与通知
- 无障碍半自动点击（需手动开启无障碍服务）
- 内置播放器 `PlayerActivity`：
  - m3u8 / mp4 / webm / flv 直链 → Media3 ExoPlayer（支持标准 HLS AES-128）
  - 网页 / iframe 播放页 → WebView
  - WebView 自动拦截真实视频请求并切换 ExoPlayer
  - 支持规则 `headers`（Referer / UA / Cookie）与 `playUrlSelector` / `playUrlRegex`

## 目录结构

```
.github/workflows/android.yml        # GitHub Actions 自动打包 APK
settings.gradle.kts
build.gradle.kts
gradle.properties
app/build.gradle.kts
app/src/main/AndroidManifest.xml
app/src/main/res/xml/network_security_config.xml
app/src/main/res/xml/accessibility_config.xml
app/src/main/java/com/example/resourcesearch/
  Core.kt          # 数据模型、本地存储、规则解析、书架
  Engines.kt       # HTTP、规则引擎、Google/Bing/DDG/SearXNG/Consumet、聚合器
  SearchWorker.kt  # 每日任务、通知、Alarm 保底
  AutoSyncService.kt # 无障碍半自动点击
  MainActivity.kt  # 搜索 / 书架 / 设置页面
  PlayerActivity.kt # 内置播放器（ExoPlayer + WebView 拦截）
rules.example.json # 远程 rules.json 示例
```

## GitHub Actions 自动打包

1. 在 GitHub 新建仓库，把本项目所有文件按目录结构上传（注意 `.github/workflows/android.yml` 不要漏）。
2. 推送到 `main` 或 `master` 分支，或手动运行 Actions → `Build Native Debug APK`。
3. 构建完成后在该次运行的 Artifacts 下载 `ResourceSearch-debug`，解压得到 `ResourceSearch-debug.apk`。
4. 手机安装 APK 即可。

默认 workflow 使用 JDK 17、Gradle 8.7、AGP 8.5.2、compileSdk 34。

## 本地构建（可选）

需要 JDK 17 + Android SDK（platform 34）：

```bash
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## 使用

- 搜索页：输入关键词，选择类型，点「搜索」；结果可「加入书架」「章节/详情」「播放」「打开源」。
- 详情解析出章节/剧集后，点章节即可打开内置播放器。
- 书架页：点来源按钮直接用内置播放器打开。
- 设置页：
  - 每日关键词、Consumet Base URL、Anime Provider、远程 rules.json URL
  - 「开启每日自动」「立即跑一次」
  - 「电池白名单」「无障碍设置」「无障碍半自动点击」
- 远程规则 JSON 见 `rules.example.json`，可放 GitHub Raw/Gist，在设置页填 URL 后点「更新远程规则」。

### 规则中的播放字段

- `headers`：请求头（如 `Referer`、`User-Agent`、`Cookie`），搜索/章节/播放都会带上。
- `playUrlSelector`：从剧集页选择视频元素，取 `src` / `data-src` / `href`。
- `playUrlRegex`：从剧集页正则提取播放直链（第 1 个分组优先）。
- `playJs`：预留字段，复杂 JS 解密请依赖 WebView 拦截兜底。

## 说明

- 若直链需要防盗链 Header，可在规则 `headers` 中配置；缺失时播放器可切网页播放由 WebView 兜底。
- 标准 HLS `#EXT-X-KEY:METHOD=AES-128` 由 ExoPlayer 自动解密；商业 DRM（Widevine 等）需授权，不包含在本项目中。
- 无障碍服务仅做半自动辅助，且触发一次后自动关闭。
- 请遵守当地法律法规与目标站点条款，仅用于个人合法用途。
