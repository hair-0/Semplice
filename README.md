<p align="center"><img src="docs/images/gram_light.png" alt="Semplice 唱机图标" width="100"></p>

# Semplice

一款为自己的音乐文件设计的 Android 播放器。选好文件或音乐文件夹，就可以离线播放、建歌单、看同步歌词。元数据、旁置歌词和封面可以随音乐一起迁移。支持 Android 10 及以上，界面提供中文和 English。

[下载已发布的安装包](https://github.com/hair-0/Semplice/releases) · [更新日志](CHANGELOG.md) · [第三方许可与参考项目](THIRD_PARTY_NOTICES.md)

## 界面

| 歌曲 | 音乐库 | 探索 |
|:---:|:---:|:---:|
| <img src="docs/images/songs.webp" alt="歌曲列表和索引" width="210"> | <img src="docs/images/library.webp" alt="可配置标签的音乐库" width="210"> | <img src="docs/images/explore.webp" alt="探索中的插件和工具" width="210"> |

| 正在播放 | 同步歌词 | 播放队列 |
|:---:|:---:|:---:|
| <img src="docs/images/player.webp" alt="播放详情" width="210"> | <img src="docs/images/lyrics.webp" alt="同步歌词" width="210"> | <img src="docs/images/queue.webp" alt="播放队列" width="210"> |

截图取自 Android 16 模拟器，曲库使用本项目的合成音频和示例歌词。

## 从自己的曲库开始

1. 在「歌曲」轻点分划线右侧的曲库计数，或进入「设置 → 基本设置 → 音乐文件夹」。选择文件或文件夹后，Semplice 才会将这些音频加入曲库。通知音和系统铃声目录默认排除。
2. 点击歌曲开始播放。迷你播放器可切歌、打开队列。播放详情支持查看标签、音效、歌词以及定位到歌曲列表。音乐库支持歌单、专辑、艺人、文件夹和收藏，每个栏目可选择列表或网格。
3. 编辑元数据时，可选择仅保存在曲库或写入文件。对受 Android 管理的音频，系统有时会要求确认写入。授权音乐目录后，编辑器可在音频旁保存同名 `.lrc`。只读目录会保留应用内副本。
4. 在「设置 → 外观与主题」调整液态玻璃、磨砂、字号、壁纸、封面与进度条，并保存日夜预设。设置与音乐库各页可以继承全局样式。播放队列支持独立背景和透明度。

<p><img src="docs/images/gram_light.png" alt="浅色图标" width="52"> <img src="docs/images/gram_dark.png" alt="深色图标" width="52"> <img src="docs/images/miku.png" alt="Miku 图标" width="52"></p>

## 探索与歌词

- **在线音源**。bilibili 和 YouTube 有独立的插件开关、搜索记录和下载入口。YouTube 依赖设备实际能够访问的公开音轨，部分视频只支持通过官方页面收听。
- **在线歌词**。可单独启停 LRCLIB、酷狗、AMLL 和 QQ 音乐。支持预览后导入时间轴或纯文本。QQ 音乐默认关闭。AMLL 使用歌曲的 Apple Music ID 读取原生 TTML。 [AMLL 歌词库](https://github.com/amll-dev/amll-ttml-db)
- **AI 曲库工具（Beta）**。从探索选择工具和歌曲，可查询并核对元数据、查找缺失封面、查找或整理歌词、按音频听写、切换歌名和歌词的语言。公开音乐目录无需密钥。模型辅助检索、翻译和音频听写使用用户配置的服务，上传音频前会单独确认。
- **语言显示**。歌名与歌词共用简繁和中日切换设置，支持全局或单曲覆盖。歌词编辑器保留原文，显示版本可另存为 LRC。

## 选择安装包

手机通常下载 **arm64-v8a** 即可。不确定处理器架构时可选通用包。所有包使用相同的发布证书，可覆盖安装较早版本。

| 下载文件 | 适用设备 |
| --- | --- |
| `Semplice-0.1.5-arm64-v8a.apk` | 64 位 ARM 手机和平板 |
| `Semplice-0.1.5.apk` | 通用，包含四种架构 |
| `Semplice-0.1.5-armeabi-v7a.apk` | 32 位 ARM |
| `Semplice-0.1.5-x86_64.apk` | 64 位 x86 设备或模拟器 |
| `Semplice-0.1.5-x86.apk` | 32 位 x86 设备或模拟器 |

可在「设置 → 关于 → 检查更新」检测正式版，也可打开启动检查。安装仍需 Android 系统确认。将 `SHA256SUMS` 和 APK 放在同一目录，运行 `sha256sum --ignore-missing -c SHA256SUMS` 可自行核对摘要。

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

签名包与 `SHA256SUMS` 位于 `build/deliverables/vX.Y.Z/`。GitHub Release 使用对应的 `vX.Y.Z` 标签。通用包命名为 `Semplice-X.Y.Z.apk`。应用更新会按设备 ABI 优先选择安装包，找不到匹配的 ABI 时再选通用包，并验证摘要、应用身份、证书与安装编号。

## 开发

- **本地曲库**通过系统选择器接收入库授权。Room 保留分页索引和旧关联，MediaStore 只用于已选音频的标识、元数据和应用下载。
- **播放**由后台 Media3 会话管理。切换页面不重建播放队列，进度刷新仅在全屏播放器需要时执行。
- **插件**以 `PluginSearchProvider` 为扩展点，区分检索和播放解析。bilibili 用 BV 号与 CID 标识音轨。没有外部脚本运行时。旧版的 [音源格式](docs/sources.md) 仅用于维护兼容数据。
- **AI** 由独立的元数据、歌词、封面、歌词排版和听写模块处理不同任务。密钥按厂商用 Android Keystore 加密保存，关闭总开关会停止正在进行的 model 请求。服务说明见 [OpenCode 厂商配置](https://opencode.ai/docs/providers/) 和 [OpenAI 听写文档](https://developers.openai.com/api/docs/guides/speech-to-text)。

参见 [外观、音源与 AI 测试包](docs/verification-theme-ai-lyrics.md)、[播放界面回归](docs/verification-player-refresh.md)、[本地体验与 B 站联调](docs/verification-integration.md) 和 [第三方来源与图标](THIRD_PARTY_NOTICES.md)。
