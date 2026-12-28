<p align="center">
  <img src="docs/images/gram_light.png" width="96" height="96" alt="Semplice 留声机应用图标">
</p>
<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Android 本地音乐播放器" width="100%"></p>

<p align="center"><strong>选一个音乐文件夹，放一张唱片。离线听歌，跟着歌词唱，把喜欢的歌收进歌单。</strong></p>
<p align="center">Android 10+　·　v1.0.2　·　GPL-3.0-only</p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases"><b>下载 APK</b></a>　·　
  <a href="plugins/README.md">内置插件</a>　·　
  <a href="docs/releases/v1.0.2.md">升级指南</a>　·　
  <a href="sdk/README.md">编写插件</a>　·　
  <a href="CHANGELOG.md">更新日志</a>　·　
  <a href="README.en.md">English</a>
</p>

<p align="center">
  <a href="docs/images/v1/songs.png"><img src="docs/images/v1/songs.png" alt="歌曲与播放队列入口" width="31%"></a>
  <a href="docs/images/v1/player.png"><img src="docs/images/v1/player.png" alt="播放详情与黑胶唱片" width="31%"></a>
  <a href="docs/images/v1/lyrics.png"><img src="docs/images/v1/lyrics.png" alt="同步歌词" width="31%"></a>
</p>

## 第一次听歌

**本地安装包**统一存放在项目根目录的 `releases/`，按版本分文件夹。v1.0.2 通用包为 `releases/v1.0.2/Semplice-1.0.2.apk`。从 Git 克隆的源码不含本地发布包，打包步骤见[构建说明](docs/build.md#发布)。

1. 在 [Releases](https://github.com/hair-0/Semplice/releases) 选择已发布的 APK。大多数手机选 `arm64-v8a`，不确定就选通用包，如 `Semplice-1.0.2.apk`。
2. 在「歌曲」点「本机曲库」，添加单曲或选择音乐文件夹。你也可以在「设置 → 权限管理 → 音乐文件夹」管理目录。
3. 点歌，再点底部播放栏。轻触封面可切换黑胶和静态封面。在「播放」调整倍速、音量和定时，在「歌词」导入 LRC、校准时间或打开桌面歌词。

**本地播放无需登录或授权插件。** 换机前可在设置中导出备份。请单独复制音频文件，妥善保管未加密的备份。

## 整理曲库与续听

- 「音乐库 → 歌单」可新建智能歌单，保存歌手、语言、年份、收藏和收听条件。打开时按当前曲库重新匹配。
- 进入「保存的队列」给当前顺序起名。恢复前可查看不可用曲目。确认后保留播放位置、重复曲目和随机顺序，保持暂停。
- 在桌面添加「Semplice 播放器」小组件。点齿轮自定义样式，缩到最小时仍能播放或暂停。
- 「每日推荐」和「听歌统计 → 分时统计」分别自愿开启、只保存在本机。可在「设置 → 基本设置 → 收听数据与推荐」分别关闭和清除。历史收听记录不会补算到某个小时。
- 默认只修改播放器数据。要改动原文件，请单独选择原件备份目录。只有确认写回且备份校验成功后才会覆盖已有内容。

## 打开「探索」

v1.0.2 提供五个[内置签名插件](plugins/README.md)。「曲库健康检查」1.0.0 检查缺失标签、封面、歌词、文件访问和重复版本，重复项只标记，点开可以对照文件名、位置、时长和音质。曲库为空或需要重新授权时，点「音乐文件夹」即可管理目录。其余四个均为 1.0.2。可在「AI 曲库工具」按来源比对发行版本，用「批量操作台」逐步核对、恢复或撤销任务，在「听歌统计」和「AI 统计」对比周期、点选图表或分享报告。

**插件默认启用，权限由你选择。** 首次打开时，核对签名和访问域名，勾选所需权限并保存。取消可留到下次再决定。使用批量 AI 步骤前，请先授权「AI 曲库工具」访问曲库和使用模型。两个统计插件须分别授权，之后才会按设置记录相应数据。

<p align="center">
  <a href="docs/images/v1/library.png"><img src="docs/images/v1/library.png" alt="音乐库的专辑网格" width="31%"></a>
  <a href="plugins/docs/images/explore.png"><img src="plugins/docs/images/explore.png" alt="探索页与首次授权提示" width="31%"></a>
  <a href="plugins/docs/images/listening-statistics.png"><img src="plugins/docs/images/listening-statistics.png" alt="听歌统计的近七天收听趋势" width="31%"></a>
</p>

1. 在「探索」点「＋」。「从手机安装」可多选原始 ZIP 或 JS，逐包检查，无需解压。「从链接安装」可粘贴公开 HTTPS 直链，如[零权限示例](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js)。
2. 需要登录的插件请在手机浏览器登录 GitHub，从发布页的 Assets 下载单个插件 ZIP，跳过 Source code。用 Semplice 打开或分享文件，也可从手机安装。应用无需 GitHub 令牌。
3. 核对作者、版本、签名、域名和权限后确认。未签名脚本的作者身份未经验证，请只安装信任的代码。可在「插件管理」停用、撤销权限、回退或卸载。

在「插件管理」的更新中心选择外部包来比对版本，或保存发布页快捷入口。预装插件的新版随播放器提供。升级保留配置、原有授权和停用状态，新增权限或域名需重新确认。已卸载的插件不会自动重装，点「＋ → 恢复内置插件」可离线恢复。

插件采用 **Semplice JavaScript API**。其他播放器的脚本需要适配。想写自己的工具，可以从[中文开发指南](sdk/README.md)、[模板](sdk/template)、[类型声明](sdk/semplice.d.ts)和[清单规范](sdk/manifest.schema.json)开始。

<details>
<summary>项目结构与构建</summary>

```mermaid
flowchart LR
    F["选定的音频"] --> L["本地曲库"]
    L --> P["播放队列"] --> M["播放器"]
    L --> C["专辑与歌单"]
    M --> Y["同步歌词 · 桌面歌词"]
```

```mermaid
flowchart LR
    J["JS / ZIP"] --> V["校验与授权"] --> S["隔离脚本进程"]
    S <-->|受控接口| H["播放器"]
    H --> D["探索 · 原生界面"]
```

[独立构建与测试](docs/build.md) · [参与开发](CONTRIBUTING.md) · [v1.0.2 验证记录](docs/verification-v1.0.2.md) · [安全反馈](SECURITY.md)

</details>

截图来自 Android 测试设备。演示音频使用原创片段及 triangelx 的 [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)（CC0）。演示曲库与示例插件均未打入 APK。

[GPL-3.0-only](LICENSE) · [第三方许可](THIRD_PARTY_NOTICES.md)
