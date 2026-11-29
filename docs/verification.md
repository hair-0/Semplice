# Semplice 首版验证

## 复现步骤

~~~sh
./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class app.semplice.player.PlayerSmokeTest \
  app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class app.semplice.player.DownloadPipelineTest \
  app.semplice.player.test/androidx.test.runner.AndroidJUnitRunner
~~~

设备用例应在干净的测试模拟器上运行。它们会生成 MediaStore 测试条目，下载用例也会切换模拟器网络。集成测试用设备内的 HTTPS 测试服务器提供已校验的 CC0 文件，并让 WorkManager 的测试调度器控制网络约束。证书信任仅注入测试 worker，应用 APK 不包含测试证书或测试音频。四种合成格式样本可用 FFmpeg 运行 tools/audio_fixtures.sh 重新生成。

## 用例

- JVM 用例覆盖清单版本、必填值、HTTPS 地址、重复曲目和 MIME 校验。还覆盖恢复队列中的重复或不可访问项、下载文件名及 AI 的不可用实现。
- 设备用例覆盖实体与玻璃底栏、设置回退、设备曲库权限未授权时的播放、四种音频格式、删除音频后的索引、10,000 行曲库滚动和本地搜索。下载集成用例覆盖 HTTPS、限流响应、取消、重试、入库去重和离线解码。
- 手工回归检查通知与锁屏控制、暂停状态恢复、蓝牙耳机拔插、深浅配色、大字体、TalkBack 及不同导航方式。

## 本次实测

- Gradle 构建和设备测试 APK 构建成功。10 项 JVM 测试通过，lint 为 0 错误、26 条非阻断警告。交付 APK 的签名已核验，最低 API 29。
- Android 10 软件模拟器断开 Wi-Fi 和移动数据后，通过实体底栏、MP3 / FLAC / M4A / WAV 实际播放、删除文件后更新索引及大曲库测试。10,000 行测试滚动到第 100 项并搜索、切换播放；从切换到搜索页到显示匹配项，软件模拟器实测约 17.8 秒。这个时间包含测试框架和软件渲染开销，不是手机性能指标。
- Android 10 未授权整库读取时，通过系统文件选择器加入 WAV 并播放。熄屏时会话继续播放，发送系统暂停指令后停在 18,816 毫秒；强制停止并重新打开应用后恢复到同一进度，状态仍为暂停。
- Android 13 软件模拟器已验证默认玻璃底栏、导航切换和关闭玻璃后回退到实体样式。
- Android 10 和 Android 13 的本地 HTTPS 集成测试均通过。排队取消没有产生音频文件。一次 HTTP 429 后重试成功，通过 MediaStore 发布 2,822,444 字节且重复请求没有再次下载。移除音源并关闭测试服务器后，设备仍在断网状态下实际解码播放该文件。
- 显示检查覆盖 Android 10 的 1.4 倍字体与手势导航。真机 TalkBack、物理耳机拔插和真机性能尚未实测。
- Wikimedia Commons 的外部地址从构建主机得到 HTTP 200，原始文件大小为 2,822,444 字节，SHA-1 与 Commons 记录一致。模拟器请求则得到 HTTP 429。应用对此提示稍后重试，不会把错误页误加入媒体库。
