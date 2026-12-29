<p align="center">
  <img src="docs/images/gram_light.png" width="96" height="96" alt="Semplice 留声机应用图标">
</p>
<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Android 本地音乐播放器" width="100%"></p>

<p align="center"><strong>选一个音乐文件夹，放一张唱片。离线听歌，跟着歌词唱，收藏喜欢的歌。</strong></p>
<p align="center">Android 10+　·　v1.0.3-beta 本地试用版　·　GPL-3.0-only</p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases/tag/v1.0.3-alpha"><b>下载 v1.0.3-alpha APK</b></a>　·
  <a href="plugins/README.md">内置插件</a>　·　
  <a href="docs/releases/v1.0.3-alpha.md">v1.0.3-alpha 试用指南</a>　·
  <a href="sdk/README.md">编写插件</a>　·　
  <a href="CHANGELOG.md">更新日志</a>　·　
  <a href="README.en.md">English</a>
</p>

<p align="center">
  <a href="docs/images/v1/songs.png"><img src="docs/images/v1/songs.png" alt="歌曲与播放队列入口" width="31%"></a>
  <a href="docs/images/v1/player.png"><img src="docs/images/v1/player.png" alt="播放详情与黑胶唱片" width="31%"></a>
  <a href="docs/images/v1/lyrics.png"><img src="docs/images/v1/lyrics.png" alt="同步歌词" width="31%"></a>
</p>

> **升级前请先导出曲库备份。** 从 v1.0.2（21）直接覆盖安装 v1.0.2-beta（23）或 v1.0.3-alpha（25）可保留普通歌单、排序、收藏和封面。请跳过 v1.0.2-alpha（22）。如果已经打开过 v1.0.2-alpha，升级后可在「设置 → 配置备份 → 歌单交换」选择「仅从备份恢复歌单」。没有旧曲库备份或歌单文件时，无法找回 v1.0.2-alpha 已删除的记录。智能歌单、每日推荐和保存的队列继续下线。[查看升级与恢复步骤](docs/releases/v1.0.2-beta.md)

## v1.0.3-beta 本地试用

本地安装序号为 26，GitHub 预发布包仍为 alpha（25）。大多数手机可覆盖安装 `releases/v1.0.3-beta/Semplice-1.0.3-beta-arm64-v8a.apk`。详见[写回文件和改名指南](docs/releases/v1.0.3-beta.md)与[验证记录](docs/verification-v1.0.3-beta.md)。

- 「歌曲元数据」将应用内修改、内嵌标签和系统媒体库分开显示。需要改文件名时，开启「同步修改文件名」，检查预览后再点「写回音频文件」。同名 LRC 可另行勾选。
- 播放页的照片可延伸至歌词和控件后方。当前封面不可用时使用主题纯色，保留背景选择。歌单子分类用强调色下划线标记，探索分类字号增大。

## 第一次听歌

