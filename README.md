# Semplice

Semplice 是面向本地音乐的 Android 播放器。播放、收藏、歌单和断点续播都保存在设备上，无需账号。自带可选的 B 站音源插件，默认关闭。

## 使用

- **歌曲**显示本机可播放曲目数，可按标题、艺人或最近添加排序。按标题或艺人排序时可用右侧字母栏跳转，支持中文拼音首字母。可在外观中关闭字母栏。
- **音乐库**汇集专辑、艺人、文件夹、收藏、歌单和下载。长按分类标签并拖动即可换序。进入歌单后可添加、移除曲目或重命名歌单。
- **搜索**在「设置 → 插件管理」开启哔哩哔哩后，可输入关键词、BV 号或正式视频链接。可在后台播放公开音轨，或下载到本机，下载进度在「音乐库 → 下载」查看。
- **基本设置**可切换 English 或简体中文、扫描本机音乐、导入歌曲或选择要递归扫描的音乐文件夹。只有点「读取本机音频」才会请求全曲库读取权限。文件夹扫描仅使用文件选择器授予的访问范围。
- **外观与主题**提供 Aria 浅色、深色预览卡和独立的系统日夜绑定。主题色应用于当前底栏文字与已开启开关。「桌面图标」仍可独立选择浅色或深色。Android 13 及以上默认显示可关闭的液态玻璃。按住选中的底栏气泡可拖动切换栏目。
- **全屏播放器**在底部提供播放、跳转和队列控制。右上角可查看和编辑歌曲元数据。默认仅在 Semplice 内生效。在基本设置开启写回后，可将标题、艺人和专辑写入受支持的 MP3、FLAC 和 M4A。
- **关于 → 应用更新**可手动检查 GitHub 上的正式版本、下载并验证新版 APK。安装时按 Android 提示允许 Semplice 安装应用并确认更新。日常打开播放器不会自动检查或下载更新。

当系统开启主题图标时，桌面可用系统颜色重绘 Aria 图标。切换浅色和深色后，部分启动器需要等待刷新或重新固定图标。

## 下载与升级

当前版本为 [v0.1.0](docs/releases/v0.1.0.md)，支持 Android 10 及以上。只需要安装其中一个 APK。

| APK | 适用设备 |
| --- | --- |
| `Semplice-0.1.0.apk` | 通用版，包含下列全部架构。不确定选哪个就用它 |
| `Semplice-0.1.0-arm64-v8a.apk` | 大多数近年的 Android 手机和平板 |
| `Semplice-0.1.0-armeabi-v7a.apk` | 较旧的 32 位 ARM 设备 |
| `Semplice-0.1.0-x86_64.apk` | 64 位 x86 设备或模拟器 |
| `Semplice-0.1.0-x86.apk` | 32 位 x86 设备或模拟器 |

这一版的显示版本从 0.3.0 重设为 0.1.0，但 Android 安装编号从 3 升为 4。已有同签名的旧版可直接手动覆盖安装，不需要卸载，音乐、收藏、歌单、播放记录和已完成的下载会保留。旧版内的更新检查不会提示这个显示版本更低的更新。已停用的旧 JSON 音源不再提供导入和重试入口。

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

签名后的 APK 和 `SHA256SUMS` 位于 `build/deliverables/vX.Y.Z/`。把它们作为同一 GitHub Release 的附件上传，使用对应的 `vX.Y.Z` 标签并将正式 Release 标为 Latest。**通用包保持命名为 `Semplice-X.Y.Z.apk`**，不要加 `-universal`。应用内更新只识别这一文件名，并使用 GitHub 附件元数据中的 SHA-256 摘要校验下载。后续版本从 `v0.1.1` 继续递增，每次也独立递增 `versionCode`。

## 开发

- **本地曲库**使用 MediaStore 和系统文件选择器，Room 保存分页索引、收藏和歌单。封面按需读取并缓存。
- **播放**由后台 Media3 会话管理。切换页面不重建播放队列，进度刷新仅在全屏播放器需要时执行。
- **插件**以 `PluginSearchProvider` 为扩展点，区分搜索、分 P 和音轨解析。B 站插件用 BV 号与 CID 标识音轨，播放和下载时再解析地址。没有外部脚本运行时。旧版的 [音源格式](docs/sources.md) 仅用于维护兼容数据。
- **AI**以 `AiPlaylistAdvisor` 为扩展点，目前不接入模型或上传数据。

参见 [本地体验与 B 站联调验证](docs/verification-integration.md)、[0.3.0 验证](docs/verification-0.3.md)、[0.2.0 验证](docs/verification-0.2.md) 和 [第三方来源与图标](THIRD_PARTY_NOTICES.md)。
