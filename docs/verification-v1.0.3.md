# Semplice v1.0.3 验证记录

版本 1.0.3（20），Room 数据库架构 11。测试使用 JDK 17、Gradle 9.7.1、Android SDK 37、Build Tools 36.0.0 和 Node.js 24。复测命令见[构建说明](build.md)。

## 自动检查

- 在具备两份旧版 APK 的本机运行 262 项 JVM 单元测试，全部通过。单独检出源码时，缺少历史包路径会跳过其中 1 项，复测方法见[构建说明](build.md#构建与验证)。
- 运行 45 项内置插件脚本测试、8 项 SDK 打包测试和 23 项发布工具与资源测试，另核对 3 个示例及其 ZIP 模板。签名验证使用仓库提供的插件公钥。
- Android Lint 未发现错误。警告由 v1.0.2 的 241 条减少至 135 条，其中 120 条是采用 Kotlin 扩展函数的建议。授权、凭据和本地偏好等写入路径需要检查同步保存的返回值。其余警告涉及低版本资源、系统媒体服务、可用空间估算、图标和小组件布局等。
- 以下设备记录来自这个版本开发期间分批构建的调试包。不同场景分别使用 Android 10 至 15 的 x86_64 模拟器。按测试类和方法名去重，168 项设备测试均有通过记录。需要手动启用的目录授权、模拟安装器和演示截图场景分别执行。

## 曲库与备份

- 在 Android 10 和 13 的 x86_64 模拟器验证数据库迁移、智能歌单、队列成员、批量任务重复提交、分时记录的开启和清除。日期边界另用单元测试覆盖上海跨午夜、纽约夏令时和澳大利亚豪勋爵岛的半小时回拨。
- Android 10 用[歌单设备测试](../app/src/androidTest/java/app/semplice/player/CollectionDeviceTest.kt)把 1,035 首测试歌曲按倒序存入歌单，逐项比较顺序。另测跨页重复、末页缺失和歌曲失效，失败后重读数据库，确认只有原歌单留存。
- Android 13 使用[系统目录选择器测试](../app/src/androidTest/java/app/semplice/player/BackupFolderDeviceTest.kt)，授权一个空目录。写入、回读并逐字节核对两份 150,000 字节的副本。错误摘要未留下新副本。断开备份授权后保留共用目录的音乐权限，移除音乐权限时仍能读取备份。
- 在 Android 10 运行[健康检查设备测试](../app/src/androidTest/java/app/semplice/player/LibraryHealthDeviceTest.kt)，以测试副本核对重复文件、相似版本、断开的存储卷、文件丢失、尺寸变化及撤销权限。扫描后逐字节核对原件，删除其中一个测试副本后，剩余文件的重复提示消失。
- [隐私设置测试](../app/src/androidTest/java/app/semplice/player/ListeningPrivacyTest.kt)核对无插件权限时取消、确认清除旧分时数据，确认后重读数据库与本机配置，保留每日统计和推荐开关。写入缓冲测试用同一播放轮次的 7,200 条采样核对时长与播放次数。
- 在 Android 10 上生成 1 万条临时曲目信息和独立的 Z 字母定位目标，验证播放、切页与返回时的位置，测试完成后删除临时记录。用[播放队列测试](../app/src/androidTest/java/app/semplice/player/PlaybackQueueDeviceTest.kt)核对相同曲目在队列中出现多次、实际随机顺序、播放位置、循环、失效条目和暂停恢复。
- Android 10 的[歌曲列表测试](../app/src/androidTest/java/app/semplice/player/PlayerSmokeTest.kt)写入 323 首临时歌曲，筛选后头部显示 321 首。点「全选」后核对已选 321 首，再取消全选。
- Android 13 的[小组件测试](../app/src/androidTest/java/app/semplice/player/WidgetLayoutDeviceTest.kt)让系统反复加载实际布局，验证最小 90 × 50 dp 至 270 × 340 dp、150% 字号、英语和阿拉伯语、横竖屏切换。核对按钮边界及相互遮挡。在内存数据库中停用、恢复、删除单条并清空历史，验证最近播放及时变化，取消收藏后快捷入口更新。
- [定时开播测试](../app/src/test/java/app/semplice/player/AlarmScheduleTest.kt)模拟重启、调整时钟、提前投递、迟到、失效的旧通知及不完整的设置。验证只接受当前任务，已过期的单次任务不顺延，每周重复越过已处理的时刻。
- Android 10 和 15 在 130% 字号下进行[定时开播预览测试](../app/src/androidTest/java/app/semplice/player/AlarmPreviewDeviceTest.kt)。改变重复日期后预览同步更新，所选歌曲失效时无法保存。测试不会创建系统闹钟。另测歌单中只剩下插件曲目或失效文件时不能供定时开播使用。
- [睡眠定时测试](../app/src/test/java/app/semplice/player/SleepTimerTest.kt)覆盖本次开机、重启、开机次数不可读、已过期和异常的时间。另用单元测试验证音量和桌面歌词位置的恢复，覆盖横竖屏变化、非有限的数值及错误类型。在 Android 10 中写入错误类型、正常及已过期的睡眠定时，逐次重建后核对有效截止时间。
- [收听设置测试](../app/src/test/java/app/semplice/player/InsightsTest.kt)核对两个独立开关，错误类型不能作为已授权的依据。推荐快照中存在重复、空白或外部曲目标识时重新选曲。日期和历史授权必须与当前请求一致。
- [每日推荐测试](../app/src/test/java/app/semplice/player/SmartCollectionsTest.kt)用 5 万首、701 位艺人的样本与完整排序逐个对比入选顺序，另测单一艺人、少量艺人、大小写、重复输入与空列表。开发时在主机 JVM 上对照新旧算法，3,971 组不同日期、曲库规模和选曲上限的结果一致。耗时和分配量不包含数据库查询。
- [曲库基准](../tools/benchmark_library.py)在主机 SQLite 上生成 1 万和 5 万条记录，检查曲名、艺人、最近添加排序的分页结果和查询计划。另用 3 万和 15 万条模拟收听记录，逐行核对播放次数、时长排行的首尾页和离线曲目的历史名称。耗时是主机查询时间，不能用于估算手机帧率。

## 检索和更新

- Android 10 通过独立测试应用同时分享四个签名包和一个扩展名为 ZIP 的网页。在核对期间用另一份文件触发系统「打开方式」，选择保留原有列表，逐个安装后核对摘要和空权限集。无效网页单独跳过。再次单独分享相同文件显示已安装。测试包、截图和发送器均未打入播放器。
- Android 10 用[授权测试](../app/src/androidTest/java/app/semplice/player/PluginAccessDeviceTest.kt)为 AI 曲库工具开启曲库和存储权限，选歌后再授予歌词权限。确认歌曲和任务保留，并停在发送前的确认页。随后用[健康检查界面测试](../app/src/androidTest/java/app/semplice/player/HealthFlowDeviceTest.kt)从空曲库管理文件夹，对比两份测试文件，核对切换分类后选择已清空。
- Android 10 在 HTTP 层模拟响应，验证快来源先显示、手动刷新、权限撤销和清空缓存后迟到的响应。独立脚本进程还覆盖部分来源限流、DNS 拒绝和重试。另用模拟响应验证字节顺序标记、整批损坏、部分损坏、真正空结果、纯音乐和错误类型的歌词内容。测试未发送真实歌曲资料。
- [本地日志测试](../app/src/test/java/app/semplice/player/LocalLogTest.kt)核对并发写入、无效事件、损坏记录和文件轮换失败。清空操作会尝试每个日志文件并报告失败，保留其他文件。Android 10 另以 130% 字号检查模块筛选和导出条数，取消清空后两条记录仍在，确认清空后按钮停用。
- [传输估算测试](../app/src/test/java/app/semplice/player/UpdateTransferMeterTest.kt)检查续传起点、短时波动、断流、进度回退和计时重置。另测过长的更新说明、跨版本核对和安装记录，确认本次获取的说明不写入本地标记文件。
- Android 10 在大字号下验证启动弹窗、说明页、实时速度和剩余时间显示，以及小窗收起、展开、暂停、继续、取消和重试。检查「在 GitHub 查看所有版本」指向项目的发布页。Android 13 使用本机 HTTPS 测试服务及仅供调试签名使用的模拟升级包，实际进入系统授权页及安装确认页。在系统确认页取消后，已校验的安装包仍可重试，播放器版本未改变。
- Android 13 的冷启动和小组件测试通过后，首次运行离线检索测试时，系统网络路由也在变化。损坏响应测试首次失败，在同一设备单独重跑通过。随后把模拟响应和设备的实际联网状态分开，并增加可控的切网场景。Android 12 上的 7 项[检索测试](../app/src/androidTest/java/app/semplice/player/script/CatalogDeviceTest.kt)全部通过。验证切网后旧响应不能写入缓存，连续切网只重试一次，恢复后可以重新请求。
- [图表测试](../app/src/androidTest/java/app/semplice/player/PluginChartTest.kt)在 Android 12 上以 287 dp 宽度、150% 字号绘制 52 个完整周。核对最后一周在从左到右布局下能选中 2024-12-23，在从右到左布局下能选中 2024-12-26，边缘不显示残缺的周。同一轮的图表切换测试执行到最后一次点选时，系统 SIM 设置对话框占用了前台，测试未能继续。对话框消失后，在原模拟器用同一测试包单独重跑通过。
- Android 11 在只预装五个内置插件的模拟器上完成中文界面检查，包括按需选歌、日期选择、报告预览、环形图和活动日历。另测底栏拖动、插件导入切换、图标缓存、播放队列与数据库迁移。
- 在 Android 12 的 720 × 1440 模拟器上恢复 1 倍动画，用[界面测试](../app/src/androidTest/java/app/semplice/player/EpsilonShowcaseTest.kt)检查[听歌统计](../plugins/extensions/listening-statistics/README.md)、[AI 统计](../plugins/extensions/ai-statistics/README.md)和[曲库健康检查](../plugins/extensions/library-health/README.md)。插件列表的可视区域下缘位于底栏上方。长按「探索」或按住拖向「音乐库」时，气泡上下各凸出约 9 像素，取消拖动后仍停留在「探索」，上下各收回到底栏内约 7 像素。这些数值来自本次截图，仅代表这台模拟器。
- Android 10、14 和 15 在未打开界面时执行[延迟初始化测试](../app/src/androidTest/java/app/semplice/player/DeferredWorkDeviceTest.kt)。验证后台任务按需初始化，旧版遗留的字体任务无需联网即可结束。
- Android 10 的最后两组回归分别通过 30 项和 7 项测试。第一组包括损坏的偏好与推荐缓存、睡眠定时、歌单、权限清除、定时开播、图表、真实播放、检索、插件和小组件。第二组检查更新弹窗和小窗、日志筛选、标签拖动和底栏切换。
- Android 15 使用纯软件模拟，冷启动时系统界面、电话进程和桌面出现过无响应，部分测试进程在读取 DEX 或 AndroidX 测试框架初始化时超时。一次运行通过 22 项后模拟器进程被终止。重启同一模拟器后，用原安装包补跑 21 项。终端采集中断，设备上的 AndroidJUnitRunner 仍运行到结束，日志显示 21 项全部通过，无忽略项。两批重复 1 项，合计 42 项通过，覆盖后台工作、小组件、歌单、队列、定时预览、图表、检索、隔离脚本和数据库升级。
- 一次增量调试构建遗漏了 Android 10 至 12 的启动图标。修正资源目录后，在全新 Android 10 模拟器用系统接口验证图标加载。新增的[资源检查](../tools/check_apk_resources.py)可识别这份有问题的调试包，并通过了 v1.0.0 至 v1.0.2 共 15 个历史正式包的复核。
- [签名插件升级测试](../app/src/test/java/app/semplice/player/script/ReleasedPluginsTest.kt)分别读取本地 v1.0.1 和 v1.0.2 通用 APK 内的四个签名包。以当前宿主装入旧包，在临时目录模拟升级。核对插件置顶、配置、停用和已有授权保留，听歌统计未获新增曲库权限，已卸载的 AI 统计保持卸载，另一组已授权的 AI 统计继续可用。曲库健康检查首次出现时权限为空。卸载它并回退 AI 曲库工具，再开一次，确认不会补装或覆盖回退。
- [原生库检查](../tools/check_apk_libraries.py)在通用包内逐架构读取 ELF，核对 QuickJS、TagLib、架构标记和加载段对齐。测试覆盖某一架构缺库、全部架构同时遗漏脚本引擎或标签库、架构放错及文件截断。另与分架构包逐项比对。v1.0.0 至 v1.0.2 的归档均已通过复验。检查正式版覆盖升级的步骤见[构建说明](build.md#检查正式版覆盖升级)。
- [签名检查](../tools/check_bundled_plugins.py)核对签名包、清单、源码和 APK 资源。公开项目仅包含五个内置插件。

## 仍需真机确认

- 不同机型真实触控压力、采样速率和长按拖动反馈。
- 连续播放的耗电、温升、硬件解码、厂商后台限制和关机重启后的实际闹钟投递。
- 真实 FlClash 规则、移动网络切换和不同运营商的 DNS 返回。
- 不同厂商的存储提供方、可移除存储和系统安装器。测试目录的结果仅代表本次使用的提供方。

[升级指南](releases/v1.0.3.md) · [待验证项目](roadmap.md) · [返回首页](../README.md)
