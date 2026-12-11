# 播放、下载与数据可靠性核验

本页记录 v0.1.6 开发期间的改进清单和设备测试。正式版安装编号为 11，开发期间的 beta 安装编号为 10。

正式构建通过 64 项 JVM 测试。五个 APK 均已核对应用 ID、架构、原发布证书与 SHA-256。Android 12 模拟器实测从原签名 v0.1.6-beta（10）覆盖升级至 v0.1.6（11），升级后正常冷启动，应用 UID 和首次安装时间一致。[正式版说明](releases/v0.1.6.md)

## 交互与功能清单

| 原编号 | 实现与核验入口 | GitHub 参考 |
| --- | --- | --- |
| 1 | YouTube 优先采用来源提供的公开音轨地址，也支持公开 SABR。分段下载经格式、末段和时长校验后才能发布。上游拒绝访问时在下载管理显示原因。 | [googlevideo](https://github.com/LuanRT/googlevideo) · [Spotube](https://github.com/KRTirtho/spotube) |
| 2、3、16、23 | 无封面的播放详情页使用 v0.1.3 的音符矢量图，自定义和嵌入封面优先。歌曲列表默认小圆角方形。安装器使用新亮色图标，桌面三种图标有独立预览。 | [Semplice v0.1.3](https://github.com/hair-0/semplice/tree/v0.1.3) · [Android 平台样例](https://github.com/android/platform-samples) |
| 4、6、17 | 搜索、保存、完成等次级操作采用胶囊触控区域。AI 单曲工具显示当前模式，点下三角展开。许可证异步分段读取，长文通过列表滚动。 | [MusicFree](https://github.com/maotoumao/MusicFree) · [Material Compose](https://github.com/androidx/androidx/tree/androidx-main/compose/material) |
| 5、20、21、29 | 探索的「批量操作台」可单独使用在线歌词，或编排元数据、歌词、对齐、语言和封面步骤。支持人工确认和自动补缺，显示逐曲步骤、待确认及完成数。单曲工具保留折叠模式选择，模型功能显示 (beta)。探索右上角从左到右提供编辑、下载和插件。 | [MusicFree](https://github.com/maotoumao/MusicFree) · [PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer) |
| 7、8、9、10、11 | 权限独立列出。主题预设、背景归入主题。字体、卡片、迷你播放栏和分页面外观分别设置。页面显示继承或覆盖状态。中英文字体选择默认折叠，内置字体离线可用，额外字体可以预下载。新安装默认液态玻璃和并排首页卡片。底栏在 Android 12 使用磨砂兼容路径，Android 10/11 使用实体背景。 | [Glasmio](https://github.com/NEORUAA/Glasmio) · [Haze](https://github.com/chrisbanes/haze) · [Google Fonts](https://github.com/google/fonts) |
| 12、13、14、28 | 歌曲菜单区分从列表移除和删除原文件，提供打开文件夹入口。列表移除后重新扫描会尊重隐藏记录，可在文件夹设置中恢复。歌曲名、艺人和专辑支持简繁互搜。列表及队列有准心定位，队列定位到当前播放的具体条目。播放详情菜单可将本地或在线曲目加入歌单。 | [Auxio](https://github.com/OxygenCobalt/Auxio) · [Android 存储示例](https://github.com/android/storage-samples) |
| 15、25 | 探索按日、艺人、专辑和曲目展示实际收听时长、播放次数和图表。定时关闭支持预设分钟数、自定义时长和播完本曲，倒计时使用单调时钟。 | [Namida](https://github.com/namidaco/namida) · [Media3](https://github.com/androidx/media) |
| 18、19、24 | 下载入队时分别记录作者和封面开关，写入音频后读回校验，允许稍后补封面。YouTube 搜索页始终可进入下载管理。bilibili 合并重复请求，验证或限流期间仍可读缓存，遵循来源返回的等待时间。 | [MusicFree 插件](https://github.com/maotoumao/MusicFreePlugins) · [TagLib](https://github.com/taglib/taglib) |
| 22、27 | 收藏的本地、在线来源改用顶部标签页，选中项有独立轮廓。编辑探索、曲库与队列时有排序动画，并尊重动效开关。 | [Compose Reorderable](https://github.com/Calvin-LL/Reorderable) · [Material Compose](https://github.com/androidx/androidx/tree/androidx-main/compose/material) |
| 26 | 导出和导入版本化 ZIP，包括外观、壁纸、自定义字体、探索插件开关和顺序、工作流设置、应用语言和模型公开配置。API key 保留在本机。跨设备恢复后需重新授予系统目录权限，并填入目标设备没有的密钥。 | [Android DataStore](https://github.com/androidx/androidx/tree/androidx-main/datastore) · [Android 存储示例](https://github.com/android/storage-samples) |

## 后端复核和空间清单

| 检查项 | 已落实的处理 |
| --- | --- |
| 1. 文件夹扫描与授权 | 区分提供方尚在加载、出错、撤权和完整空目录。分批读取现有曲目，保留暂时不可读的引用。 |
| 2. 下载幂等、重试和完整性 | 入队、发布、清历史和重启对账共用发布记录。有界重试。拒绝不完整 HTTP 206，通过系统媒体解析器后才公开。 |
| 3. 下载标签与封面 | 针对实际容器校验，WebM Opus 可无损封装为 Ogg Opus 后写标签。音频发布与可重试的封面补写分开记录。 |
| 4. 元数据和旁置歌词 | 原文件写入前留存原件摘要和日志，检查空间，候选文件读回后再提交曲库。恢复时保留外部修改过的原件。LRC 和翻译旁置写入也进行核验。 |
| 5. 删除、隐藏和索引一致性 | 隐藏记录跨扫描保留。确认物理删除后清理曲库、收藏、歌单和下载索引。标题修改时重新生成简繁检索键。 |
| 6. 播放状态 | 记录混合队列和重复曲目位置，恢复时优先使用已下载文件。同时保留最近一次本地续播位置。统计按播放轮次写入累计检查点，重复提交不增加总时长。 |
| 7. 批量任务 | 按首、按步骤保存进度。有费用或结果不确定的请求需确认才重试。自动匹配考虑版本、艺人、时长、不同目录来源及同名竞争候选。 |
| 8. 配置恢复 | 校验条目名称、总量、单文件大小、资源摘要及引用，资源先就绪，然后事务切换设置。模型配置恢复可断点继续，本机密钥仅能复用到同一规范化端点。 |
| 9. 应用更新 | 校验后的 APK 按摘要保存，替代文件就绪后才切换，重新检查也能从「准备安装」页面发起。下载摘要、签名和安装编号均有校验。 |
| 10. 设备占用 | 完整中文字体采用 XZ 无损压缩，选择时在内存加载。存储页区分可清缓存与使用中的资源。清理保留活动及预设引用的字体、壁纸和用户音乐。 |
| 11. 交叉回归 | 覆盖数据库升级、跨来源下载、权限失败、工作流断点、搜索、主题、通知封面、真实码流与 ABI 签名检查。外部服务的结果单列。 |

曲库非空时，侧边字母索引在超过触摸阈值后才认领纵向拖动。横滑可交给主页面，点按和纵拖仍能定位字母。

存储和播放路径参考了 [Android 存储示例](https://github.com/android/storage-samples)、[WorkManager](https://github.com/androidx/androidx/tree/androidx-main/work)、[Media3](https://github.com/androidx/media) 和 [XZ for Java](https://github.com/tukaani-project/xz-java)。

## 搜索、音轨与均衡器复核

- 连续关键词查询与续页均通过原生搜索入口。YouTube 从主列表获取下一页游标，重试与音轨操作的错误分别显示。bilibili 请求验证时可以在应用内打开官方页面，再将选中的视频带回 Semplice。页面上的验证由用户与 bilibili 完成。[MusicFree 的 bilibili 插件](https://github.com/maotoumao/MusicFreePlugins/blob/v0.1/plugins/bilibili/index.ts) · [MusicFree 的 YouTube 插件](https://github.com/maotoumao/MusicFreePlugins/blob/v0.1/dist/youtube/index.js)
- 播放器优先选用默认的常规双声道音轨，复用完整的公开音频缓存。SABR 支持官方 CDN 保留 POST 的重定向，遇到来源拒绝时停止。下载失败后，可查看 Wikimedia Commons 中明确引用相同视频 ID 的开放授权副本。保存操作显示文件名、作者和许可，重新验证来源，将 Opus 音轨无损封装，署名与许可可随本地文件迁移。[Wikimedia TimedMediaHandler](https://github.com/wikimedia/mediawiki-extensions-TimedMediaHandler)
- 均衡器使用当前 Android 音频会话的频段、预设和增益范围，随播放输出切换恢复设置。滑块调整即时生效，结束拖动后保存。曲线表示各频段设定的增益。备份包含音效配置，旧备份保留设备上的均衡器曲线。[FPlay](https://github.com/carlosrafaelgn/FPlayAndroid) · [Pegel](https://github.com/pepperonas/pegel)
- 删除已下载的本地文件后，下载记录可重试。隐藏歌曲保留已下载状态。恢复配置前检查 ZIP 中央目录、长度和 CRC，写音频标签前复查其他应用对原件的修改。30 张桌面图标无损转码，尺寸、RGBA 像素和原有 ICC 配置逐张一致，源资源从 640,431 字节降为 412,290 字节。

本轮公网验证使用正常的生产下载路径。YouTube 的两次关键词查询都返回视频，续页包含首屏之外的作品。《Big Buck Bunny》的原站音轨要求登录，《Sintel》的原站媒体服务器返回 HTTP 403。对这两个视频分别选择开放授权副本，均完成文件保存和署名标签读回，并在断开媒体连接后从本地 URI 解码开头、中段和末段。在 Android 16 上复跑两部影片的开放音轨下载与 YouTube 搜索续页，三项全部通过。Android 12 的 bilibili 原生搜索本次触发验证，宿主访问相同搜索词的官方搜索页返回 HTTP 200 并显示官方验证码，人工完成验证仍需用户操作。[Big Buck Bunny 副本](https://commons.wikimedia.org/wiki/File:Big_Buck_Bunny_alt.webm) · [Sintel 副本](https://commons.wikimedia.org/wiki/File:Sintel_movie_-_Blender_Fondation.ogv)

两个音源分别最多缓存 20 个已搜索关键词的首屏，每条最多 64 KiB，24 小时后失效。重新打开应用时可先看已有结果，联网后重新获取分页游标。删除某条历史或清空历史会同步删除对应缓存。

本轮手机测试包沿用原签名、安装编号 10 和 `v0.1.6-beta`，输出在 `build/deliverables/search-audio/`。64 项 JVM 测试通过，Android 12 和 Android 16 模拟器各通过 69 项离线设备测试。本轮 Android Lint 报告 0 项错误、153 项警告。Android 16 的真实音频会话测试验证了调频、控制权交替和恢复，测试状态为通过。Android 12 从原签名 v0.1.5 覆盖安装成功，并通过系统分享 Intent 把 bilibili 分 P 链接送达前台发布包。四个单架构包和通用包均已验证包名、架构、签名和 SHA-256。上轮 ARM64 包为 23,774,165 字节，本轮为 23,667,699 字节，减少 106,466 字节。通用包为 27,076,300 字节（25.82 MiB）。

## 前次实测记录

测试日期为 2026-12-11。离线回归和真实网络分别运行，外网被拒绝不会替换为本地响应。

| 场景 | 结果 |
| --- | --- |
| Android 12（API 31） | 完整离线回归 63 项通过，覆盖 Room 升级、文件删除和隐藏恢复、混合队列、工作流、搜索、备份与字体。 |
| Android 16（API 36） | 同一套 63 项离线设备测试全部通过。另用系统触控验证搜索历史的多选删除，并实测公网元数据目录。 |
| JVM | 12 个测试类共 56 项通过，包含不完整分段响应、录音匹配、语言、歌词及工作流规则。 |
| Android Lint | 0 项错误，150 项警告。数量最多的是 Kotlin 扩展写法建议（73 项）和未用资源提示（38 项）。 |
| YouTube 协议及文件写入 | Android WebView 使用应用内的公开 SABR 读取器，接收由现有 7 秒 AAC 样本生成的 UMP 数据。输出与原始 M4A 逐字节相同，二次读取命中缓存。设备另外核对发布后的音频帧、标题和作者，清历史后已发布文件仍可播放。 |
| YouTube 实网 | Blender 官方的两段公开视频均可读到作品信息。Android 12 运行实际下载 worker 时，两次音轨服务都返回 HTTP 403，状态记录为来源限制，未通过完整下载及三段离线解码验收。[Big Buck Bunny](https://www.youtube.com/watch?v=YE7VzlLtp-4) · [Sintel](https://www.youtube.com/watch?v=eRsGyueVLvQ) |
| 搜索历史系统触控 | 在 Android 16 退出测试框架后实际输入并搜索一条测试记录，打开历史、选择记录、删除并读回确认。操作只移除选中项。 |
| 公开元数据实网 | 在 Android 16 使用生产目录检索，以 Adele《Hello》和周杰倫《晴天》的歌名、艺人和时长发起查询，两首均返回了含专辑名且达到匹配分数的候选。 |
| bilibili 实网 | 在 Android 12 连续查询「周杰伦 晴天」「五月天 倔強」「Blender Sintel」，三组均返回作品，每组重复查询均命中缓存。 |
| 字体与语言资源 | 逐字节比对无损解压后的两份原始 OpenType 文件，并在 Android 中断网可用的加载路径创建字体。中英文各 584 个字符串键一致。 |
| 安装包 | release 已启用 R8 和资源裁剪。核对五个 APK 的应用 ID、版本、签名与实际 native 库架构，并逐包验证 SHA-256。通用包与四个单架构包均使用原发布证书。 |

### 签名包体积

同一签名、同一 ABI，与已发布的 v0.1.6-beta 对比。下表是安装包字节大小。手机中的音乐数量、已选的额外字体和下载缓存会影响应用数据占用。

| ABI | 旧包 MiB | 本次 MiB | 减少 |
| --- | ---: | ---: | ---: |
| arm64-v8a | 25.48 | 22.67 | 11.01% |
| armeabi-v7a | 25.05 | 22.24 | 11.20% |
| x86 | 25.43 | 22.63 | 11.03% |
| x86_64 | 25.49 | 22.68 | 11.00% |
| 通用 | 28.72 | 25.92 | 9.76% |

旧 APK 内两份中文字体合计 17,072,127 字节，现为 13,971,808 字节。字体原件 SHA-256 分别为 `faa6c9df652116dde789d351359f3d7e5d2285a2b2a1f04a2d7244df706d5ea9` 和 `e8f396decc1f0963a016a989c3d8852e863d1350996f573860a80767c83a1cd3`。

在 Android 12 x86_64 模拟器上，实际安装旧版后覆盖安装本轮签名包，两次均正常冷启动。系统安装代码目录的磁盘占用从 26,132 KiB 降至 23,260 KiB，测量范围为 Android 包管理器的安装路径。音乐和用户数据另计。

本地签名包目录为 `build/deliverables/player-reliability/`。构建沿用 `0.1.6-beta` 和安装编号 `10`，可用相同签名手动覆盖安装。版本号相同的测试构建不会触发应用内的新版本提醒。

Android 10 的系统删除授权弹窗仍待对应版本真机验证。模型协议的响应、错误和取消使用受控服务测试。公网目录实测使用公开接口。
