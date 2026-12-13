<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · A local music player for Android" width="100%"></p>
<p align="center"><strong>把音乐、歌词和听歌时留下的笔记，留在自己的手机里。</strong></p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases"><img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-7356B7?style=flat-square"></a>
  <a href="docs/releases/v0.1.7-epsilon.md"><img alt="Preview 0.1.7-epsilon" src="https://img.shields.io/badge/preview-v0.1.7--epsilon-5949A2?style=flat-square"></a>
  <a href="LICENSE"><img alt="GPL-3.0-only" src="https://img.shields.io/badge/license-GPL--3.0--only-423671?style=flat-square"></a>
</p>
<p align="center"><a href="https://github.com/hair-0/Semplice/releases"><b>下载正式版</b></a>　·　<a href="docs/releases/v0.1.7-epsilon.md">预览版指南</a>　·　<a href="CHANGELOG.md">更新日志</a>　·　<a href="README.en.md">English</a></p>

<p align="center">
  <a href="docs/images/epsilon/songs.png"><img src="docs/images/epsilon/songs.png" alt="歌曲首页" width="31%"></a>
  <a href="docs/images/epsilon/player.png"><img src="docs/images/epsilon/player.png" alt="黑胶播放页" width="31%"></a>
  <a href="docs/images/epsilon/lyrics.png"><img src="docs/images/epsilon/lyrics.png" alt="读音和译文" width="31%"></a>
</p>
<p align="center"><sub>兰紫主题 · 曲库含 triangelx 的 <a href="https://commons.wikimedia.org/wiki/File:Emotional_piano.wav">Emotional Piano</a>（CC0）和原创演示音频</sub></p>

<details>
<summary>查看专辑与探索页面</summary>

<p align="center">
  <a href="docs/images/epsilon/library.png"><img src="docs/images/epsilon/library.png" alt="专辑" width="36%"></a>
  <a href="docs/images/epsilon/explore.png"><img src="docs/images/epsilon/explore.png" alt="探索" width="36%"></a>
</p>
</details>

<img src="docs/images/gram_light.png" alt="应用图标" align="left" width="72">

Semplice 是一款面向本地曲库的 Android 播放器，使用 Kotlin、Jetpack Compose 和 Media3 开发。选择音乐文件夹后即可离线听歌、编辑标签和查看同步歌词。联网音源、资料库和模型服务可按需启用。

> **从 delta 升级须知**　v0.1.7-epsilon 首次启动会重设当前外观，已保存的主题预设保留。建议先将想留用的外观存为预设并导出备份。应用内更新只检查正式版。[了解升级与验证情况](docs/verification-v0.1.7-epsilon.md)

## 三分钟开始播放

1. 在「歌曲」轻点曲库计数，或进入「设置 → 权限 → 音乐文件夹」。选取文件或文件夹。应用只将你选择的音乐加入曲库，通知和铃声目录默认排除。
2. 点击歌曲播放，再轻点悬浮栏进入播放页。点封面可换布局，点「播放」调整独立音量、倍速和平衡。拖动波形可预览目标时间。
3. 切到「歌词」。可以读取同名 LRC、导入 TTML，或先预览在线歌词。长按一句，循环练习、查词、显示读音或制作分享卡片。
4. 在「音乐库」管理歌单、收藏和多语言艺人资料。换手机前，从设置导出曲库 ZIP，再另行复制音频。新手机扫描完成后，核对匹配结果再恢复。

## 深入体验