多数手机选 `Semplice-1.0.3-alpha-arm64-v8a.apk`，不确定架构时用通用包 `Semplice-1.0.3-alpha.apk`。[构建说明](docs/build.md#发布)

1. 从 [GitHub 下载已发布的 v1.0.3-alpha](https://github.com/hair-0/Semplice/releases/tag/v1.0.3-alpha)。不确定手机架构时选通用包。
2. 在「歌曲」点「本机曲库」，添加单曲或选择音乐文件夹。你也可以在「设置 → 权限管理 → 音乐文件夹」管理目录。
3. 点歌，再点底部播放栏。轻触封面打开「封面显示模式」，选择黑胶或静态封面。在「播放」调整倍速、音量和定时，在「歌词」导入 LRC、校准时间或打开桌面歌词。

**本地播放无需登录或授权插件。** 换机前可在设置中导出备份。请单独复制音频文件，妥善保管未加密的备份。

## 试用 v1.0.3-alpha 的外观设置

- 「更多」菜单透出背后的文字时，打开「设置 → 外观与主题 → 播放器和导航 → 弹出面板」，预览并调高不透明度或磨砂强度。磨砂不可用时面板至少 96% 不透明。
- 在播放详情点封面，选「播放背景」。经典、沉浸、极简共用同一组设置，浅色和深色可分别选择跟随全局、当前封面、自定义背景或纯色。
- 在「设置 → 外观与主题」点「主题预设」浏览所有页面，或点「分页面外观」单独编辑。切换统一背景和修改单页都需点「应用」确认。[查看图册和编辑步骤](docs/releases/v1.0.3-alpha.md)
- 选中气泡用白字和白图标，按住变透明时改用强调色。音乐库的两层分类栏各有胶囊外框，长按钮的边框更完整。

## 管理曲库与播放

- 在「音乐库 → 歌单」新建或收藏歌单，调整顺序、更换封面，也能批量添加或移除歌曲。当前播放队列可单独管理。
- 在「设置 → 配置备份 → 换机与曲库备份」勾选「歌单、收藏和排序」。如需保留歌单图片，同时勾选「自定义封面与头像」。「歌单交换」还支持导入和导出 M3U / M3U8。
- 在播放详情中切换播放模式，屏幕下方会显示 3 秒提示。在「设置 → 外观与主题 → 播放器和导航 → 播放进度条粗细」可调至 2–12 dp。
- 迷你播放栏用强调色填充表示进度。列表可以从两条悬浮栏下滚过。按住底栏气泡可拖动选择，松开后回弹。
- 新照片背景默认显示原色。已有背景会保留手动调节，在照片设置中点「还原原色」可关闭模糊并恢复 100% 可见度。
- 在桌面添加「Semplice 播放器」小组件。点齿轮自定义样式，缩到最小时仍能播放或暂停。
- 「听歌统计」的分时统计自愿开启，仅保存在本机。可在「设置 → 基本设置 → 收听数据」关闭和清除。历史收听记录不会补算到某个小时。
- 默认仅在应用内保存。选择「写回音频文件」可以让其他播放器读到标签和封面。无需设置备份目录，按系统提示授权原文件或所在文件夹。写入前请核对目标和选中项。

## 打开「探索」

点右上角的视图按钮，可在列表和卡片间切换，应用会记住你的选择。五个[内置签名插件](plugins/README.md)随播放器提供。

- 「AI 曲库工具」1.0.5 可按来源比对发行版本，预览专辑封面并重试加载。保存时复用已校验的预览图。
- 「批量操作台」1.0.4 支持逐步核对、恢复或撤销任务。「听歌统计」1.0.3 和「AI 统计」1.0.2 可对比周期、点选图表和分享报告。
- 「曲库健康检查」1.0.0 可查找缺失的标签、封面、歌词及失效文件。重复项仅标记，可对照文件名、位置、时长和音质。曲库为空或需要重新授权时，点「音乐文件夹」即可管理目录。

**插件默认启用，权限由你选择。** 首次打开时，核对签名和访问域名，取消不需要的预选权限，再点保存。取消可留到下次再决定。使用批量 AI 步骤前，请先授权「AI 曲库工具」访问曲库和使用模型。两个统计插件须分别授权，之后才会按设置记录相应数据。

<p align="center">
  <a href="docs/images/v1/library.png"><img src="docs/images/v1/library.png" alt="音乐库的专辑网格" width="31%"></a>
  <a href="plugins/docs/images/explore.png"><img src="plugins/docs/images/explore.png" alt="探索页与首次授权提示" width="31%"></a>
  <a href="plugins/docs/images/listening-statistics-ring.png"><img src="plugins/docs/images/listening-statistics-ring.png" alt="听歌统计的近七天曲目占比" width="31%"></a>
</p>

1. 在「探索」点「＋」。「从手机安装」可多选原始 ZIP 或 JS，逐包检查，无需解压。「从链接安装」可粘贴公开 HTTPS 直链，如[零权限示例](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js)。
2. 需要登录的插件请在手机浏览器登录 GitHub，从发布页的 Assets 下载单个插件 ZIP，跳过 Source code。用 Semplice 打开或分享文件，也可从手机安装。应用无需 GitHub 令牌。
3. 核对作者、版本、签名、域名和权限后确认。未签名脚本的作者身份未经验证，请只安装信任的代码。可在「插件管理」停用、撤销权限、回退或卸载。

在「插件管理」的更新中心选择外部包来比对版本，或保存发布页快捷入口。预装插件的新版随播放器提供。升级保留配置、原有授权和停用状态，新增权限或域名需重新确认。已卸载的插件不会自动重装，点「＋ → 恢复内置插件」可离线恢复。

通过支持新版回执的外部歌词插件导入时，先核对目标曲目。默认保存在应用内，保存后可立即查看。要同步到其他播放器，请另选同名 LRC 写入并检查实际保存位置。来源要求登录、验证、授权或限制地区时，请在原站确认访问条件。

插件采用 **Semplice JavaScript API**。其他播放器的脚本需要适配。想写自己的工具，可以从[中文开发指南](sdk/README.md)、[模板](sdk/template)、[类型声明](sdk/semplice.d.ts)和[清单规范](sdk/manifest.schema.json)开始。

<details>
<summary>项目结构与构建</summary>

```mermaid
flowchart LR
    F["选定的音频"] --> L["本地曲库"]
    L --> P["播放队列"] --> M["播放器"]
    L --> C["专辑、歌单与收藏"]
    M --> Y["同步歌词 · 桌面歌词"]
```

```mermaid
flowchart LR
    J["JS / ZIP"] --> V["校验与授权"] --> S["隔离脚本进程"]
    S <-->|受控接口| H["播放器"]
    H --> D["探索 · 原生界面"]
```

[独立构建与测试](docs/build.md) · [参与开发](CONTRIBUTING.md) · [v1.0.3-alpha 验证记录](docs/verification-v1.0.3-alpha.md) · [beta 验证记录](docs/verification-v1.0.2-beta.md) · [安全反馈](SECURITY.md)

</details>

截图来自 Android 测试设备，部分为此前版本。演示音频使用原创片段及 triangelx 的 [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)（CC0）。演示曲库与示例插件均未打入 APK。

[GPL-3.0-only](LICENSE) · [第三方许可](THIRD_PARTY_NOTICES.md)
