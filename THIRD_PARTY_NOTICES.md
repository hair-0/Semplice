# 第三方来源与图标

Semplice 独立实现。工作区中的 Melox、MusicFree 与 PixelPlayer 分别用于观察界面布局、音源工作流及本地播放行为。未复制三者的应用源码、资源、构建补丁或私有依赖。 [Melox](https://github.com/Inefy-03/Melox)、[MusicFree](https://github.com/maotoumao/MusicFree)、[PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer)

- 启动器和界面标识来自用户提供的 Semplice Aria 五线谱图标包。使用 SVG 的原有路径生成 Android 资源。 [生成工具](tools/android_icon.py)
- 底部组件使用 Miuix，折射用 Kyant 的 Backdrop，均使用公开的 Apache-2.0 发行版。 [Miuix](https://github.com/compose-miuix-ui/miuix)、[Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)
- 应用依赖 AndroidX、Kotlinx Serialization 和 OkHttp。固定版本见 app/build.gradle.kts。 [AndroidX](https://developer.android.com/jetpack/androidx)、[Kotlinx Serialization](https://github.com/Kotlin/kotlinx.serialization)、[OkHttp](https://github.com/square/okhttp)
- 示例清单链接的 Emotional Piano 为 triangelx 的 CC0 作品。原件只用作设备测试 APK 的 HTTPS 下载样本，不打包进应用 APK。四段格式兼容性正弦波样本另外由测试脚本生成。 [CC0 音频](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)、[测试样本生成脚本](tools/audio_fixtures.sh)