| 想做什么 | 从这里开始 |
| --- | --- |
| **专心听一张专辑** | 试试黑胶唱针、跟随标题的实时频谱和逐字上浮。按耳机或外放保存音效，跨专辑切歌可选淡化。[播放与输出](docs/epsilon-media.md) |
| **学唱一首日文歌** | 单独设置原文、译文、假名、罗马音和伴唱。长按收藏一句，保存后的版本可离线查看。[歌词学习与分享](docs/releases/v0.1.7-epsilon.md#歌词学习) |
| **找回同一艺人的不同署名** | 点艺人名，确认资料身份和别名。头像检索提供出处、作者与许可，手选图可裁剪。归并保留原文件标签。[资料来源](THIRD_PARTY_NOTICES.md) |
| **整理一批歌曲** | 先用本地搜索或曲库助手筛选，再核对封面、标签和歌词差异。AI 统计可查看用量、估算费用、撤销已记录的修改。[模型、统计与备份](docs/epsilon-ai.md) |
| **让桌面更像自己的** | 以兰紫为起点，自定义分页面背景、液态玻璃、字体和色彩。可添加自适应桌面小组件、跨应用歌词和自选图标快捷方式。[主题与布局](docs/epsilon-visual.md) |

### 联网与隐私

- bilibili、YouTube、在线歌词与资料库均有独立入口。YouTube 的视频搜索、试听和完整音轨下载分别验证。**目前仍有公开样本能搜到但无法取得音轨**。遇到限制可打开原视频，或核对同一录音的开放授权副本。[音源测试详情](docs/epsilon-media.md)
- 曲库助手在本机筛选歌曲。模型请求使用你配置的服务。请在联网确认时核对将发送的内容。调用统计不保存请求正文，撤销记录会保存修改前的字段和图片。
- 曲库 ZIP 不包含音频、密钥或目录授权，文件本身未加密。写回原音频前请备份。仅下载、使用和分享有权处理的作品。

## 选择安装包

**v0.1.6 正式版**支持 Android 10 及以上。大多数手机选择 **arm64-v8a**，不确定架构可选通用包。安装编号为 `11`，沿用原发布证书，已安装 v0.1.5 或 v0.1.6-beta 的用户可直接覆盖安装。[正式版更新说明](docs/releases/v0.1.6.md)

| 下载文件 | 适用设备 |
| --- | --- |
| [Semplice-0.1.6-arm64-v8a.apk](https://github.com/hair-0/Semplice/releases/download/v0.1.6/Semplice-0.1.6-arm64-v8a.apk) | 64 位 ARM 手机和平板 |
| [Semplice-0.1.6.apk](https://github.com/hair-0/Semplice/releases/download/v0.1.6/Semplice-0.1.6.apk) | 通用，包含四种架构 |
| [Semplice-0.1.6-armeabi-v7a.apk](https://github.com/hair-0/Semplice/releases/download/v0.1.6/Semplice-0.1.6-armeabi-v7a.apk) | 32 位 ARM |
| [Semplice-0.1.6-x86_64.apk](https://github.com/hair-0/Semplice/releases/download/v0.1.6/Semplice-0.1.6-x86_64.apk) | 64 位 x86 设备或模拟器 |
| [Semplice-0.1.6-x86.apk](https://github.com/hair-0/Semplice/releases/download/v0.1.6/Semplice-0.1.6-x86.apk) | 32 位 x86 设备或模拟器 |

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

按 ABI 生成五个独立 APK。项目发布时会核对原发布证书。为自己的分支签名时，请换用自己的证书指纹和密钥。以下命令需要 Python 3、PKCS#12 密钥库和本地密码文件，密钥库及密码不提交到 Git。

~~~sh
./gradlew -PsempliceAbiApks=true :app:assembleRelease
python3 tools/sign_release_apks.py \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --keystore "$RELEASE_KEYSTORE" --alias "$RELEASE_KEY_ALIAS" \
  --password-file "$RELEASE_PASSWORD_FILE" \
  --expected-cert-sha256 b17603ab05ad28d5c7912af07764b8699747db4f064199bcbca788ece4744d6e
~~~

签名包与 `SHA256SUMS` 位于 `build/deliverables/v<versionName>/`，本版的输出目录为 `build/deliverables/v0.1.7-epsilon/`，安装编号为 `15`。应用内更新优先选择与设备 ABI 匹配的正式版安装包，再尝试通用包，并验证摘要、应用身份、证书与安装编号。

## 项目与贡献

- [参与开发](CONTRIBUTING.md) · [报告问题](https://github.com/hair-0/Semplice/issues/new/choose) · [安全反馈](SECURITY.md)
- [版本验证](docs/verification-v0.1.7-epsilon.md) · [许可与设计参考](THIRD_PARTY_NOTICES.md) · [后续方向](docs/roadmap.md)
- Semplice 自有代码按 [GPL-3.0-only](LICENSE) 提供。四款内置流动渐变由应用实时绘制。第三方字体、组件及测试音频保留各自的授权。
