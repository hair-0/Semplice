# Semplice

Semplice 是面向本地音乐的 Android 播放器。播放、收藏、歌单和断点续播都保存在设备上，无需账号。联网搜索只保留插件接口，暂不提供插件安装或联网下载。

## 使用

- **歌曲**显示本机可播放曲目，可按标题、艺人或最近添加排序。点曲目开始播放，点迷你播放器打开全屏播放和队列。
- **音乐库**汇集专辑、艺人、文件夹、收藏和歌单。进入歌单后，用「添加歌曲」从本机挑选曲目。重命名、移除歌曲和删除歌单也在这里。
- **搜索**当前显示插件状态，可前往设置中的「插件管理」。
- **设置**按基本设置、外观、插件管理和关于分组。在「基本设置」切换 English 或简体中文、扫描音乐或导入单个文件。只有点「读取本机音频」才会请求 Android 的音频访问权限。
- **外观**可选浅色、深色或跟随系统。「桌面图标」单独选择浅色或深色 Aria 图标，不改变应用界面。Android 13 及以上默认显示液态玻璃，可关闭。按住选中的底栏气泡，左右拖动后松手即可切换栏目。实体底栏也支持相同手势。
- **关于 → 应用更新**可手动检查 GitHub 上的正式版本、下载并验证新版 APK。安装时按 Android 提示允许 Semplice 安装应用并确认更新。日常打开播放器不会自动检查或下载更新。

从 0.1.0 安装同签名版本会保留音乐、收藏、歌单、播放记录和已完成的下载。旧版未完成的下载会停止，0.2.0 不再提供旧 JSON 音源导入和重试入口。

## 发布更新

首次安装 0.3.0 需要手动覆盖已安装的同签名旧版。以后每个正式版本使用独立的 `vX.Y.Z` GitHub Release，将同一证书签名的通用 APK 命名为 `Semplice-X.Y.Z.apk`，并将该 Release 标为 Latest。每次发布同步递增 `versionCode`，使 APK 内的 `versionName` 与文件名一致。一个 Release 应只包含一个符合该命名的 APK。可附带 SHA-256 文本供手动验证，应用内更新使用 GitHub 附件元数据中的摘要。

当系统开启主题图标时，桌面可用系统颜色重绘 Aria 图标。切换浅色和深色后，部分启动器需要等待刷新或重新固定图标。

## 构建

需要 JDK 17、Android SDK 平台 37.0 和 Build-Tools 36.0.0。最低运行版本是 Android 10（API 29），target SDK 为 36。首次构建需要访问 Google Maven、Maven Central 和 Gradle 分发站。

~~~sh
sdkmanager 'platforms;android-37.0' 'build-tools;36.0.0' 'platform-tools'
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
~~~

通过 IDE 配置 SDK 或设置 ANDROID_HOME。工作区的参考项目不参与构建。Aria 图标已生成并随项目提交，不需要安装图标工具。

## 开发

- **本地曲库**使用 MediaStore 和系统文件选择器，Room 保存分页索引、收藏和歌单。封面按需读取并缓存。
- **播放**由后台 Media3 会话管理。切换页面不重建播放队列，进度刷新仅在全屏播放器需要时执行。
- **插件**以 `PluginSearchProvider` 为扩展点，结果通过插件、音源和曲目 ID 标识。正式版注册表为空。旧版的 [音源格式](docs/sources.md) 仅用于维护兼容数据。
- **AI**以 `AiPlaylistAdvisor` 为扩展点，目前不接入模型或上传数据。

参见 [0.3.0 验证](docs/verification-0.3.md)、[0.2.0 验证](docs/verification-0.2.md) 和 [第三方来源与图标](THIRD_PARTY_NOTICES.md)。
