# 独立构建 Semplice

当前源码为 [v1.0.3-beta（26）](releases/v1.0.3-beta.md)，仅在本地归档。[本轮验证与设备测试](verification-v1.0.3-beta.md)。公开预发布版为 [v1.0.3-alpha（25）](releases/v1.0.3-alpha.md)。从 [GitHub 预发布页](https://github.com/hair-0/Semplice/releases/tag/v1.0.3-alpha) 下载 APK 或对应源码 ZIP。

首次构建需要网络下载 Gradle 和依赖。使用 JDK 17、Android SDK Platform 37.0、Build Tools 36.0.0，并通过 `ANDROID_HOME` 或 `local.properties` 指定 SDK 路径。最低系统为 Android 10。

需要压缩原生库时可安装 [NDK r28c](https://developer.android.com/build/releases/agp-9-4-0-release-notes)（`ndk;28.2.13676358`）。Android Gradle 插件用它去除原生库中不参与运行的符号。只使用预编译依赖时也能在没有 NDK 的环境构建，此时部分安装包可能略大。要复核同等体积，请在首次发行构建前安装该版本。

## 构建与验证

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:lintRelease :app:checkDebugDuplicateClasses :app:checkReleaseDuplicateClasses :app:checkDebugAndroidTestDuplicateClasses
node sdk/test.mjs
node plugins/tests/plugins.test.mjs
python3 sdk/test_pack.py
python3 tools/test_bundled_plugins.py
python3 tools/test_app_resources.py
python3 tools/benchmark_library.py
python3 tools/test_sign_release_apks.py
for plugin in app/src/main/assets/plugins/*.zip; do
  python3 sdk/pack.py "$plugin" --require-signature
done
python3 tools/check_bundled_plugins.py app/build/outputs/apk/debug/app-debug.apk
python3 tools/check_apk_libraries.py app/build/outputs/apk/debug/app-debug.apk
python3 tools/check_apk_resources.py --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2" app/build/outputs/apk/debug/app-debug.apk
```

本机保留了 v1.0.1 和 v1.0.2 正式通用 APK 时，可额外运行[旧插件升级测试](../app/src/test/java/app/semplice/player/script/ReleasedPluginsTest.kt)。若目录中还有 v1.0.2-alpha、v1.0.2-beta 或 v1.0.3-alpha 通用 APK，也会验证各版插件升级至 AI 曲库工具 1.0.5 和批量操作台 1.0.4 的路径。测试只读打开旧 APK，在临时目录分别模拟已授权和已卸载的插件升级、回退与重启。没有设置环境变量时会跳过这一项。用 `--rerun` 避免复用没有旧包时的测试结果。如果另有构建 19 的候选 APK，可将 `SEMPLICE_TEST_BUILD_19_APK` 指向它的绝对路径，额外验证四个 1.0.1 版插件的迁移。请勿将这个变量指向构建 21 的同名正式包。

```sh
SEMPLICE_TEST_RELEASES="$PWD/releases" ./gradlew :app:testDebugUnitTest --rerun
```

调试包位于 `app/build/outputs/apk/debug/`。若同一次 Gradle 调用带上了 `-PsempliceAbiApks=true`，调试包也会按架构拆分。此时把以上三条 APK 检查命令中的 `app-debug.apk` 改成 `app-universal-debug.apk`。

调整资源目录后，如果 APK 缺少默认图标，请先运行 `./gradlew :app:clean` 再重建。CI 与正式签名、归档复核流程会读取实际资源表，检查 Android 10 的兼容图标、Android 13 的主题图标及所引用的图层。SDK 测试使用 Node.js 22 或更新版本、Python 3 和 OpenSSL。示例和模板只用于开发，不会被打进应用。

## 默认插件

五个内置插件在 [plugins/extensions/](../plugins/README.md) 开发。对应的签名 ZIP 和 `SHA256SUMS` 位于 `app/src/main/assets/plugins/`。构建不依赖外部插件仓库或签名私钥。CI 核对源码、图标与 ZIP 内容，验证签名和固定的清单摘要，并检查 APK 中的文件集合。

发布插件时，先递增该插件的清单版本。用仓库外的发行密钥打包，保留其他插件原包。更新 `PackageStore.kt` 的 `BUNDLED_RELEASES`，将已发版本的摘要保留在 `previous` 中。同步检查首页授权提示，更新校验文件和 `tools/check_bundled_plugins.py` 中的 `INDEX_SHA256`。[插件开发说明](../plugins/docs/development.md)列出具体流程。私有插件通过各自的授权渠道单独分发。

使用 `tools/benchmark_library.py` 在本机 SQLite 加载最新的 Room 架构，检查一万和五万首合成曲目的首尾页顺序、全量 ID 顺序及索引命中。另用三万和十五万条收听记录核对排行的首尾页、历史名称和索引查询。耗时用于本地对比，CI 检查结果及查询计划。

在专用模拟器上安装调试包及测试包后，执行以下命令检查脚本隔离、超时、取消、图片解码和本地文件导入。

```sh
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class app.semplice.player.script.EngineDeviceTest,app.semplice.player.script.PackageDeviceTest,app.semplice.player.script.StatisticsDeviceTest,app.semplice.player.UpdatePipelineTest,app.semplice.player.UpdateOverlayTest,app.semplice.player.PluginChartTest,app.semplice.player.BubbleTabsDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class app.semplice.player.LibraryUpgradeTest,app.semplice.player.LibrarySectionsTest,app.semplice.player.ArchiveTransferDeviceTest,app.semplice.player.CollectionDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class app.semplice.player.PlaylistArchiveDeviceTest,app.semplice.player.PlaylistUiDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

歌单测试同时覆盖从 Room 11 直接升级到 13 和从 12 重建歌单表的路径。前者检查顺序、收藏和封面，后者检查新歌单不会误用旧图片。另核对曲库 ZIP 的歌单单独恢复、重复导入、M3U 交换及列表页面重建。

以下命令验证应用内歌词保存、封面预览复用和下载任务。使用测试包的合成音频、生成的图片和本机 HTTPS 服务，无需访问外部音频或歌词来源。

```sh
runner=app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class 'app.semplice.player.script.OnlineLyricsDeviceTest#appOnlySaveSurvivesMissingFolderAndStaleBilingualPreview,app.semplice.player.script.ArtworkImportDeviceTest' "$runner"
adb shell am instrument -w -e class 'app.semplice.player.PluginMediaDeviceTest#playbackRefreshesOnceSeeksAndStopsOnRevocation,app.semplice.player.PluginMediaDeviceTest#bothPluginWorkersRetryMirrorsPublishOnceAndPlayWithoutServer' "$runner"
```

可选的签名插件测试只在专用空白模拟器上运行，使用有权访问的外部插件原包。公开构建和默认测试无需这些 ZIP。将 `LYRICS_ZIP` 指向签名歌词插件 1.0.3 的完整路径。下列步骤将测试包的 `qa.wav` 与原创时间轴用作同名示例。第一轮在隔离脚本进程中模拟来源响应并确认导入，保留测试曲目。强制停止后另起进程，离线核对磁盘中的歌词与时间点并清理测试记录。检查测试报告中是否有跳过的用例。

```sh
runner=app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell run-as app.semplice.player mkdir -p cache/qa-input
adb shell -T 'run-as app.semplice.player sh -c "cat > cache/qa-input/online-lyrics-1.0.3.zip"' < "$LYRICS_ZIP"
adb shell am instrument -w -e lyricRestart save -e class 'app.semplice.player.script.OnlineLyricsDeviceTest#signedLookupPreviewImportAndReload' "$runner"
adb shell am force-stop app.semplice.player
adb shell am instrument -w -e lyricRestart verify -e class 'app.semplice.player.script.OnlineLyricsDeviceTest#coldStartReadsConfirmedLyricsOffline' "$runner"
```

若另有两个签名音源插件 1.0.3，按原文件名放入同一测试目录，再运行 `PluginMediaDeviceTest#releaseScriptsResolveMirrorsAndAssembleOneSyntheticSegment`。三个外部插件同时备有 1.0.1、1.0.2 和 1.0.3 时，将九个 ZIP 放入该目录，运行 `script.ExternalSearchDeviceTest#signedSearchUpgradesRunInsideTheIsolatedEngine` 核对跨版本升级、权限、分页和重试。检查完成后弃用该模拟器快照。模拟响应只能验证客户端逻辑，实际分流、原站访问及设备压感需分别验证。此前的测试范围见 [v1.0.2-beta 验证记录](verification-v1.0.2-beta.md)。

使用以下命令检查均衡器、输出设备切换和设置恢复。系统不提供可控均衡器时，第一条命令中的硬件曲线测试会跳过。第二条会通过播放界面检查能否调节选中的频段，或者显示对应的不可用提示。

```sh
adb shell am instrument -w -e class app.semplice.player.AudioEffectsDeviceTest,app.semplice.player.ReliabilityDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class 'app.semplice.player.PlayerSmokeTest#equalizerFromPlayingTrackAdjustsTheSelectedBand' app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

以下测试会在空白模拟器上临时安装一个无权限的示例插件，播放并暂停一首合成 WAV，选中「探索 → 外部」，连续重建两次页面。检查筛选、底栏、暂停曲目及播放状态后清理示例。另两项会检查横滑、点击和拖动的选择结果。

```sh
adb shell am instrument -w -e class 'app.semplice.player.PlayerSmokeTest#recreatingExploreKeepsExternalFilterAndPausedTrack,app.semplice.player.PlayerSmokeTest#swipingThePageAndTappingTheDockKeepTheSameSelection,app.semplice.player.PlayerSmokeTest#draggingFromAnUnselectedTabCommitsTheFingerDestinationOnlyOnRelease' app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

在没有个人数据的全新模拟器上检查本地播放与大曲库。安装时不加 `-g`，不要授予读取全部音乐的权限。先检查应用创建的四种格式和删除同步，再检查窄屏索引与一万首曲目的定位。最后一项会生成临时曲目，在切页时循环播放测试 WAV，以免软件渲染慢于音频长度而自然切歌。建议逐项运行，设备耗时不作真机性能指标。

```sh
adb shell am instrument -w -e class 'app.semplice.player.PlayerSmokeTest#playsFourFormatsAndRemovesDeletedTracksWithoutWholeLibraryPermission' app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class 'app.semplice.player.LibraryInteractionTest#compactAlphabetRailUsesOneHitTargetForEachDisplayedLetter' app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class 'app.semplice.player.PlayerSmokeTest#scrollsTenThousandRowsAndPreservesScrollAndPlaybackAcrossTabs' app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

在独立进程中检查桌面小组件与本地日志。小组件测试会加载系统 `RemoteViews`，按横竖屏和文字方向反复切换尺寸，并在内存数据库中模拟关闭历史、取消收藏和清空记录。定时开播预览测试仅核对下次日期和无效目标，不设置系统闹钟。日志测试使用独立临时目录。

```sh
adb shell am instrument -w -e class app.semplice.player.WidgetLayoutDeviceTest,app.semplice.player.AlarmPreviewDeviceTest,app.semplice.player.LocalLogDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

冷启动检查要在独立的测试进程中执行。`coldWork` 用于核实打开界面前尚未初始化 WorkManager。测试会提交一个缺少用户下载标记的旧字体任务，确认它在离线状态下直接结束。

```sh
adb shell am instrument -w -e coldWork true -e class app.semplice.player.DeferredWorkDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

以下两项测试按顺序在全新、无个人数据的专用模拟器上运行。第一项检查默认入口、未授权状态和取消操作。第二项会实际授权并打开五个插件，随后撤销权限，保留已审核状态。

```sh
adb shell am instrument -w -e class 'app.semplice.player.PlayerSmokeTest#bundledPluginsAskForAccessBeforeRunning' app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e showcase true -e pluginsOnly true -e class app.semplice.player.EpsilonShowcaseTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

在同样的空白模拟器上，可为第二条命令增加 `-e chartDemo true`，用临时曲目信息和封面检查选歌、搜索与返回操作，并用模拟收听和调用记录检查趋势、占比和活动日历。另会检查插件内容是否延伸到悬浮底栏下方，分别记录统计首页及柱状图、折线图、环形图和日历。增加 `-e pillDemo true` 还会截取长按、拖动和取消后的底栏，核对取消手势后当前标签不变。观察气泡形变时，将专用模拟器的动画时长缩放设为 1 倍，启用页面动效并关闭省电模式。系统禁用动画时播放器会主动减少形变。测试收尾时会清理生成的记录和封面。可用 `-e showcaseLanguage zh-CN` 或 `-e showcaseLanguage en` 指定演示语言。

如果只检查导航和弹窗，可在没有授权插件、尚未添加音频的专用模拟器上单独运行以下测试。`emptyHost` 会跳过歌曲示例和插件授权。导航用例还会把分页宽度降至 0 再恢复，核对原选区并通过无障碍操作和横滑切换页面。弹窗测试在相反颜色的背景上分别检查两种主题，并读取弹窗自己的像素，核对各类弹窗的背景和文字对比度。

```sh
adb shell am instrument -w -e showcase true -e emptyHost true -e pillDemo true -e showcaseLanguage zh-CN -e class app.semplice.player.EpsilonShowcaseTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class app.semplice.player.LibraryInteractionTest,app.semplice.player.BubbleTabsDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

插件授权和健康检查使用另一台全新、无个人数据的模拟器。健康检查先从空曲库打开音乐文件夹管理，再写入两份测试音频，核对重复分组、只读对照和跨分类选择。AI 曲库工具先仅授予曲库和插件存储权限，选歌后再授权歌词，检查授权前后的歌曲和模式是否一致。测试停在发送前的确认页，不调用模型。退出时撤销插件权限，清理报告和测试音频。

```sh
adb shell am instrument -w -e healthDemo true -e grantDemo true -e class app.semplice.player.PluginAccessDeviceTest,app.semplice.player.HealthFlowDeviceTest,app.semplice.player.LocalLogDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

### 验证外观和播放背景

在无个人数据的专用模拟器上安装调试包和测试包。第一组检查面板滑块和实际窗口、气泡文字颜色与长按钮轮廓。第二组检查图册、草稿取消、应用和旧预设迁移。最后一组通过播放页和设置入口核对色值、三种布局、页面重建和放弃修改。

```sh
runner=app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class app.semplice.player.PanelSettingsDeviceTest,app.semplice.player.BubbleTabsDeviceTest "$runner"
adb shell am instrument -w -e class app.semplice.player.ThemeAlbumDeviceTest,app.semplice.player.DraftCommitDeviceTest "$runner"
adb shell am instrument -w -e class app.semplice.player.PageEditorDeviceTest "$runner"
```

另按[外观设置指南](releases/v1.0.3-alpha.md)在真机上对比浅色和深色、系统磨砂开启和不可用时的可读性。核对切换统一背景时的预览、取消及确认操作，再检查重启后的页面背景。测试范围见 [v1.0.3-alpha 验证记录](verification-v1.0.3-alpha.md)。

### 独立核对内嵌标签与封面

使用没有个人数据的模拟器，安装调试包及 Android 测试包。下列脚本只导出 `TagRoundTripDeviceTest` 创建的六个合成样本和一张纯色 JPEG。请在运行前确认 `adb devices` 只列出测试机，或设定 `ANDROID_SERIAL`。独立读取使用 Mutagen，不会增加播放器依赖。

```sh
work=$(mktemp -d)
python3 -m venv "$work/env"
"$work/env/bin/python" -m pip install mutagen==1.47.0
adb shell am instrument -w -e qaExport 1 \
  -e class app.semplice.player.TagRoundTripDeviceTest \
  app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
for name in verified.mp3 verified.flac verified.m4a verified.ogg verified.opus verified.wav cover.jpg; do
  adb exec-out run-as app.semplice.player cat "cache/qa-tags/$name" > "$work/$name"
done
"$work/env/bin/python" tools/verify_written_audio.py "$work"
```

应看到六项通过。检查文件格式、时长、标题、艺人、专辑及替换封面的原始字节。此脚本不会验证系统索引或第三方播放器缓存。另运行 `MetadataWriteDeviceTest` 复核原文件、系统重扫、名称冲突和写入恢复，运行 `MetadataEditorDeviceTest` 验证界面操作。播放背景的合成像素与来源切换由 `PlayerBackgroundDeviceTest` 检查。

### 验证文件授权和音频写回

仅使用无个人数据的测试模拟器。在安装调试 APK 时加 `-g` 授予媒体读取权限。`TagRoundTripDeviceTest` 使用应用自己创建的 MP3、M4A、FLAC、Ogg Vorbis、Opus 和 WAV，验证标签写回、封面替换和过期预览拒绝，不需要备份目录。`AudioConsentDeviceTest` 则要求先由另一个所有者放置全新测试文件。以下命令从仓库根目录运行。

```sh
nonce=$(openssl rand -hex 6)
for n in 1 2 3; do
  file="/storage/emulated/0/Music/Semplice-QA-$nonce-$n.mp3"
  adb push app/src/androidTest/assets/audio/qa.mp3 "$file"
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$file"
done
adb shell "content query --uri content://media/external_primary/audio/media --projection _display_name:is_pending:duration --where \"_display_name LIKE 'Semplice-QA-$nonce-%'\""
```

在主用户的模拟器上，广播扫描使用实际存储路径。若用了 `/sdcard` 别名，可能出现 ADB 能看到文件而应用查不到的情况。等三个测试文件都显示 `is_pending=0` 且时长大于零，再用同一终端执行下列命令。

```sh
adb shell am instrument -w -e qaAudioConsent "$nonce" -e class app.semplice.player.AudioConsentDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

首次出现系统弹窗时拒绝。测试会核对原始字节和曲库标题，随后重新发起一次保存。第二次只允许修改上述测试文件。Android 11 及以上会额外申请剩余两首的批量授权，核对文件名后允许。测试会读取实际音频中的新标题。每次重跑使用新的随机串，结束后清除测试模拟器中的临时音频。

### 验证下载和安装确认

在空白模拟器上先安装当前调试版及测试包。使用同一调试密钥、相同包名、下一个正式补丁版本号和加一的安装序号准备临时调试包。只在独立目录中制作此测试文件。以下步骤将其复制到应用私有目录，用本地测试服务模拟更新。

```sh
adb shell -T 'run-as app.semplice.player sh -c "cat > files/qa-update-fixture.apk"' < "$FIXTURE_APK"
adb shell am instrument -w -e prepareInstallFixture true \
  -e class app.semplice.player.UpdatePipelineTest \
  app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n app.semplice.player/.MainActivity
```

确认更新小窗保留已下载的安装包，选择安装并按系统提示操作。在系统安装确认页点取消，核对重试选项，再关闭模拟器中临时授予的安装权限。正式包的覆盖升级另见下文。

### 用系统选择器验证备份目录

在没有曲库和既有授权的临时模拟器上安装调试版及测试包。测试用随机的 12 位小写十六进制串标记空目录，未提供参数时自动跳过。

```sh
nonce=$(openssl rand -hex 6)
adb shell mkdir -p "/sdcard/Documents/Semplice-QA-$nonce"
adb shell am instrument -w -e qaBackupFolder "$nonce" \
  -e class app.semplice.player.BackupFolderDeviceTest \
  app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell rmdir "/sdcard/Documents/Semplice-QA-$nonce"
```

在系统文件选择器中两次选取同一个测试目录并允许访问。第一次模拟校验失败，确认应用会释放授权。第二次重新授权，检查 Android「文档」快捷入口和主存储下的同一路径，拒绝其他目录的同名文件。测试会写入并回读两份测试副本，验证摘要错误与目录断开的行为。还会检查新建与已有的空白 LRC 文件、仅应用内的歌词修改、写入冲突与同名导出。结束时仅删除本次生成的文件，最后一条命令只移除空目录。

## 发布

正式包统一放在项目根目录的 `releases/v<版本号>/`。可以按版本和设备选择安装包。

| 版本 | 通用安装包 | 多数 Android 手机 |
| --- | --- | --- |
| **v1.0.3-beta（本地试用）** | `releases/v1.0.3-beta/Semplice-1.0.3-beta.apk` | `releases/v1.0.3-beta/Semplice-1.0.3-beta-arm64-v8a.apk` |
| **v1.0.3-alpha（预发布）** | `releases/v1.0.3-alpha/Semplice-1.0.3-alpha.apk` | `releases/v1.0.3-alpha/Semplice-1.0.3-alpha-arm64-v8a.apk` |
| v1.0.2-beta | `releases/v1.0.2-beta/Semplice-1.0.2-beta.apk` | `releases/v1.0.2-beta/Semplice-1.0.2-beta-arm64-v8a.apk` |
| v1.0.2-alpha | `releases/v1.0.2-alpha/Semplice-1.0.2-alpha.apk` | `releases/v1.0.2-alpha/Semplice-1.0.2-alpha-arm64-v8a.apk` |
| v1.0.2 | `releases/v1.0.2/Semplice-1.0.2.apk` | `releases/v1.0.2/Semplice-1.0.2-arm64-v8a.apk` |
| v1.0.1 | `releases/v1.0.1/Semplice-1.0.1.apk` | `releases/v1.0.1/Semplice-1.0.1-arm64-v8a.apk` |
| v1.0.0 | `releases/v1.0.0/Semplice-1.0.0.apk` | `releases/v1.0.0/Semplice-1.0.0-arm64-v8a.apk` |

本地归档不提交到 Git，执行 Gradle Clean 不会清理它。各版本另有 armeabi-v7a、x86、x86_64 安装包、对应 Git 标签的源码 ZIP 和 `SHA256SUMS`。从 v1.0.1 开始保留 `mapping.txt.gz`，供维护者还原混淆后的异常堆栈。分发 APK 时提供对应版本的源码及许可，参见 [LICENSE](../LICENSE)。

### 构建并签名

在包含新版发布脚本的干净工作区中，将 HEAD 对应的提交标记为 `v<版本号>`，设置 `ANDROID_HOME`，准备好 JDK 17、Git、Python 3 和项目外的 PKCS12 密钥库。以下命令一次完成 Gradle 构建、签名、校验和本地归档，不会推送或上传文件。

```sh
signing="$HOME/.local/share/semplice-signing"
python3 tools/sign_release_apks.py --build \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --keystore "$signing/semplice-release.p12" --alias semplice-release \
  --password-file "$signing/keystore-password"
```

使用 `--build` 时，脚本在编译前后检查工作区与 HEAD。它从 Gradle 的 `output-metadata.json` 读取版本和架构，签名前核对标签中的安装序号、内置插件、源码与 v1.0.0 官方证书指纹。五个 APK 和映射文件应为普通文件。签名前检查 APK 中已有的 Git 提交号。同版本号重新构建时，若提交号与标签不符，请先在对应提交重跑 Gradle。使用同一签名并提高 versionCode 才能覆盖升级。独立发行的分支可用 `--expected-cert-sha256` 指定自己的证书指纹。密码只通过文件提供。

已有对应标签的 `./gradlew -PsempliceAbiApks=true :app:assembleRelease` 产物时，可省略 `--build`。脚本会从 `app/build/outputs/apk/release/` 读取五个未签名包，并使用同一次构建的 R8 映射。自定义路径可用 `--input` 和 `--mapping`。

目标版本目录非空时脚本会停止，避免覆盖已发布文件。需要试打包时用 `--output` 指定另一个空目录。校验成功后再清理 `app/build/`。

### 复验归档

仅检查文件传输是否完整时用第一条命令。在保留对应 Git 标签的仓库中用第二条命令完整复验。两种检查均不需要私钥，也不会更改归档。

```sh
(cd releases/v1.0.3-beta && sha256sum --check SHA256SUMS)
python3 -B tools/sign_release_apks.py --verify releases/v1.0.3-beta \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0"
```

完整复验会检查文件集合、摘要、签名证书、版本、ZIP 内的 16 KiB 对齐和 R8 映射标识。还会核对四种架构的原生库清单，确认 QuickJS 和 TagLib 齐全，检查 ELF 的目标架构与加载段。64 位库的加载段至少按 16 KiB 对齐。它会逐项比较通用包和四个架构包中的代码、资源与原生库，按标签核对源码 ZIP 和随包插件。将目录改成 `releases/v1.0.0` 等可复验旧版本。v1.0.0 未归档映射文件。

从 v1.0.2 起，复验工具还会核对 APK 中 Android Gradle 插件记录的项目提交号。源码压缩包独立构建时，若没有 Git 信息，则只做其余检查。这个字段无法反映未提交的本地文件改动，正式打包建议使用干净检出和 `--build`。历史 v1.0.0 没有记录 Git 提交，v1.0.1 的 APK 记录了打标签前的提交。这两版只跳过提交号比对，源码 ZIP 仍逐项与对应标签比较。

### 检查正式版覆盖升级

在无个人数据的专用模拟器上，用通用包或同架构安装包。每条升级路线都从独立的旧版环境开始。先安装旧包并打开「探索」，完成下表的准备，再用同一签名的 v1.0.3-beta 覆盖安装。请勿卸载或清除存储。**有真实数据的设备请跳过 v1.0.2-alpha。** 在空白模拟器单独检查已经迁移过的 v1.0.2-alpha 如何恢复歌单功能。详见[歌单迁移说明](releases/v1.0.2-beta.md)。

| 起始版本 | 升级前 | 升级后 |
| --- | --- | --- |
| v1.0.0（17） | 保持未安装插件 | 五个入口均启用，首次使用需确认权限 |
| v1.0.1（18） | 确认有四个 1.0.0 插件，将其中一个卸载 | 剩余三个更新至[随包版本](../plugins/README.md)，已卸载项缺席，新增曲库健康检查 |
| 早期候选包（19，可选） | 听歌统计只允许读取统计，停用批量操作台，卸载 AI 统计并保留配置 | 旧授权保留，听歌统计不再需要曲库权限。批量操作台保持停用，AI 统计没有重新安装 |
| v1.0.2（21） | 新建普通歌单并收藏，手动排序，换封面，导出包含图片的曲库 ZIP。创建当前队列、智能歌单和命名队列 | 直接升级至 24，核对普通歌单、收藏、排序、封面及当前队列。智能歌单、每日推荐、保存的队列不再出现 |
| v1.0.2-alpha（22） | 在另一台专用模拟器上打开 alpha，待 Room 12 初始化完成。另备上一行的测试 ZIP 及相同音频 | 先验证可创建、收藏、编辑新歌单，再从「歌单交换」单独恢复旧 ZIP。核对匹配结果、封面和顺序，重复导入时应跳过相同歌单 |
| v1.0.2-beta（23） | 保存统一背景预设，再关闭统一背景，选沉浸布局，仅为浅色播放页设置自定义图片，另存预设 | 比较两套预设。前者跟随全局，后者浅色用原图、深色用当前封面。切换三种布局并重启，核对背景选择和图片 |

升级前后各记录一次系统安装信息。在连接了多台设备的环境中，将 `$serial` 设为专用测试设备的序列号。

```sh
adb -s "$serial" shell dumpsys package app.semplice.player | grep -E 'versionName=|versionCode=|firstInstallTime=|lastUpdateTime='
```

确认版本为 1.0.3-beta（26），首次安装时间未变。检查更新时不得提示回退到旧版。再打开「插件管理」查看完整安装清单和开关。停用的插件也应出现在管理页。打开「曲库健康检查」，初次授权时默认全选，取消后未授权，再进入仍需确认。

## 代码位置

| 路径 | 作用 |
| --- | --- |
| `core/` | 本地播放、曲库、歌词和共享界面 |
| `extension-api/` | 播放器内部使用的 Kotlin 接口 |
| `extension-host/` | 插件管理、授权和兼容旧数据的适配层 |
| [曲库页面](../app/src/main/java/app/semplice/player/design/LibraryScenes.kt) | 专辑、歌单、艺人、文件夹和收藏的入口 |
| [歌曲页](../app/src/main/java/app/semplice/player/design/SongsScene.kt) | 本地检索、语言筛选和批量选择 |
| [歌曲列表](../app/src/main/java/app/semplice/player/design/SongList.kt) | 分页、字母定位、列表行和重试 |
| [页面背景](../app/src/main/java/app/semplice/player/data/PageBackground.kt) | 旧版迁移、背景来源与明暗模式 |
| [单页编辑](../app/src/main/java/app/semplice/player/design/PageEditor.kt) · [主题图册](../app/src/main/java/app/semplice/player/design/ThemeAlbum.kt) | 外观预览、草稿与应用 |
| [音频写回](../app/src/main/java/app/semplice/player/AudioWrite.kt) | 核对曲目、系统授权、逐首写回与错误处理 |
| [插件宿主](../app/src/main/java/app/semplice/player/script/) | 包校验、独立存储、隔离脚本进程和权限检查 |
| [应用更新](../app/src/main/java/app/semplice/player/updates/) | 版本检查、断点续传、校验和系统安装 |
| [设备测试](../app/src/androidTest/java/app/semplice/player/) | 模拟器场景、备份恢复和升级验证 |
| [plugins/](../plugins/README.md) | 内置五个插件的源码、使用指南和离线测试 |
| [sdk/](../sdk/README.md) | 面向作者的 JavaScript API、可运行示例、模板及打包工具 |

插件作者无需搭建 Android 构建环境。按[开发指南](../sdk/README.md)编写脚本、在测试设备上导入即可。更新插件无需重新编译播放器。
