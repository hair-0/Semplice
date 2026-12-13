<p align="center"><img src="docs/images/gram_light.png" alt="Semplice 应用图标" width="100"></p>

# Semplice

一款为自己的音乐文件设计的 Android 播放器。选好文件或音乐文件夹，就可以离线播放、建歌单、看同步歌词。元数据、旁置歌词和封面可以随音乐一起迁移。支持 Android 10 及以上，界面提供中文和 English。

[下载已发布的安装包](https://github.com/hair-0/Semplice/releases) · [更新日志](CHANGELOG.md) · [第三方许可与参考项目](THIRD_PARTY_NOTICES.md)

**当前开发版本为 [v0.1.7-delta](docs/releases/v0.1.7-delta.md)**。正式版仍为 v0.1.6，应用内更新只检查正式发布。测试版沿用正式版签名，安装前建议先导出配置、保留原始音频和歌词。Android 通常不允许直接降级安装。

## 从自己的曲库开始

1. 在「歌曲」轻点分划线右侧的曲库计数，或进入「设置 → 权限 → 音乐文件夹」。选择文件或文件夹后，Semplice 才会将这些音频加入曲库。通知音和系统铃声目录默认排除。
2. 点击歌曲开始播放。悬浮播放栏用强调色显示播放进度，可切歌、打开队列。歌曲页的放大镜可按歌名、歌手或专辑即时查找本地歌曲，支持简繁互搜。播放详情支持查看标签、音效、歌词以及定位到歌曲列表。音乐库中的歌单、专辑、艺人、文件夹和收藏默认按列表显示，可单独切换为网格。
3. 编辑元数据时，可选择仅保存在曲库或写入文件。对受 Android 管理的音频，系统有时会要求确认写入。授权音乐目录后，编辑器可在音频旁保存同名 `.lrc`。只读目录会保留应用内副本。
4. 在「设置 → 外观与主题」调整液态玻璃、磨砂、字号、壁纸、封面与进度条，并保存日夜预设。设置与音乐库各页可以继承全局样式。播放队列支持独立背景和透明度。

在歌曲首页、音乐库、探索和设置，双指合拢可显示更多条目，分开可放大。长按或轻点「⋮ → 歌曲操作」可前往所在目录。移除的歌曲可从「设置 → 权限 → 音乐文件夹 → 已从曲库移除」恢复。删除本地文件会影响其他播放器。

点击播放详情的音效图标，或在歌词页打开「更多 → 音效」，可以查看均衡器曲线，选择频段、预设或低音增强。可调项目取决于当前音频输出，设置随配置备份保存。

## 探索与歌词

- **在线音源**。bilibili 和 YouTube 有独立的插件开关、搜索记录和下载入口。搜索支持连续查询、翻页及重用近期结果。YouTube 直接下载使用来源提供的公开音轨。如原站限制访问，可在「下载管理 → 查找开放授权副本」中查看维基共享资源上明确引用该视频的文件。确认录音、署名和许可后，Semplice 会保存独立音轨和来源信息。
- **在线歌词**。可单独启停 LRCLIB、酷狗、AMLL 和 QQ 音乐。支持预览后导入时间轴或纯文本。QQ 音乐默认关闭。AMLL 使用歌曲的 Apple Music ID 读取原生 TTML。 [AMLL 歌词库](https://github.com/amll-dev/amll-ttml-db)
- **AI 曲库工具 (beta)**。从探索选择工具和歌曲，可查询并核对元数据、查找缺失封面、查找或整理歌词、按音频听写、切换歌名和歌词的语言。进入 AI 曲库工具设置可逐项编辑提示词和恢复默认。公开音乐目录无需密钥。模型辅助检索、翻译和音频听写使用用户配置的服务，上传音频前会单独确认。
- **批量操作台**。在「探索 → 批量操作台」选择多首歌曲，组合在线歌词和模型步骤。步骤支持拖动排序、保存方案、逐首确认或自动处理可靠匹配，执行时显示当前步骤和完成曲数。手动模式先展示差异，确认后才保存。批次沿用启动时的提示词。离开应用后可从上次完成的步骤继续。
- **听歌统计**。按日期、曲目、艺人和专辑查看实际收听时长与播放次数，支持隐藏图片，曲目名称随本地标签修改更新。可在基本设置关闭播放记录。
- **配置备份**。在设置中导出或恢复主题、字体、插件顺序、工作流方案、提示词和全局语言选择。备份文件含自定义提示词，请勿在提示词填写密钥。API 密钥和系统目录授权保留在本机。
- **语言显示**。歌词页的语言按钮可分别设置歌名、歌词主行和副行。单曲设置优先于全局设置，保存后的版本支持断网使用，显示版本可另存为 LRC。歌曲页支持按实际显示语言筛选。

## 试用 v0.1.7-delta

- **资料库**。点播放页的艺人或专辑，或进入「探索 → 资料库」。首次使用默认查询本地资料。允许联网后可查近三年的发行记录、简介和外部链接。同名与译名可人工关联、拆分或撤销，保留原文件标签。
- **播放与歌词**。点封面选静态或黑胶，单独决定大封面的形状。两种模式可分别开启歌名背后的真实频谱，共用样式和透明度。长按未锁定的桌面歌词可调字或关闭，定时按钮可让播放器在本曲结束后停止。
- **首页与音乐库**。在「外观与主题 → 像素舞台」更换主角或导入[角色帧图](docs/releases/v0.1.7-gamma.md#导入像素角色)。音乐库各栏目的列表和网格可分别双指缩放。
- **下载封面**。开启保留下载源封面后，新下载自动补图。已下载歌曲可通过下载管理的「检查缺失封面」预览和勾选，保留已有封面。要换图，请通过 AI 曲库工具确认新封面或从相册手动取景，保存时可选择仅在应用内显示。
- **听写**。进入「设置 → 插件管理 → AI 曲库工具」，单独选择听写服务。文本翻译和音频听写分别确认。连接测试只发送生成的静音样本。
- **外观**。可选择本地 MP4、GIF、动态 WebP 和内置流动渐变。支持按页面覆盖、背景对比度和玻璃倾斜响应。
- **播放**。点击播放页音量按钮，调整独立音量或 0.5× 至 2× 倍速。点击准心可在歌曲和队列中定位当前曲目。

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

按 ABI 生成五个独立 APK，使用原发布证书统一签名。以下命令需要 Python 3、PKCS#12 密钥库和本地密码文件，密钥库及密码不提交到 Git。

~~~sh
./gradlew -PsempliceAbiApks=true :app:assembleRelease
python3 tools/sign_release_apks.py \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --keystore "$RELEASE_KEYSTORE" --alias "$RELEASE_KEY_ALIAS" \
  --password-file "$RELEASE_PASSWORD_FILE" \
  --expected-cert-sha256 b17603ab05ad28d5c7912af07764b8699747db4f064199bcbca788ece4744d6e
~~~

签名包与 `SHA256SUMS` 位于 `build/deliverables/v<versionName>/`，本版的输出目录为 `build/deliverables/v0.1.7-delta/`，安装编号为 `14`。应用内更新优先选择与设备 ABI 匹配的正式版安装包，再尝试通用包，并验证摘要、应用身份、证书与安装编号。

## 开发

- **本地曲库**通过系统选择器接收入库授权。Room 保留分页索引和旧关联，MediaStore 只用于已选音频的标识、元数据和应用下载。
- **播放**由后台 Media3 会话管理。切换页面不重建播放队列，悬浮播放栏和全屏播放器共用播放进度，离开可见界面后暂停刷新。
- **插件**以 `PluginSearchProvider` 为扩展点，区分检索和播放解析。bilibili 用 BV 号与 CID 标识音轨。YouTube 解析公开直链与 SABR，协议读取器随 APK 提供。旧版的 [音源格式](docs/sources.md) 仅用于维护兼容数据。
- **AI** 由独立的元数据、歌词、封面、歌词排版和听写模块处理不同任务。密钥按厂商用 Android Keystore 加密保存，关闭总开关会停止正在进行的模型请求。服务说明见 [OpenCode 厂商配置](https://opencode.ai/docs/providers/) 和 [OpenAI 听写文档](https://developers.openai.com/api/docs/guides/speech-to-text)。

参见 [v0.1.7-delta 验证记录](docs/verification-v0.1.7-delta.md)、[v0.1.7-gamma 验证记录](docs/verification-v0.1.7-gamma.md)、[v0.1.7-beta 验证记录](docs/verification-v0.1.7-beta.md)、[v0.1.6 改进清单与验证记录](docs/verification-player-reliability.md)、[外观、音源与 AI 测试包](docs/verification-theme-ai-lyrics.md)、[播放界面回归](docs/verification-player-refresh.md)、[本地体验与 B 站联调](docs/verification-integration.md) 和 [第三方来源与图标](THIRD_PARTY_NOTICES.md)。
