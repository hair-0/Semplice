# Semplice

Semplice 是面向本地音乐的 Android 播放器。播放、收藏、歌单和断点续播都保存在设备上，无需账号。在「发现」中可按需使用 bilibili 和在线歌词插件。

## 使用

以下说明对应 [v0.1.4](docs/releases/v0.1.4.md)。上一版的改动见 [v0.1.3 记录](docs/releases/v0.1.3.md)。

- **歌曲**显示 `Semplice` 花体字标及已入库曲目数。列表按当前排序连续编号，收藏以红色爱心标记。右上角可多选、排序或把歌曲添加到歌单。开启 AI 后可在多选模式进入批量整理。「最近播放」和「下载管理」快捷入口可独立隐藏。
- **音乐库**的右上角可调整栏目顺序、显示项和默认页。栏目条目支持置顶、名称排序和自定义顺序。歌单仍可切换本地和收藏，单曲和歌单均可更换封面。
- **发现**提供 bilibili 搜索、在线歌词、AI 曲库工具和下载管理入口，右上角可调整顺序或隐藏模块。bilibili 支持关键词、BV 号和视频链接，× 可重置当前搜索。
- **在线歌词**可在插件管理中开启。按歌名和艺人在 LRCLIB 或酷狗搜索，预览后导入纯文本或带时间戳的歌词。播放页也可使用该入口。
- **基本设置 → 音乐文件夹**可选多个音频文件、添加音乐目录或手动重扫。在启动、回到前台和恢复播放时，不会发现新曲目。「扫描排除项」默认排除 Notification、Notifications、Ringtones 和 Alarms，可开关预设或添加自己的目录规则。旧版自动入库的曲目隐藏，重新导入后恢复原有歌单和收藏关联。
- **外观与主题**提供浅色、深色和独立的系统日夜绑定。两种主题可分别设置背景、模糊、可见度和卡片不透明度，中英文字体和序号字体可分别选择或导入，字号可调至 80–150%。卡片可调整圆角、透明度和材质，悬浮播放栏可调整宽高。保存的主题支持日夜预览。弹窗使用磨砂表面，支持的设备可显示窗口模糊。「桌面图标」可独立选择浅色或深色。底栏支持液态、磨砂和纯色。Android 13 起可显示折射，Android 12 使用实时磨砂，Android 10–11 使用半透明着色。按住底栏气泡可以拖动切换栏目。
- **播放器**保留封面和歌词双页。迷你播放器提供上一首和共享队列入口，长歌名在系统允许动画时滚动显示。全屏播放可调节音效、编辑元数据或手动调整歌词。歌词编辑支持试听、打点和 0.1 秒微调。仅 bilibili 在线音频提供打开原视频看评论的入口。
- **设置 → 插件管理 → AI 曲库工具 (Beta)** 默认关闭。启用后可配置 OpenAI、Anthropic、Gemini、DeepSeek、OpenRouter、Kimi、Qwen 或自定义协议服务。元数据匹配使用现有歌名从公开资料库查候选，预览后才应用。启用「写入文件标签」后可选择把歌名、歌手和专辑写回有写权限的 MP3、FLAC 或 M4A。年份和音轨号留在曲库内。
- **歌词 AI (Beta)** 可查找公开来源、调整现有歌词排版，或听写本地歌曲。听写仅在确认后将这一首音频发送到 OpenAI 官方地址，需要单独保存该服务的密钥。生成结果是可继续编辑的未打点草稿。
- **关于 → 应用更新**可手动检查 GitHub 上的正式版本、下载并验证新版 APK。安装时按 Android 提示允许 Semplice 安装应用并确认更新。日常打开播放器不会自动检查或下载更新。

当系统开启主题图标时，桌面可用系统颜色重绘 Aria 图标。切换浅色和深色后，部分启动器需要等待刷新或重新固定图标。

## 下载与升级

