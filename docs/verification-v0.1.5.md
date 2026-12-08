# v0.1.5 验证记录

本次使用 Android 12（API 31）和 Android 16（API 36）的 x86_64 模拟器。网络样本于 2026-12-08 从开发环境直接访问。带密钥的付费服务使用本地协议测试，实际模型效果与实体手机网络还需分别验证。

## 需求对照

| 原始条目 | 实现位置与检查内容 | 参考实现 |
| --- | --- | --- |
| 1、2、34-I、34-V | 目录查找与语言模型补充线索，选择同名录音，缺失封面补写，文件授权、标签读回和失败恢复 | [MusicBrainz Picard](https://github.com/metabrainz/picard) · [Android 存储示例](https://github.com/android/storage-samples) · [Apple Music 与 Deezer 标记资料](https://github.com/Cenb9/MP3Tag-AppleMusic-Deezer) |
| 3、4、5、34-II/III、36 | 探索按任务选择歌曲。自动歌词预览、原音听写、格式整理和手动编辑可分别进入。工具子页提供返回键，列表复用编号、封面与艺人布局 | [MusicFree](https://github.com/maotoumao/MusicFree) · [PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer) · [Whisper](https://github.com/openai/whisper) |
| 6、16、18、21、22 | 队列透明度、按页壁纸、封面形状、统一播放配色及三种进度条。检查全局继承和覆盖值的恢复 | [MusicFree](https://github.com/maotoumao/MusicFree) · [Material Components Android](https://github.com/material-components/material-components-android) |
| 7、9、10、19、27、29、新增光晕 | 设置图标与折叠分组、探索模块编辑、音乐库选中胶囊、底栏着色与场景取样。Android 版本决定可用的折射与模糊渲染路径 | [Lucide](https://github.com/lucide-icons/lucide) · [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) · [FlClash](https://github.com/chen08209/FlClash) · [Glasmio](https://github.com/NEORUAA/Glasmio) |
| 8、14、17、42 | 全局及局部中英文字体、字号、歌词缩放与当前句强调。歌词操作使用图标，播放详情可隐藏辅助说明。扩展字体核验 SHA-256 后启用 | [Google Fonts](https://github.com/google/fonts) · [MusicFree](https://github.com/maotoumao/MusicFree) |
| 11、28、38、40、41、43、新增曲库计数与切页动画 | 迷你播放器按钮比例、右缘滚动指示、快捷卡片布局、主栏目滑动、定位当前曲目。歌曲计数保留原字号，可点进音乐文件夹。可关闭页面动画 | [Melox](https://github.com/Inefy-03/Melox) · [Compose 示例](https://github.com/android/compose-samples) |
| 12、13、15、30、31 | 手动与启动检查更新、播放历史开关、三种分享方式、三套桌面图标和本地日志。无封面曲目保留 Aria 图案 | [Android 架构组件示例](https://github.com/android/architecture-components-samples) · [GitHub CLI 发布实现](https://github.com/cli/cli/tree/trunk/pkg/cmd/release) |
| 23、24、34-IV、35、新增歌名简繁与中日切换 | 来源独立开关、同目录 LRC、实际时间戳、连续打点与撤销。标题和歌词共享语言偏好，原文可恢复，导出显示版本使用独立文件名 | [LDDC](https://github.com/chenmozhijin/LDDC) · [AMLL](https://github.com/amll-dev/amll-ttml-db) · [ICU](https://github.com/unicode-org/icu) |
| 25、32、33、新增 README 与 CHANGELOG | R8 与资源收缩、四个 ABI 及通用包、重复构建与设备回归。首页提供使用和安装说明，历史版本记录单独维护 | [Android 性能示例](https://github.com/android/performance-samples) · [Keep a Changelog](https://github.com/olivierlacan/keep-a-changelog) |
| 26、37、39 | 探索中独立的 bilibili 和 YouTube 插件、来源标识、搜索和下载任务。音乐库分栏目保存列表或网格选择。YouTube 上游实测结果见下表 | [Spotube](https://github.com/team-spotube/spotube) · [MusicFree](https://github.com/maotoumao/MusicFree) |

## 联网与存储样本

| 路径 | 观察结果 |
| --- | --- |
| Apple 音乐目录 | 《Lemon》《稻香》《Yellow》均返回候选。《稻香》候选包含现场发行版，用于检查版本区分。 |
| Deezer | 《Yellow》同时返回 Coldplay 的《Parachutes》录音与《Live 2012》版本。 |
| LRCLIB | 三首歌均返回 20 条结果。含时间戳最多的候选分别有 92、48、45 个时间标记。 |
| 酷狗 | 《稻香》《Yellow》分别返回 20 条和 10 条候选。实际读取首条候选得到 7 和 44 个时间标记，导入前可预览。 |
| AMLL | Apple Music ID `1537460612` 对应的《Lemon》原始 TTML 含 54 个带开始时间的歌词段。应用读取 TTML 并按行显示。 |
| QQ 音乐 | 本次查询未取得可导入候选，默认关闭，可按需开启重试。 |
| YouTube | 两段 Blender 公开视频 `YE7VzlLtp-4` 和 `aqz-KE-bpKQ` 的播放页状态为 OK，响应中可直接下载的音轨数均为 0。开发环境也遇到公开播放器请求超时。真实 YouTube 下载、断网回放与手机代理环境仍待端到端通过。 |
| GitHub 更新 | 当前公共 API 返回限流。同一仓库的公开 latest 页面指向 `v0.1.4`，附件页实有一个 arm64-v8a 包并提供 SHA-256。更新器对架构、缺少通用包、摘要和版本顺序有回归用例。 |
| 本地文件 | 在系统文件选择器中仅授权测试目录，8 个音频全部入库，跳过和不可读均为 0。从播放页打开同目录 LRC 可见时间轴。标签回归覆盖三种格式的实际写回和失败后的逐字节恢复。 |
| 模型服务 | 覆盖两种协议的请求、取消、听写上传字段和时间戳解析。未用真实付费账户执行联网模型搜索、翻译或听写。 |

## 签名包上的实际操作

Android 16 接受 x86_64 和通用签名包的覆盖安装。八首示例曲目的文件夹、队列和旁置歌词均可继续读取。在探索页选择一首未播放的本地曲目后，查询窗口显示所选曲目的标题和艺人。播放队列的「在歌曲中定位」会返回歌曲页并将对应行滚动至可见位置。

用通用包在探索中查询 Coldplay 的《Yellow》，分别从酷狗和 LRCLIB 选择候选并导入。实际读取音频旁的 LRC，酷狗候选有 44 个时间标记，LRCLIB 候选有 37 个。LRCLIB 的首次请求报错，重新选择来源并重试后成功。测试结束后按原摘要恢复示例文件。在同一设备点击「检查更新」，已装 v0.1.5 时显示为最新版本。

## 构建和交付

50 项 JVM 单元测试通过。Android 12 和 Android 16 分别通过 45 项设备测试，验证了歌曲首页的单列与并排切换、浅色和深色缺省封面、自定义封面的替换与移除，以及系统媒体控件的封面加载。Android Lint 报告 0 项错误、123 项警告。此前还在 Android 16 验证了从原签名 v0.1.4 覆盖安装后保留本机曲库，以及播放中的元数据编辑、标签写回故障恢复、目录授权、歌词文件、播放队列和更新安装校验。

| APK | v0.1.4 | v0.1.5 |
| --- | ---: | ---: |
| arm64-v8a | 54.49 MiB | 25.35 MiB |
| armeabi-v7a | 54.06 MiB | 24.92 MiB |
| x86_64 | 54.50 MiB | 25.36 MiB |
| x86 | 54.44 MiB | 25.31 MiB |
| 通用 | 57.73 MiB | 28.60 MiB |

使用同一发布证书逐包核对签名、包名、版本、ABI、16 KiB 对齐和 SHA-256。构建命令与签名方法见[仓库首页](../README.md)。各附件的摘要在随包发布的 `SHA256SUMS` 中。
