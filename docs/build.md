# 独立构建 Semplice

播放器只有一个发行版本。检出主仓库即可完成构建，首次构建需要网络下载 Gradle 和依赖。使用 JDK 17、Android SDK Platform 37.0、Build Tools 36.0.0，并通过 `ANDROID_HOME` 或 `local.properties` 指定 SDK 路径。最低系统为 Android 10。

## 构建与验证

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
node sdk/test.mjs
python3 sdk/test_pack.py
python3 tools/test_bundled_plugins.py
python3 tools/test_sign_release_apks.py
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

正式包统一放在项目根目录的 `releases/v<版本号>/`。可以按版本和设备选择安装包。

| 版本 | 通用安装包 | 多数 Android 手机 |
| --- | --- | --- |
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

脚本从 Gradle 的 `output-metadata.json` 读取版本号，签名前核对 v1.0.0 官方证书指纹。使用同一签名并提高 versionCode 才能覆盖升级。独立发行的分支可用 `--expected-cert-sha256` 指定自己的证书指纹。密码只通过文件提供。

已有对应标签的 `./gradlew -PsempliceAbiApks=true :app:assembleRelease` 产物时，可省略 `--build`。脚本会从 `app/build/outputs/apk/release/` 读取五个未签名包，并使用同一次构建的 R8 映射。自定义路径可用 `--input` 和 `--mapping`。

目标版本目录非空时脚本会停止，避免覆盖已发布文件。需要试打包时用 `--output` 指定另一个空目录。校验成功后再清理 `app/build/`。

```sh
(cd releases/v1.0.1 && sha256sum --check SHA256SUMS)
```

## 代码位置

| 路径 | 作用 |
| --- | --- |
| `core/` | 本地播放、曲库、歌词和共享界面 |
| `extension-api/` | 播放器内部使用的 Kotlin 接口 |
| `extension-host/` | 插件管理、授权和兼容旧数据的适配层 |
| `app/src/main/java/app/semplice/player/script/` | 包校验、独立存储、隔离脚本进程和权限检查 |
| [sdk/](../sdk/README.md) | 面向作者的 JavaScript API、可运行示例、模板及打包工具 |

插件作者无需搭建 Android 构建环境。按[开发指南](../sdk/README.md)编写脚本、在测试设备上导入即可。更新插件无需重新编译播放器。
