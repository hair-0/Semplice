# Semplice

Semplice 是一个以本地曲库为主的 Android 音乐播放器。曲库、播放器和本地搜索不要求登录或联网。可导入静态音源清单，把有权下载的音乐保存到设备，随后离线播放。

## 安装与使用

1. 安装 debug APK。打开「曲库」后可允许应用查找设备上的音乐，也可以只选取单个音频文件。
2. 在曲库按歌曲、专辑、艺人或文件夹浏览。点曲目播放当前列表，点底部迷你播放器打开全屏控制和播放队列。收藏、歌单与播放进度保存在设备上。
3. 在「音源」导入 JSON 文件或 HTTPS 链接，也可点「添加 CC0 示例」。进入「搜索 → 音源目录」，找到曲目后点下载。任务状态和取消、重试入口在「音源 → 下载任务」。文件完成后进入本地曲库和系统的 Music/Semplice 目录。
4. Android 13 及以上默认开启底栏和迷你播放器的液态玻璃。在「设置」可切换实体样式，Android 12 及以上也可选用系统动态配色。

## 构建

需要 JDK 17、Android SDK 平台 37.0，以及 Build-Tools 36.0.0。最低运行版本为 Android 10（API 29），target SDK 为 36。Gradle Wrapper 固定版本并校验分发包。

~~~sh
sdkmanager 'platforms;android-37.0' 'build-tools;36.0.0' 'platform-tools'
./gradlew assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
~~~

通过 IDE 配置 SDK，或设置 ANDROID_HOME。首次构建需要访问 Google Maven、Maven Central 和 Gradle 分发站。仓库根目录的三个参考项目不参与构建。已生成的 Aria Android 图标也随工程交付，不需要安装图标工具。

## 开发

- **本地曲库**用 MediaStore 和系统文件选择器取得音频，Room 存储可分页索引、收藏和歌单。扫描在后台批量对比变更，封面仅在需要时读取和缓存。
- **播放**由后台 Media3 会话统一管理。UI 通过 MediaController 控制，播放位置刷新仅在全屏播放进度控件内进行。启动恢复上次可访问的队列并保持暂停。
- **音源和下载**在本机搜索静态目录，WorkManager 负责下载，MediaStore 在确认文件完整且是音频之后才发布。目录导入和用户触发的下载是两条独立的网络路径。
- **AI**只有 AiPlaylistAdvisor 接口和返回不可用的默认实现。没有模型 SDK、AI 页面或上传。

参见 [音源格式](docs/sources.md)、[验证报告](docs/verification.md) 和 [第三方来源与图标说明](THIRD_PARTY_NOTICES.md)。首版不支持 JS 音源、现有 MusicFree 插件、在线试听、标签回写、交叉淡入淡出或投屏。
