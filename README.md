# Semplice

Semplice 是面向本地音乐的 Android 播放器。播放、收藏、歌单和断点续播都保存在设备上，无需账号。自带可选的 bilibili 音源插件，默认关闭。

## 使用

以下说明对应 [v0.1.2 源码](docs/releases/v0.1.2.md)。

- **歌曲**显示已入库曲目数，支持按标题或艺人排序及首字母跳转。右上角进入多选，可把歌曲添加到已有或新歌单，也可运行 AI 批量整理。「最近播放」和「下载管理」入口可在外观设置中隐藏。
- **音乐库**的右上角可调整栏目顺序和显示项。栏目条目支持置顶、名称排序和自定义顺序。歌单仍可切换本地和收藏，单曲和歌单均可更换封面。
- **搜索**在设置的插件管理中开启 bilibili 后，可输入关键词、BV 号或完整视频链接。× 重置当前搜索，不清除已保存历史。搜索历史及下载记录可多选删除，删除下载记录不会删除音频。遇到验证或限流按提示等待或前往 bilibili，官方 App 优先。网易云音乐目前只有入口。
- **基本设置 → 音乐文件夹**可选多个音频文件、添加音乐目录或手动重扫。在启动、回到前台和恢复播放时，不会发现新曲目。「扫描排除项」默认排除 Notification、Notifications、Ringtones 和 Alarms，可开关预设或添加自己的目录规则。旧版自动入库的曲目隐藏，重新导入后恢复原有歌单和收藏关联。
- **外观与主题**提供浅色、深色和独立的系统日夜绑定。浅色和深色可分别设置本地背景、模糊、可见度和卡片不透明度。主题强调色应用于当前底栏图标和文字及已开启开关。「桌面图标」可独立选择浅色或深色。Android 13 及以上默认显示可关闭的液态玻璃，按住选中的底栏气泡可拖动切换栏目。
- **播放器**保留封面和歌词双页。迷你播放器提供上一首和共享队列入口。队列编辑可批量拖动、收藏和移出，本地与在线收藏相互独立。全屏播放可调节音效或编辑元数据，本地曲目不显示评论。仅 bilibili 在线音频提供打开原视频看评论的入口。
- **设置 → 插件管理 → AI 曲库工具**可配置 OpenAI-compatible 或 Anthropic 服务。曲库多选后，通过公开资料源找歌词、封面或元数据，由模型匹配，确认后只更新 App 中的资料。调用需要自己的服务地址、模型和密钥。
- **关于 → 应用更新**可手动检查 GitHub 上的正式版本、下载并验证新版 APK。安装时按 Android 提示允许 Semplice 安装应用并确认更新。日常打开播放器不会自动检查或下载更新。

当系统开启主题图标时，桌面可用系统颜色重绘 Aria 图标。切换浅色和深色后，部分启动器需要等待刷新或重新固定图标。

## 下载与升级

`v0.1.2` 推送源码与标签，尚未发布 GitHub Release。下表是 [v0.1.0](docs/releases/v0.1.0.md) 的打包文件名，实际下载以 [GitHub Releases](https://github.com/hair-0/Semplice/releases) 的附件为准。Semplice 支持 Android 10 及以上，只需安装一个适合自己设备的 APK。

| APK | 适用设备 |
| --- | --- |
| `Semplice-0.1.0.apk` | 通用版，包含下列全部架构。不确定选哪个就用它 |
| `Semplice-0.1.0-arm64-v8a.apk` | 大多数近年的 Android 手机和平板 |
| `Semplice-0.1.0-armeabi-v7a.apk` | 较旧的 32 位 ARM 设备 |
| `Semplice-0.1.0-x86_64.apk` | 64 位 x86 设备或模拟器 |
| `Semplice-0.1.0-x86.apk` | 32 位 x86 设备或模拟器 |

发布 `v0.1.0` 时，显示版本从 `0.3.0` 重设为 `0.1.0`，Android 安装编号从 `3` 升为 `4`。已有同签名的旧版可手动覆盖安装并保留数据，`0.3.0` 内的更新检查不会提示显示版本更低的 `0.1.0`。已停用的旧 JSON 音源不再提供导入和重试入口。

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
- **插件**以 `PluginSearchProvider` 为扩展点，区分搜索、分 P 和音轨解析。B 站插件用 BV 号与 CID 标识音轨，播放和下载时再解析地址。没有外部脚本运行时。旧版的 [音源格式](docs/sources.md) 仅用于维护兼容数据。
- **AI**由独立协议适配器接入模型，用 LRCLIB、MusicBrainz 和 Cover Art Archive 查询候选。密钥用 Android Keystore 加密保存，只有用户主动测试连接或运行整理时才发请求。

参见 [本轮验证](docs/verification-player-refresh.md)、[本地体验与 B 站联调验证](docs/verification-integration.md) 和 [第三方来源与图标](THIRD_PARTY_NOTICES.md)。
