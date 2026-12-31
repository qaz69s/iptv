# StreamDeck Player

纯 IPTV 播放器（**不提供任何内容**，用户自行添加播放列表）。当前进度：**P0–P8（全部阶段代码已完成，未经编译验证）**。

> ⚠️ 本仓库代码由 AI 生成，**尚未在真实 Android SDK 上编译验证**。首次打开请先执行 `./gradlew ktlintFormat`，再按编译报错逐项修复。

## 构建
1. Android Studio Ladybug (2024.2) 或更新，JDK 17。
2. 打开项目根目录；若无 wrapper：`gradle wrapper --gradle-version 8.11.1`。
3. 运行 `app` 到手机 / 平板 / Android TV 模拟器。
4. 单元测试：`./gradlew test testDebugUnitTest`；静态检查：`./gradlew ktlintCheck detekt`。
5. Release：见 `docs/RELEASE.md`（P8 起提供）。

## 模块
```mermaid
graph TD
  app --> fplaylist[feature:playlist]
  app --> fchannels[feature:channels]
  app --> fplayer[feature:player-ui]
  fplaylist --> data[core:data]
  fchannels --> data
  fplayer --> data
  fplayer --> player[core:player]
  fplaylist & fchannels & fplayer --> ds[core:designsystem]
  data --> database[core:database]
  data --> datastore[core:datastore]
  data --> network[core:network]
  data --> parser[core:parser 纯 Kotlin]
  player --> common[core:common 纯 Kotlin]
  player --> network
  player --> datastore
  app --> fepg[feature:epg] & fvod[feature:vod] & fsettings[feature:settings] & fcast[feature:cast] & fmon[feature:monetization]
  data --> catchup[feature:catchup 纯 Kotlin]
  fcast --> player
```
| 模块 | 内容 |
|---|---|
| core:common | 纯 Kotlin：ReconnectPolicy（指数退避+抖动+上限）、URL 脱敏 |
| core:parser | 纯 Kotlin：流式 M3U 解析、频道唯一键 |
| core:database | Room + FTS4 |
| core:datastore | DataStore 设置、Keystore 凭据加密、语言 |
| core:network | OkHttp、明文 HTTP 拦截、脱敏日志、Xtream API（Retrofit） |
| core:data | 仓库：播放列表导入、频道、流地址解析 |
| core:designsystem | 主题 token、FocusSurface、按钮/输入框/卡片、ActionPanel、对话框、统一的空/加载/错误/进度状态 |
| core:player | 单例 PlayerController、PlaybackService（MediaSession）、轨道、睡眠定时、网络监听 |
| feature:playlist | 首启引导、添加播放列表、播放列表管理与编辑器 |
| feature:channels | 分组 / 频道列表 / 搜索 |
| feature:epg | 网格 EPG、频道节目列表、节目详情、提醒、手动匹配 |
| feature:catchup | 纯 Kotlin：回看 / 时移 URL 生成器 |
| feature:vod | Xtream 电影 / 剧集浏览、详情、续播、已看 |
| feature:settings | 设置、家长控制（PIN 门控）、备份恢复、播放列表更新策略 |
| feature:cast | Chromecast 投屏按钮、遥控、能否投屏的判断 |
| feature:monetization | 广告 / 内购接口与空实现（默认关闭） |
| feature:player-ui | 播放界面、手势、遥控器、覆盖层、轨道/比例/字幕/定时面板 |


## 测试
| 模块 | 测试 | 数量 |
|---|---|---|
| core:parser | M3uParserTest + M3uParserEdgeCaseTest | 36 |
| core:parser | XmltvParserTest / XmltvTimeTest / EpgMatcherTest | 6 / 8 / 8 |
| feature:catchup | CatchupUrlBuilderTest（含时区、夏令时、负偏移） | 30 个测试，共 39 个用例 |
| core:common | ReconnectPolicyTest / RedactTest / PinTest | 9 / 4 / 7 |
| core:network | XtreamParsersTest | 10 |
| core:data | FtsQueryTest / VodKeyTest | 3 / 3 |
| feature:playlist | HeaderLinesTest（自定义请求头文本 ↔ JSON） | 6 |
| core:player | BufferProfileTest | 2 |
| feature:cast | CastRulesTest | 3 |
| core:database（仪器测试） | ImportAndOverridesTest | 2 |
| core:designsystem（Compose UI 测试） | StatesTest | 2 |

运行：`./gradlew test testDebugUnitTest`；仪器测试：`./gradlew connectedDebugAndroidTest`。

