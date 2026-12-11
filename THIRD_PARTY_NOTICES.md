# 第三方来源与图标

Semplice 主体独立实现。0.2.0 的 `design/BottomChrome.kt` 和 `design/LiquidPill.kt` 改编自 Melox 中单独标注 Apache-2.0 的 `LiquidGlassNavigationBar.kt`、`InteractiveHighlight.kt` 和 `DampedDragAnimation.kt`。保留了 compose-miuix-ui 贡献者的版权声明及 Kyant0/AndroidLiquidGlass 的来源说明。改编更换为公开 Backdrop API，调整了手势仲裁、四栏导航、文字对比度和实体回退。未引入 Melox 的 GPL 文件、私有依赖或构建补丁。MusicFree 和 PixelPlayer 只作为设置分组与本地播放行为的参考。 [Melox](https://github.com/Inefy-03/Melox)、[MusicFree](https://github.com/maotoumao/MusicFree)、[PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer)

- 无封面播放页使用 v0.1.3 的 Aria 高音符号和波浪线矢量图。桌面可选亮色、暗色或 Miku 图标。
- 底部组件使用 Miuix，折射用 Kyant 的 Backdrop，均使用公开的 Apache-2.0 发行版。 [Miuix](https://github.com/compose-miuix-ui/miuix)、[Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)
- 元数据写回使用 Kyant0 的 Android TagLib 1.0.6（Apache-2.0 封装）。原生 TagLib 源码有 LGPL 2.1 或 MPL 1.1 两种许可可选。 [Android TagLib](https://github.com/Kyant0/taglib)、[TagLib](https://github.com/taglib/taglib)
- 播放详情、主题背景、首页入口和歌单布局参考 MusicFree v1.0.0，B 站插件参考 MusicFreePlugins 的搜索与解析分工。均用 Semplice 的原生 Kotlin 和 Compose 独立实现，未使用参考项目的源码、插图或图标。 [MusicFree v1.0.0](https://github.com/maotoumao/MusicFree/releases/tag/v1.0.0)、[B 站插件参考](https://github.com/maotoumao/MusicFreePlugins/tree/master/plugins/bilibili)
- 模型厂商的选择参考 OpenCode。 [厂商配置](https://opencode.ai/docs/providers/)
- v0.1.4 的底栏分层与选中胶囊参考 FlClash，二级页面和项目菜单参考 Glasmio，使用原生 Compose 和 Backdrop 实现。 [FlClash](https://github.com/chen08209/FlClash) · [Glasmio](https://github.com/NEORUAA/Glasmio)
- 磨砂效果使用 Haze 1.6.10（Apache-2.0），界面图标由 Lucide 0.468.0 的 SVG 转为 Android 向量资源，完整许可随 APK 分发。 [Haze](https://github.com/chrisbanes/haze) · [Lucide](https://lucide.dev/license)
- Noto Sans SC、Noto Serif SC、Inter 和 Crimson Text 依 SIL Open Font License 1.1 分发。字体许可可在应用内的开源许可页查看。 [Noto CJK](https://github.com/notofonts/noto-cjk) · [Google Fonts](https://github.com/google/fonts)
- 应用依赖 AndroidX、Kotlinx Serialization 和 OkHttp。固定版本见 app/build.gradle.kts。 [AndroidX](https://developer.android.com/jetpack/androidx)、[Kotlinx Serialization](https://github.com/Kotlin/kotlinx.serialization)、[OkHttp](https://github.com/square/okhttp)
- 示例清单链接的 Emotional Piano 为 triangelx 的 CC0 作品。原件只用作设备测试 APK 的 HTTPS 下载样本，不打包进应用 APK。四段格式兼容性正弦波样本另外由测试脚本生成。 [CC0 音频](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)、[测试样本生成脚本](tools/audio_fixtures.sh)

## Dancing Script

Semplice includes the [Dancing Script](https://github.com/google/fonts/tree/main/ofl/dancingscript)
font from Google Fonts for its wordmark. It is distributed under the SIL Open Font License 1.1.
The original license is included in `app/src/main/assets/licenses/OFL-Dancing-Script.txt`.

## 可选字体和在线资料

扩展字体由用户在设置中按需下载。Roboto、Lora、Source Sans 3、霞鹜文楷和得意黑使用 SIL Open Font License 1.1，应用按固定版本及 SHA-256 校验下载文件。 [Google Fonts](https://github.com/google/fonts) · [霞鹜文楷](https://github.com/lxgw/LxgwWenKai) · [得意黑](https://github.com/atelier-anchor/smiley-sans)

音乐目录与歌词从各服务查询。AMLL 的时间轴由社区贡献，具体权属与署名以对应作品和上游记录为准。 [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) · [MusicBrainz](https://musicbrainz.org/) · [LRCLIB](https://lrclib.net/)

- 公开 YouTube SABR 音轨读取使用 googlevideo 5.2.0（MIT）和 Protobuf-ES 2.17.0（Apache-2.0，含 BSD 声明）。本地 JavaScript 包可在 `tools/youtube` 运行 `npm ci && npm run build` 重建。[googlevideo](https://github.com/LuanRT/googlevideo) · [Protobuf-ES](https://github.com/bufbuild/protobuf-es)
- 中文字体保留完整 OpenType 字形，使用 XZ for Java 1.10（0BSD）读取压缩资产。[XZ for Java](https://github.com/tukaani-project/xz-java)