`v0.1.4` 的本地签名产物位于 `build/deliverables/v0.1.4/`。源码标签本身不包含 APK，从 GitHub 下载时请以 [Releases](https://github.com/hair-0/Semplice/releases) 的附件为准。Semplice 支持 Android 10 及以上，只需安装一个适合自己设备的 APK。

| APK | 适用设备 |
| --- | --- |
| `Semplice-0.1.4.apk` | 通用版，包含下列全部架构。不确定选哪个就用它 |
| `Semplice-0.1.4-arm64-v8a.apk` | 大多数近年的 Android 手机和平板 |
| `Semplice-0.1.4-armeabi-v7a.apk` | 较旧的 32 位 ARM 设备 |
| `Semplice-0.1.4-x86_64.apk` | 64 位 x86 设备或模拟器 |
| `Semplice-0.1.4-x86.apk` | 32 位 x86 设备或模拟器 |

`v0.1.4` 的 Android 安装编号为 `8`。已有同签名的旧版可手动覆盖安装，不需要先卸载。

将 `SHA256SUMS` 和下载的 APK 放在同一目录，可用 `sha256sum --ignore-missing -c SHA256SUMS` 校验。

## 构建

需要 JDK 17、Android SDK 平台 37.0 和 Build-Tools 36.0.0。最低运行版本是 Android 10（API 29），target SDK 为 36。首次构建需要访问 Google Maven、Maven Central 和 Gradle 分发站。

~~~sh
sdkmanager 'platforms;android-37.0' 'build-tools;36.0.0' 'platform-tools'
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
~~~

通过 IDE 配置 SDK 或设置 ANDROID_HOME。工作区的参考项目不参与构建。Aria 图标已生成并随项目提交，不需要安装图标工具。

### 打包和发布

按 ABI 生成五个独立 APK，使用原发布证书统一签名。以下命令需要 Python 3、PKCS#12 密钥库和本地密码文件，密钥库及密码不提交到 Git。

~~~sh
./gradlew -PsempliceAbiApks=true :app:assembleRelease
python3 tools/sign_release_apks.py \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --keystore "$RELEASE_KEYSTORE" --alias "$RELEASE_KEY_ALIAS" \
  --password-file "$RELEASE_PASSWORD_FILE" \
  --expected-cert-sha256 b17603ab05ad28d5c7912af07764b8699747db4f064199bcbca788ece4744d6e
~~~

签名后的 APK 和 `SHA256SUMS` 位于 `build/deliverables/vX.Y.Z/`。把它们作为同一 GitHub Release 的附件上传，使用对应的 `vX.Y.Z` 标签并将正式 Release 标为 Latest。**通用包保持命名为 `Semplice-X.Y.Z.apk`**，不要加 `-universal`。应用内更新只识别这一文件名，并使用 GitHub 附件元数据中的 SHA-256 摘要校验下载。每次更新应用版本时，也要递增 `versionCode`。

## 开发

- **本地曲库**通过系统选择器接收入库授权。Room 保留分页索引和旧关联，MediaStore 只用于已选音频的标识、元数据和应用下载。
- **播放**由后台 Media3 会话管理。切换页面不重建播放队列，进度刷新仅在全屏播放器需要时执行。
- **插件**以 `PluginSearchProvider` 为扩展点，区分检索和播放解析。bilibili 用 BV 号与 CID 标识音轨。没有外部脚本运行时。旧版的 [音源格式](docs/sources.md) 仅用于维护兼容数据。
- **AI** 由独立的元数据、歌词、封面、歌词排版和听写模块处理不同任务。密钥按厂商用 Android Keystore 加密保存，关闭总开关会停止正在进行的 model 请求。服务说明见 [OpenCode 厂商配置](https://opencode.ai/docs/providers/) 和 [OpenAI 听写文档](https://developers.openai.com/api/docs/guides/speech-to-text)。

参见 [外观、音源与 AI 测试包](docs/verification-theme-ai-lyrics.md)、[播放界面回归](docs/verification-player-refresh.md)、[本地体验与 B 站联调](docs/verification-integration.md) 和 [第三方来源与图标](THIRD_PARTY_NOTICES.md)。