## 文档
`ARCHITECTURE.md` · `docs/P2_REPORT.md` … `docs/P8_REPORT.md` · `docs/RELEASE.md` · `docs/PRIVACY_POLICY.md` · `docs/STORE_LISTING.md` · `docs/signing.properties.template`

各阶段说明见 `docs/P*_REPORT.md`，设计决策见 `ARCHITECTURE.md`。


## UI（v0.10）
手机与 TV 两套界面在运行时按 UI 模式选择，支持浅色 / 深色 / 跟随系统 / AMOLED。
- v0.9：直播首页、播放页、我的、TV 首页 / 网格 EPG / 播放覆盖层按 6 张设计图重做。
- v0.10：点播（首页 + 详情）、添加播放列表（含导入进度页）、播放列表管理与编辑器、首启引导、单频道节目表也按同一设计语言重做，并统一了空 / 加载 / 错误 / 进度状态组件、操作面板（手机底部弹层 / TV 侧边面板）和对话框。

详见 [docs/UI_REFACTOR_REPORT.md](docs/UI_REFACTOR_REPORT.md)（第 9 节起为 v0.10 内容）。

## AI 实时双语字幕 / 中文配音（v0.20，实验性）
用 Google **Gemini Live API**（`BidiGenerateContent` WebSocket，语音到语音翻译）实时翻译正在播放节目的声音：
- **AI 双语字幕**：原文转写 + 中文译文叠加在画面上（手机 / 平板 / TV 均可），可调位置（底部 / 顶部）、大小、是否显示原文。
- **AI 中文配音**：播放模型返回的 24 kHz 译音，配音说话时把原声压低到 0 / 20 / 35 / 50%（淡入淡出，结束后恢复）；音色 Charon（默认）/ Puck / Kore / Zephyr / 跟随原声（模型的即时声音复刻）。
- 字幕与配音是两个独立开关，共用同一个会话，开配音不会多发请求。目标语言：普通话（`zh-Hans`）或粤语（`zh-Hant` + 系统指令要求说粤语，效果未验证）。

**获取免费密钥**：打开 [Google AI Studio](https://aistudio.google.com) → 「Get API key」→ 创建密钥（`AIza…` 或 `AQ.…`），粘贴到「我的 › AI 实时翻译 › Gemini API 密钥」（或播放器 AI 页的「未设置密钥」），再点「测试连接」。字幕 / 配音开关、语言、音色、原声音量、字幕样式和画面同步都在播放器的「AI 实时翻译」页里。密钥用 Android Keystore（AES-GCM）加密保存在本机，不进备份、不写日志。免费层的数据可能被 Google 用于改进产品，详见 Gemini API 条款。

**实现要点**：`core:player` 的音频 sink 里插了一个直通 `AudioProcessor`（`ai/AudioTap.kt`），只有开关打开时才把解码后的 PCM 降混 + 重采样为 16 kHz 单声道送出；WebSocket / AudioTrack / 线程都在用到时才创建。会话在暂停、换台、退出时干净关闭；服务器 `GoAway` 或接近 60 分钟上限前预先开新会话无缝切换；断线按 `ReconnectPolicy` 指数退避重连，密钥 / 模型无效时停下并显示错误。默认模型 `gemini-4-live-translate`，可改为 `gemini-3.5-live-translate-preview` 或手填其他模型名。

**画面同步**（关 / 自动 / 2 秒 / 3 秒，默认自动）：再开一个静音、只解音频的“影子”播放器（`ai/LookaheadSync.kt`），比画面提前 N 秒播放并把它的声音送给 Gemini，译文和配音再按“提前量 − 实测延迟中位数”延后输出（`ai/LiveSync.kt`），尽量与画面对齐。自动模式按实测往返延迟（语音起始 → 首个译文）的 p75 + 0.4 秒取 1–4 秒，最多每 30 秒调整一次。影子播放器只往前跳、太超前时暂停等待，不会把同一段话送两次。直播按 HLS 媒体序号（或 DASH / PROGRAM-DATE-TIME 的时钟）对齐，点播按播放位置对齐；RTSP / UDP 等无法对齐的流自动退回不同步。

> 限制：音频直通（AC-3/DTS 直出 HDMI）时取不到 PCM，无法翻译；不开画面同步时译文相对画面有约 1–3 秒延迟；画面同步期间流量约为两倍（影子播放器会再下载一份分片），直播画面若已贴近直播边缘，可提前的时间会变少；开启期间节目声音会持续上传（上行约 43 KB/s（16 kHz PCM 经 Base64））。
