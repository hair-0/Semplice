# 独立构建 Semplice

播放器只有一个发行版本。检出主仓库即可完成构建，首次构建需要网络下载 Gradle 和依赖。使用 JDK 17、Android SDK Platform 37.0、Build Tools 36.0.0，并通过 `ANDROID_HOME` 或 `local.properties` 指定 SDK 路径。最低系统为 Android 10。

## 构建与验证

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
node sdk/test.mjs
python3 sdk/test_pack.py
python3 tools/test_bundled_plugins.py
for plugin in app/src/main/assets/plugins/*.zip; do
  python3 sdk/pack.py "$plugin" --require-signature
done
python3 tools/check_bundled_plugins.py app/build/outputs/apk/debug/app-debug.apk
```

调试包位于 `app/build/outputs/apk/debug/`。SDK 测试使用 Node.js 22 或更新版本、Python 3 和 OpenSSL。示例和模板只用于开发，不会被打进应用。

## 默认插件

主仓库跟踪 [SempliceExtension-Public v1.0.0](https://github.com/hair-0/SempliceExtension-Public/tree/ade66b0691c3c0a87088e9473408dfba99044cac) 的四个原始签名 ZIP 和 `SHA256SUMS`，存放在 `app/src/main/assets/plugins/`。构建无需插件仓库和签名私钥。CI 使用 SDK 公钥验签，APK 检查工具和发布签名工具共同核对固定的清单摘要、文件集合及逐包摘要。

更换随包版本时，从[公开发行页](https://github.com/hair-0/SempliceExtension-Public/releases)获取原始包和清单，核对源码与签名，更新宿主的默认插件版本、首页权限提示和校验工具中的清单摘要。保留 JavaScript API 的独立版本。已安装插件通过手动导入更新。

在专用模拟器上安装调试包及测试包后，执行以下命令检查脚本隔离、超时、取消、图片解码和本地文件导入。

```sh
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class app.semplice.player.script.EngineDeviceTest,app.semplice.player.script.PackageDeviceTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

以下两项测试按顺序在全新、无个人数据的专用模拟器上运行。第一项检查默认入口、未授权状态和取消操作。第二项会实际授权并打开四个插件，随后撤销权限，保留已审核状态。

```sh
adb shell am instrument -w -e class 'app.semplice.player.PlayerSmokeTest#bundledPluginsAskForAccessBeforeRunning' app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e showcase true -e pluginsOnly true -e class app.semplice.player.EpsilonShowcaseTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

## 发布

```sh
./gradlew -PsempliceAbiApks=true :app:assembleRelease
python3 tools/check_bundled_plugins.py app/build/outputs/apk/release/*.apk
python3 tools/sign_release_apks.py --help
```

Release 构建生成通用包和四个 ABI 的未签名 APK。签名工具会校验版本、包名、原生库、对齐与签名，输出文件和 `SHA256SUMS` 到 `build/deliverables/v<版本号>/`。正式签名材料必须单独保管。只有相同签名且版本号递增的 APK 可直接覆盖升级。分发时提供对应版本的源码及许可，参见 [LICENSE](../LICENSE)。

## 代码位置

| 路径 | 作用 |
| --- | --- |
| `core/` | 本地播放、曲库、歌词和共享界面 |
| `extension-api/` | 播放器内部使用的 Kotlin 接口 |
| `extension-host/` | 插件管理、授权和兼容旧数据的适配层 |
| `app/src/main/java/app/semplice/player/script/` | 包校验、独立存储、隔离脚本进程和权限检查 |
| [sdk/](../sdk/README.md) | 面向作者的 JavaScript API、可运行示例、模板及打包工具 |

插件作者无需搭建 Android 构建环境。按[开发指南](../sdk/README.md)编写脚本、在测试设备上导入即可。更新插件无需重新编译播放器。
