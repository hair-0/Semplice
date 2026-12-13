# v0.1.7-epsilon 播放与在线音轨

## 播放设置

打开播放详情的「播放」面板，可调应用音量、速度、左右平衡和 ReplayGain。滑动音量时按屏幕帧合并预览，松手提交最终值。音源格式取自 Media3。输出信息取自当前 AudioTrack，无法读取的参数留空。蓝牙接收端的实际编码和扬声器的模拟输出仍由系统和设备决定。

- 外放、有线或 USB、蓝牙分别保存平衡、增益模式和音效。播放时按实际音频路由选择。配置备份分别保存三套音效和当前播放偏好，定时开播计划留在原手机。ReplayGain 读取本地标签，专辑模式缺少专辑值时使用曲目值。有峰值标签时限制增益，缺少可用标签时保持原音量。
- 可开启播放和暂停时的淡入淡出。曲间交叉淡化默认关闭，最长 12 秒。仅在正常速度的不同专辑本地歌曲之间，临近切换时准备第二路解码。同专辑连续播放、在线音轨、单曲循环、片段试听和定时关闭沿用常规切歌。临时播放器不接管队列、历史和系统媒体会话。
- 打开「随机播放时分散相同艺人」后，在随机模式下尽可能分隔同一艺人的曲目。曲目数和当前歌曲保持不变。
- 耳机中键、上一首和下一首可指定跳转 10 秒等操作。重新连接后恢复播放默认关闭。开启后仅在拔出设备导致暂停、两分钟内重新连接、曲目未变且没有定时关闭的情况下尝试恢复。
- 定时开播可选择本地歌曲或歌单。未勾选星期就只执行一次。定时依据手机本地时间，系统重启、修改时区或时钟后重新登记。Android 12 及以上可能需要允许精确闹钟。歌曲不可用、到达过晚或已有播放任务时跳过当次开播。
- Android Auto 通过 MediaLibrarySession 浏览本地歌曲、歌单、收藏和最近播放，支持查询本地曲目。外部控制器须经系统信任，播放请求按当前曲库的本地标识重新解析。车机、蓝牙按键映射和各厂商后台闹钟仍需对应实机复核。
- 系统语音助手发送播放搜索请求时，应用只读取歌名、艺人、专辑或查询文本，匹配本地已有歌曲。外部应用无法借此传入文件地址或网络播放链接。

音频和系统集成参考 [Auxio](https://github.com/OxygenCobalt/Auxio)、[AndroidX Media3](https://github.com/androidx/media)、[媒体库服务指南](https://developer.android.com/media/media3/session/serve-content)及[系统闹钟指南](https://developer.android.com/develop/background-work/services/alarms)。

## YouTube

**搜索、原站试听、保存完整音轨分开验收。** 能看到标题和缩略图，仅说明搜索或视频详情可用。

搜索同时解析常规条目和新版 lockup 结构。翻页只使用这次查询主结果区返回的游标。过期结果可供查阅，无法继续使用失效的 YouTube 游标。解析参考 [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)。

播放和下载共用设备端解析。优先使用来源公开给出的音频直链。普通单音轨 SABR 响应可在 Kotlin 中分段读取，无需为这类请求启动 WebView。复杂交错流保留原有的 [googlevideo](https://github.com/LuanRT/googlevideo) 读取器。写入临时文件时检查格式标识、顺序、长度和结束标记，完成后用 MediaExtractor 验证音频再发布。重复片段不会重复追加。遇到登录要求、限流或来源拒绝访问时不会改用其他身份重试。应用不需要 YouTube 账号和 Cookie。

原站访问受限时可手动打开来源页面。下载管理中的「查找开放授权副本」仅列出明确关联该视频的候选，核对录音、许可和署名后单独保存。此路径不计入 YouTube 原站成功次数。

## 本轮验证

| 检查 | 实测结果 |
| --- | --- |
| 主机读取原站公开搜索页，使用应用解析器 | Blender Sintel 18 条、周杰倫 晴天 19 条、初音ミク 20 条。三次均有作者和翻页标识 |
| 主机请求 Blender 公开原站音轨 | Big Buck Bunny 和 Sintel 各四轮，另测 Spring、Big Buck Bunny 4K、Tears of Steel 和 Caminandes 3 各一轮。共 12 次，9 次首个音轨请求收到 HTTP 403，2 次要求登录，1 次页面超时。没有成功下载的原站音轨 |
| 本地音频协议回归 | 用同一测试录音按 1、257、49152 字节分块读取，结果逐字节一致。截断、错误标识和受限数据被拒绝 |
| Android 13 软件模拟器 | 原先受 WebView 崩溃影响的单音轨用例通过。模拟 CDN 重定向、逐字节比对、离线缓存读取、破损文件、越界跳转和 403 终止均通过 |
| Android 设备端原站测试 | 五组关键词搜索和翻页通过。Big Buck Bunny 试听要求登录，Sintel 试听被来源拒绝，两次完整下载均返回 SOURCE_RESTRICTED。原站试听和下载仍未通过 |
| Android 设备端音效 | 在三种路由间切换后分别读取配置快照，验证外放、蓝牙和有线配置均未串用 |
| 随包脚本 | 运行 `node tools/youtube/verify.mjs`，两种分块大小均还原相同录音 |
| JVM 组合测试 | EpsilonMediaTest 和 UpdateBehaviorTest 共 18 项通过，包含分页、分段请求与随包读取器逐字节比对、重复片段、分路由备份、ReplayGain、错开艺人及跨夏令时的定时开播 |

### 复测

在空白测试设备上运行公开网络测试。测试会临时启用对应的插件，清理本轮视频的音频缓存，检查结束后恢复插件开关。下载用例会创建和移除测试录音。

```sh
./gradlew :app:testDebugUnitTest --tests '*EpsilonMediaTest' --tests '*UpdateBehaviorTest'
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.semplice.player.PublicAudioDeviceTest \
  -Pandroid.testInstrumentationRunnerArguments.publicSearch=true \
  -Pandroid.testInstrumentationRunnerArguments.publicPlayback=true \
  -Pandroid.testInstrumentationRunnerArguments.publicAudio=true
```

试听要求播放器实播 30 秒，再跳至中间继续播放至少 2 秒。原站下载要求完整保存、校验作者和内嵌封面并解码开头、中间及尾段。公开测试使用 [Big Buck Bunny](https://www.youtube.com/watch?v=YE7VzlLtp-4) 和 [Sintel](https://www.youtube.com/watch?v=eRsGyueVLvQ)。
