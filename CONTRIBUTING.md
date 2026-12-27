# 参与 Semplice

欢迎提交可复现的问题、改进建议、翻译或补丁。项目采用 [GPL-3.0-only](LICENSE)。提交贡献前请确认有权按此许可提供相关代码，并记录引用的第三方材料、来源和原许可。

## 开发环境

按 [构建说明](docs/build.md) 准备 JDK 17 和 Android SDK。在单独分支上完成一项改动。调试签名和发布签名不同，建议在单独的模拟器上测试。

~~~sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
python3 tools/test_app_resources.py
python3 tools/benchmark_library.py
git diff --check
~~~

- 修改曲库时保留历史迁移，提交新的 Room schema，并验证从已发布版本覆盖升级。用可丢弃的测试文件验证写入、权限取消和恢复。
- UI 同时提供英文和简体中文。请在 [values](app/src/main/res/values) 和 [values-zh-rCN](app/src/main/res/values-zh-rCN) 中编辑同名功能文件，保持资源名和格式参数一致。请附截图、系统版本、导航模式和缩放比例。大屏、窄屏、深色模式及减少动效也应可操作。
- 插件测试默认使用离线数据。发起真实网络请求、下载或提交给模型之前，先核对发送内容和授权。不同音源的结果应分别报告。
- 涉及安全问题请查看 [安全反馈说明](SECURITY.md)。提交前删除个人曲库、签名文件、令牌、服务密钥和未脱敏日志。

## 编写插件

[JavaScript 开发指南](sdk/README.md)涵盖文件格式、API、权限和可导入示例。使用独立 ID，更新时提高插件版本，明确说明联网域名和发送的数据。先在测试设备上验证首次导入、拒绝授权、更新和回退。五个内置插件的源码在 [plugins/](plugins/README.md) 维护。按[构建说明](docs/build.md)测试脚本、更新签名包及校验清单。私有插件独立分发，请勿加入内置插件或提交私钥。

```sh
node sdk/test.mjs
python3 sdk/test_pack.py
```

## 提交说明

请写明改动解决的问题、验证方式、仍需设备确认的部分和兼容性影响。重构与功能修改尽量分开。更新 [CHANGELOG](CHANGELOG.md) 与相应使用说明。
