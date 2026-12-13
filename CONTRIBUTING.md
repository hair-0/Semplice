# 参与 Semplice

欢迎提交可复现的问题、改进建议、翻译或补丁。项目采用 [GPL-3.0-only](LICENSE)。提交贡献前请确认有权按此许可提供相关代码，并记录引用的第三方材料、来源和原许可。

## 开发环境

按 [README 的构建步骤](README.md#构建) 准备 JDK 17 和 Android SDK。在单独分支上完成一项改动。调试签名和发布签名不同，建议在单独的模拟器上测试。

~~~sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
python3 tools/benchmark_library.py
git diff --check
~~~

- 修改曲库时保留历史迁移，提交新的 Room schema，并验证从已发布版本覆盖升级。用可丢弃的测试文件验证写入、权限取消和恢复。
- UI 同时提供英文和简体中文。请附截图、系统版本、导航模式和缩放比例。大屏、窄屏、深色模式及减少动效也应可操作。
- 插件测试默认使用离线数据。发起真实网络请求、下载或提交给模型之前，先核对发送内容和授权。不同音源的结果应分别报告。
- 涉及安全问题请查看 [安全反馈说明](SECURITY.md)。提交前删除个人曲库、签名文件、令牌、服务密钥和未脱敏日志。

## 提交说明

请写明改动解决的问题、验证方式、仍需设备确认的部分和兼容性影响。重构与功能修改尽量分开。更新 [CHANGELOG](CHANGELOG.md) 与相应使用说明。
