# Semplice v1.0.0 验证记录

验证使用 JDK 17、Gradle 9.7.1、Android SDK 37.0 和 Build Tools 36.0.0。正式包来自单独检出的主仓库文件，构建目录中没有插件仓库。命令见[构建说明](build.md)。

## 主程序和 SDK

| 检查项 | 结果 |
| --- | --- |
| 主程序测试 | 35 个测试组，161 项 JVM 测试通过 |
| Android Lint | 0 个错误，242 个警告 |
| 公开示例 | 三个单文件示例和 ZIP 模板可在模拟宿主中运行 |
| 打包工具 | 8 项 Python 测试通过 |
| 安装与更新 | 文件摘要、保留 ID、拒绝篡改和降级、依赖、权限、安装失败、配置复制、回退及损坏恢复均有测试 |
| 媒体 | 验证重定向不能借用其他插件的联网权限，撤权与更新会使旧授权失效。检查了 WebM 与 MP4 容器识别 |
| 发行包 | 五个 APK 均通过签名、对齐、版本和 ABI 核验。压缩包内未发现插件目录、JS、编译脚本、ZIP 或旧版示例音源 |

## Android 设备

演示使用独立的 x86_64 软件模拟器。播放器演示页选用黑胶封面、专辑网格和测试歌词。截图测试只用于一次性测试设备，会向测试设备写入合成音频和曲库条目。演示素材见 [EpsilonShowcaseTest](../app/src/androidTest/java/app/semplice/player/EpsilonShowcaseTest.kt)。

| 系统 | 设备检查 |
| --- | --- |
| Android 10 · API 29 | 5 项设备测试通过，包括源文件移除后执行、图像采样、隔离进程、取消、脚本错误与死循环恢复、Unicode 与 2.2 MB 消息。空白安装下的探索、设置与插件管理页面检查通过。另一次演示测试覆盖九首本地歌曲、播放详情、同步歌词和专辑网格，截图已收录在[项目首页](../README.md)。修正列表滚动后，连续打开、返回和切换八个签名测试包与公开示例，页面测试通过 |
| Android 13 · API 33 | 隔离执行、取消和异常脚本恢复测试通过 |
| Android 16 · API 36 | 在列表定位修正前，使用同一签名从 zeta（16）覆盖安装到 1.0.0（17）。测试机首次启动等待超时，随后系统报告界面已显示，进程和无障碍树可读。此模拟器截屏为黑色，未据此判断画面质量 |

### 复查空白安装

使用无个人数据的专用模拟器，安装[构建说明](build.md)中的调试包和测试包。运行以下命令可单独验证新安装的「探索」和「插件管理」，无需联网、访问音乐或导入任何插件。

```sh
adb shell am instrument -w -e showcase true -e emptyHost true -e class app.semplice.player.EpsilonShowcaseTest app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
```

[探索页](images/v1/explore.png) · [设置页](images/v1/settings.png) · [插件管理](images/v1/plugin-manager.png)

可在此后单独选择 [hello-semplice.js](../sdk/examples/hello-semplice.js)。核对未签名提示与零权限清单，确认导入后打开示例，点按钮检查页面反馈。停用后应不能再执行脚本，卸载后恢复初始界面。

## 边界

模拟器测试不涵盖实体手机上的音频设备、系统后台限制或所有厂商的文件管理器。签名和页面加载成功只能说明插件可识别、可运行。第三方服务的授权范围、接口可用性和模型计费能力需结合各插件及实际网络另行验证。
