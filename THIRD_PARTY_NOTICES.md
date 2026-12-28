# 第三方来源与图标

Semplice 主体独立实现。0.2.0 的 `design/BottomChrome.kt` 和 `design/LiquidPill.kt` 改编自 Melox 中单独标注 Apache-2.0 的 `LiquidGlassNavigationBar.kt`、`InteractiveHighlight.kt` 和 `DampedDragAnimation.kt`。保留了 compose-miuix-ui 贡献者的版权声明及 Kyant0/AndroidLiquidGlass 的来源说明。改编更换为公开 Backdrop API，调整了手势仲裁、四栏导航、文字对比度和实体回退。未引入 Melox 的 GPL 文件、私有依赖或构建补丁。MusicFree 和 PixelPlayer 只作为设置分组与本地播放行为的参考。 [Melox](https://github.com/Inefy-03/Melox)、[MusicFree](https://github.com/maotoumao/MusicFree)、[PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer)

- 无封面播放页使用 v0.1.3 的 Aria 高音符号和波浪线矢量图。安装包和桌面使用橘红色留声机。自定义快捷方式的图片由用户提供。
- 早期底栏使用 Miuix。v1.0.2-alpha 改用 Compose Material，折射与磨砂共用 Kyant 的 Backdrop。上述项目均采用 Apache-2.0 许可。 [Miuix](https://github.com/compose-miuix-ui/miuix)、[Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)
- 元数据写回使用 Kyant0 的 Android TagLib 1.0.6（Apache-2.0 封装）。原生 TagLib 源码有 LGPL 2.1 或 MPL 1.1 两种许可可选。 [Android TagLib](https://github.com/Kyant0/taglib)、[TagLib](https://github.com/taglib/taglib)
- 播放详情、主题背景、首页入口和歌单布局参考 MusicFree v1.0.0，B 站插件参考 MusicFreePlugins 的搜索与解析分工。均用 Semplice 的原生 Kotlin 和 Compose 独立实现，未使用参考项目的源码、插图或图标。 [MusicFree v1.0.0](https://github.com/maotoumao/MusicFree/releases/tag/v1.0.0)、[B 站插件参考](https://github.com/maotoumao/MusicFreePlugins/tree/master/plugins/bilibili)
- 模型厂商的选择参考 OpenCode。 [厂商配置](https://opencode.ai/docs/providers/)
- v0.1.4 的底栏分层与选中胶囊参考 FlClash，二级页面和项目菜单参考 Glasmio，使用原生 Compose 和 Backdrop 实现。 [FlClash](https://github.com/chen08209/FlClash) · [Glasmio](https://github.com/NEORUAA/Glasmio)
- 历史版本的磨砂效果使用 Haze 1.6.10（Apache-2.0），界面图标由 Lucide 0.468.0 的 SVG 转为 Android 向量资源，完整许可随 APK 分发。 [Haze](https://github.com/chrisbanes/haze) · [Lucide](https://lucide.dev/license)
- 霞鹜文楷 Regular、Inter 和 Crimson Text 依 SIL Open Font License 1.1 分发。字体许可可在应用内的开源许可页查看。 [Noto CJK](https://github.com/notofonts/noto-cjk) · [Google Fonts](https://github.com/google/fonts)
- 应用依赖 AndroidX、Kotlinx Serialization 和 OkHttp。固定版本见 app/build.gradle.kts。 [AndroidX](https://developer.android.com/jetpack/androidx)、[Kotlinx Serialization](https://github.com/Kotlin/kotlinx.serialization)、[OkHttp](https://github.com/square/okhttp)
- 示例清单链接的 Emotional Piano 为 triangelx 的 CC0 作品。原件用于设备测试 APK 的 HTTPS 下载验证和 README 演示，不打包进应用 APK。四段格式兼容性正弦波样本另外由测试脚本生成。 [CC0 音频](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)、[测试样本生成脚本](tools/audio_fixtures.sh)

## Dancing Script

Semplice includes the [Dancing Script](https://github.com/google/fonts/tree/main/ofl/dancingscript)
font from Google Fonts for its wordmark. It is distributed under the SIL Open Font License 1.1.
The original license is included in `app/src/main/assets/licenses/OFL-Dancing-Script.txt`.

## 可选字体和在线资料

扩展字体由用户在设置中按需下载。Roboto、Lora、Source Sans 3、Noto Sans SC、Noto Serif SC 和得意黑使用 SIL Open Font License 1.1，应用按固定版本及 SHA-256 校验下载文件。 [Google Fonts](https://github.com/google/fonts) · [霞鹜文楷](https://github.com/lxgw/LxgwWenKai) · [得意黑](https://github.com/atelier-anchor/smiley-sans)

音乐目录与歌词从各服务查询。AMLL 的时间轴由社区贡献，具体权属与署名以对应作品和上游记录为准。 [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) · [MusicBrainz](https://musicbrainz.org/) · [LRCLIB](https://lrclib.net/)

- 旧版 YouTube SABR 音轨读取曾使用 googlevideo 5.2.0（MIT）和 Protobuf-ES 2.17.0（Apache-2.0，含 BSD 声明）。v1.0.0 播放器不再内置该音源。[googlevideo](https://github.com/LuanRT/googlevideo) · [Protobuf-ES](https://github.com/bufbuild/protobuf-es)
- 中文字体保留完整 OpenType 字形，使用 XZ for Java 1.10（0BSD）读取压缩资产。[XZ for Java](https://github.com/tukaani-project/xz-java)

## v1.0.2-alpha 交互与实现参考

- 底栏受力形变、手势与弹簧过渡参考 [FlClash](https://github.com/concord-net/FlClash/blob/main/.agents/liquid-glass.md)、[AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidBottomTabs.kt)、[Compose 动画](https://developer.android.com/develop/ui/compose/animation/customize)和 [Android 触觉反馈](https://developer.android.com/develop/ui/views/haptics/haptics-apis)。
- 跨尺寸列表布局参考 [Now in Android](https://github.com/android/nowinandroid)。开屏、媒体文件授权和打包选项分别参考 Android 的[开屏接口](https://developer.android.com/develop/ui/views/launch/splash-screen)、[共享媒体](https://developer.android.com/training/data-storage/shared/media)和[缩减 APK](https://developer.android.com/topic/performance/reduce-apk-size)说明。

## v0.1.7-beta 设计及协议参考

以下项目用于核对平台行为、交互模式或公开格式。此版本继续使用项目已有的 AndroidX、Media3、Backdrop、Haze 和 Miuix 依赖。新增的 `smp_*.xml` 图标和玻璃着色器在本项目中绘制、编写。

- 列表手势、居中及折叠分组参考 [AndroidX Compose 与 Preference](https://github.com/androidx/androidx)、[Immich 缩放修复](https://github.com/immich-app/immich/pull/22237)。目录跳转参考 [Material Files](https://github.com/zhanghai/MaterialFiles) 与 [DocumentsUI](https://github.com/GrapheneOS/platform_packages_apps_DocumentsUI) 的目录 Intent。
- 音乐库布局和统计参考 [PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer)、[Metrolist](https://github.com/MetrolistGroup/Metrolist)、[Miuix](https://github.com/compose-miuix-ui/miuix)。悬浮歌词及同步歌词参考 [AirLyrics](https://github.com/AirLyrics/AirLyrics)、[AMLL TTML 规范](https://github.com/amll-dev/applemusic-like-lyrics/blob/main/packages/docs/src/content/docs/en/guides/lyric/ttml.md)、[AMLL Compose](https://github.com/RedSTARO/AMLL_Jetpack_Compose)。
- 视频和音频播放参考 [Media3](https://github.com/androidx/media)，动图和渐变参考 [Coil](https://github.com/coil-kt/coil)、[HypnoticCanvas](https://github.com/mikepenz/HypnoticCanvas)。玻璃光照与形变参考 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)、[Meniscus](https://github.com/zainbits/meniscus)。
- 语音识别协议参考 [OpenAI](https://platform.openai.com/docs/guides/speech-to-text)、[通义千问](https://help.aliyun.com/zh/model-studio/qwen-asr-api-reference)、[硅基流动](https://docs.siliconflow.cn/docs/api/audio-transcriptions-post)、[Groq](https://console.groq.com/docs/speech-to-text) 及 [Groq API Cookbook](https://github.com/groq/groq-api-cookbook)。应用不捆绑外部模型、密钥或服务端代码。

## v0.1.7-gamma 参考与许可

- 本地索引和署名消歧参考 [MusicBrainz Picard](https://github.com/metabrainz/picard)、[Navidrome](https://github.com/navidrome/navidrome) 和 [MusicBrainz 查询字段](https://musicbrainz.org/doc/MusicBrainz_API/Search)。在线资料来源包括 [MusicBrainz](https://musicbrainz.org/doc/About/Data_License)、[Wikidata](https://www.wikidata.org/wiki/Wikidata:Licensing) 和 [Apple 搜索服务](https://developer.apple.com/library/archive/documentation/AudioVideo/Conceptual/iTuneSearchAPI/index.html)。发行资料与外部链接在应用内标注来源。
- 音频分流参考 [AndroidX Media3](https://github.com/androidx/media) 的 TeeAudioProcessor。频谱的基 2 FFT 改编自 [Project Nayuki](https://github.com/nayuki/Nayuki-web-published-code/tree/master/free-small-fft-in-multiple-languages)，MIT 许可和版权声明随应用收录于 [NOTICE](app/src/main/assets/licenses/NOTICE.txt)。下载封面与回读验证参考 [yt-dlp](https://github.com/yt-dlp/yt-dlp) 和 [TagLib](https://github.com/taglib/taglib)。
- 双语歌词、拖动预览和跨应用显示参考 [AMLL 歌词规范](https://github.com/amll-dev/amll-ttml-db/blob/main/instructions/ttml-specification-en.md)、[LDDC](https://github.com/chenmozhijin/LDDC)、[LrcView](https://github.com/wangchenyan/LrcView)、[AirLyrics](https://github.com/AirLyrics/AirLyrics) 和 [QQ 歌词的翻译字段示例](https://github.com/kenmingwang/azusa-player/issues/14)。
- 底栏效果对照 [FlClash](https://github.com/chen08209/FlClash)、[prism_ui](https://github.com/chen08209/prism_ui) 与 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)。Semplice 保留原生 Compose 和 Backdrop 实现，未打包 FlClash、prism_ui 的代码或素材。顶栏、按钮、进度指示和双指操作参考 [Now in Android](https://github.com/android/nowinandroid)、[AndroidX Compose](https://github.com/androidx/androidx/tree/androidx-main/compose) 和 [Immich 的缩放定位](https://github.com/immich-app/immich/pull/22237)。
- 像素舞台的人物和场景由本项目用 Canvas 绘制。帧图组织参考 [Aseprite 的帧表导出](https://github.com/aseprite/api/blob/main/api/command/ExportSpriteSheet.md)，导入参数采用本项目的简化 JSON 格式。

## v0.1.7-delta 参考与许可

- 底栏对照 [Melox 的导航栏与手势处理](https://github.com/Inefy-03/Melox/tree/4febe28c7097589bd6defb500142d7b0e916d9a5/app/src/main/java/com/melox/player/ui/component)，沿用原有 Backdrop 组件及署名。黑胶交互参考 [SmartisanMusic-Revived](https://github.com/Mangi-11/SmartisanMusic-Revived)。频谱的点阵、曲线与频段平滑参考 [audioMotion](https://github.com/hvianna/audioMotion-analyzer) 和 [CAVA](https://github.com/karlstav/cava)，用现有 FFT 与 Compose 绘制。
- 语言组合、筛选、桌面歌词与提示词管理分别参考 [LDDC](https://github.com/chenmozhijin/LDDC)、[Navidrome](https://github.com/navidrome/navidrome)、[AirLyrics](https://github.com/AirLyrics/AirLyrics)、[Langfuse](https://github.com/langfuse/langfuse)。预设指令及用户修改在本机保存。
- 艺人头像与封面编辑参考 [Retro Music](https://github.com/RetroMusicPlayer/RetroMusicPlayer)、[uCrop](https://github.com/Yalantis/uCrop)、[Android Image Cropper](https://github.com/CanHub/Android-Image-Cropper) 和 [TagLib](https://github.com/Kyant0/taglib)。Wikidata 的 [P18](https://www.wikidata.org/wiki/Property:P18) 指向的图像由 Wikimedia Commons 托管，具体作者及许可见各文件来源页面。
- 设置分组、选择控件、拖动及动画交接参考 [ComposePrefs3](https://github.com/JamalMulla/ComposePrefs3)、[Material Components](https://github.com/material-components/material-components-android)、[Reorderable](https://github.com/Calvin-LL/Reorderable)、[Coil](https://github.com/coil-kt/coil)。统计与缓存参考 [Metrolist](https://github.com/MetrolistGroup/Metrolist)。
- 流传输复用 [googlevideo](https://github.com/LuanRT/googlevideo) 和 [Media3](https://github.com/androidx/media)，断点恢复对照 [RFC 9110](https://www.rfc-editor.org/rfc/rfc9110.html#section-13.1.5)。本版未新增原生依赖或打包上述参考项目的素材。

## v0.1.7-epsilon 来源与分发

- 项目自有代码采用 [GNU GPL v3.0 only](LICENSE)。APK 内提供许可文本。原有第三方代码、库、字体和数据各自适用相应许可。四种内置动态渐变由 [WallpaperMotion.kt](app/src/main/java/app/semplice/player/design/WallpaperMotion.kt) 中的配色和图形生成，不依赖第三方壁纸。
- 中文默认字体为 [LXGW WenKai Regular](https://github.com/lxgw/LxgwWenKai/tree/f4cc16fa07f7d115135d203065e711d43c3076d3)，字体文件无字形裁减，以 XZ 压缩保存。附 [SIL OFL 1.1](app/src/main/assets/licenses/OFL-LXGW.txt)。
- 天气在用户手动输入城市并启用后请求。数据由挪威气象局 [MET Norway](https://api.met.no/) 提供，遵循 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。应用将天气类别映射到本地绘制的像素场景。
- 多声部歌词参考 [AMLL TTML 规范](https://github.com/amll-dev/amll-ttml-db/blob/main/instructions/ttml-specification-en.md)。词典导入器支持 [EDRDG 的 EDICT2 格式](https://www.edrdg.org/jmdict/edict_doc.html) 和 TSV。应用没有打包 EDICT2 或其他第三方词典。导入者应遵守所选词典的使用和署名条款。
- 播放器使用 [Media3](https://github.com/androidx/media) 的媒体库服务，参考 [Auxio](https://github.com/OxygenCobalt/Auxio) 和 [Android 桌面小组件示例](https://github.com/android/user-interface-samples/tree/main/AppWidget)。桌面图标使用 [ShortcutManager](https://developer.android.com/develop/ui/compose/system/shortcuts/creating-shortcuts) 支持的固定快捷方式。
- 艺人头像候选来自 MusicBrainz、Wikidata 和 Wikimedia Commons。图片以各文件页列出的作者、许可和署名要求为准。授权范围按图片核对。
- README 的演示曲库含 triangelx 创作的 [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)（CC0 1.0）。其他音频为测试代码合成的琶音，图案和示例文句由 [EpsilonShowcaseTest](app/src/androidTest/java/app/semplice/player/EpsilonShowcaseTest.kt) 生成。演示曲库只用于测试，不打包进用户安装的 APK。

## zeta 的设计与实现参考

- 探索按功能分组和管理入口参考 [MusicFree](https://github.com/maotoumao/MusicFree)。播放页的布局和封面选项参考 [Retro Music](https://github.com/RetroMusicPlayer/RetroMusicPlayer)，黑胶唱臂结构参考 [Technics SL-1200MK7](https://www.technics.com/uk/products/dj-series/sl-1200mk7.html)，由 Compose 绘制。
- 发行版本的组织参考 [MusicBrainz Picard](https://github.com/metabrainz/picard)，弹窗和选择列表沿用 [Compose Dialog](https://developer.android.com/develop/ui/compose/components/dialog) 与项目的玻璃面板。

## 内置插件

- 从播放器 v1.0.2 起，[内置插件的源码和图标](plugins/README.md)随本仓库维护。曲库健康检查由本项目开发。AI 曲库工具、批量操作台、听歌统计和 AI 统计的初版来自 [SempliceExtension-Public v1.0.0](https://github.com/hair-0/SempliceExtension-Public/tree/ade66b0691c3c0a87088e9473408dfba99044cac)。代码采用 [GPL-3.0-only](LICENSE)。每个 ZIP 均含可读的 JavaScript 源码、清单、图标和发行签名。
- 外部音乐目录的曲目信息、歌词和封面归相应权利人所有，详见[插件第三方说明](plugins/THIRD_PARTY_NOTICES.md)。

## v1.0.0 脚本运行环境

- [QuickJS-KT 1.1.3](https://github.com/dokar3/quickjs-kt/tree/v1.1.3) 使用 [Apache License 2.0](app/src/main/assets/licenses/Apache-2.0.txt)。原生库包含 [QuickJS](https://github.com/bellard/quickjs) 和 [C Vector](https://github.com/eteran/c-vector)。这两项的 MIT 许可与版权声明见随应用提供的 [NOTICE](app/src/main/assets/licenses/NOTICE.txt)。
