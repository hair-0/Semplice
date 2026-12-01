# Semplice 0.3.0 验证

## 构建和签名

- `assembleDebug`、`assembleRelease`、`assembleDebugAndroidTest`、`testDebugUnitTest` 和 `lintDebug` 均通过。18 项 JVM 测试通过，Lint 无错误。Room schema 未变。
- 正式 APK 为 `app.semplice.player` 0.3.0（`versionCode=3`），最低支持 Android 10（API 29）。`apksigner` 验证成功，签名证书与 0.2.0 一致。校验文件与 APK 一同放在 `build/deliverables`。

## 应用内更新

- 在 Android 16（API 36）模拟器用正式 APK 进入「设置 → 关于 → 应用更新」。手动检查了 `hair-0/Semplice` 的公开 GitHub Release。当时公开的 APK 为 0.1.0，应用正确提示已是最新版本。
- 在 Android 12（API 31）模拟器通过 13 项常规设备测试，包括手动检查、错误摘要和相同版本拒绝、网络错误后重试、取消下载和清理临时文件。
- 单独使用本地 HTTPS 测试 Release，将同调试签名的 0.3.1（`versionCode=4`）真实 APK 下载、校验并暂存。停止并重开 0.3.0 后仍可找到安装包。首次安装打开了 Android 安装来源设置。取消系统安装确认后，原包保留，重新确认便完成了 0.3.0 到 0.3.1 的应用内覆盖安装。深色图标在覆盖安装后仍有效。测试 Release 和 0.3.1 APK 均未发布。

## 桌面图标和旧数据

- Android 12 和 Android 16 都验证了两种 Aria 图标。系统只解析出当前选择的启动入口。浅深图标独立于应用内主题，切换时后台播放不中断，重开后保留选择。Android 16 上两种图标下均可从系统媒体卡片打开全屏播放器。
- Android 16 上使用同签名正式 APK 从 0.2.0 覆盖安装到 0.3.0，保留了 14 首样本、测试歌单、收藏和暂停位置。
- 本次未在 API 29 或厂商启动器上实测。系统主题图标可能覆盖颜色。切换后个别启动器可能返回桌面或需要重新固定图标，可从新图标再次进入 Semplice。
