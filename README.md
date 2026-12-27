<p align="center">
  <img src="docs/images/gram_light.png" width="96" height="96" alt="Semplice 留声机应用图标">
</p>
<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Android 本地音乐播放器" width="100%"></p>

<p align="center"><strong>选一个音乐文件夹，放一张唱片。离线听歌，跟着歌词唱，把喜欢的歌收进歌单。</strong></p>
<p align="center">Android 10+　·　v1.0.1　·　GPL-3.0-only</p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases"><b>下载 APK</b></a>　·　
  <a href="https://github.com/hair-0/SempliceExtension-Public">配套插件</a>　·　
  <a href="docs/releases/v1.0.1.md">升级指南</a>　·　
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

**本地安装包**统一存放在项目根目录的 `releases/`，按版本分文件夹。v1.0.1 通用包为 `releases/v1.0.1/Semplice-1.0.1.apk`。从 Git 克隆的源码不含本地发布包，打包步骤见[构建说明](docs/build.md#发布)。

1. 在 [Releases](https://github.com/hair-0/Semplice/releases) 选择已发布的 APK。大多数手机选 `arm64-v8a`，不确定就选通用包，如 `Semplice-1.0.1.apk`。
2. 在「歌曲」点「本机曲库」，添加单曲或选择音乐文件夹。你也可以在「设置 → 权限管理 → 音乐文件夹」管理目录。
3. 点歌，再点底部播放栏。轻触封面可切换黑胶和静态封面。在「播放」调整倍速、音量和定时，在「歌词」导入 LRC、校准时间或打开桌面歌词。

**本地播放无需登录或授权插件。** 换机前可在设置中导出备份。请单独复制音频文件，妥善保管未加密的备份。

## 打开「探索」

v1.0.1 随包提供四个[官方插件](https://github.com/hair-0/SempliceExtension-Public/tree/v1.0.0)。打开「AI 曲库工具」可以选封面、整理歌词。要处理整张专辑，可以在「批量操作台」编排步骤。「听歌统计」和「AI 统计」分别展示收听排行和模型用量。

**插件默认启用，权限由你选择。** 首次打开时，核对签名和访问域名，勾选所需权限并保存。取消可留到下次再决定。使用批量 AI 步骤前，请先授权「AI 曲库工具」访问曲库和使用模型。两个统计插件须分别授权，之后才会按设置记录相应数据。

<p align="center">
  <a href="docs/images/v1/library.png"><img src="docs/images/v1/library.png" alt="音乐库的专辑网格" width="31%"></a>
  <a href="docs/images/v1.0.1/explore.png"><img src="docs/images/v1.0.1/explore.png" alt="探索页的四个预装插件及首次授权提示" width="31%"></a>
  <a href="docs/images/v1/plugin-example.hello-semplice.png"><img src="docs/images/v1/plugin-example.hello-semplice.png" alt="手动导入的公开示例" width="31%"></a>
</p>

1. 要添加或更新插件，在「探索」点右上角「＋」，选择本地 `.js` 或 `.zip`，也可粘贴下载直链并点「读取链接」。想先体验导入流程，可以使用[零权限示例](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js)。
2. 查看来源、版本、权限与访问域名，确认后导入。未签名脚本的作者身份未经验证，请只导入你信任的代码。
3. 回到「探索」打开插件。更新时重新导入同一插件的新版本，配置会随之保留。可在「设置 → 插件管理」停用、撤销权限、回退或卸载。卸载后不会自动重装，可从[官方插件发布页](https://github.com/hair-0/SempliceExtension-Public/releases/tag/v1.0.0)下载签名 ZIP 重新导入。

插件采用 **Semplice JavaScript API**，与播放器独立更新。其他播放器的脚本需要适配。想写自己的工具，可以从[中文开发指南](sdk/README.md)、[模板](sdk/template)、[类型声明](sdk/semplice.d.ts)和[清单规范](sdk/manifest.schema.json)开始。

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

[独立构建与测试](docs/build.md) · [参与开发](CONTRIBUTING.md) · [v1.0.1 验证记录](docs/verification-v1.0.1.md) · [安全反馈](SECURITY.md)

</details>

截图来自 Android 测试设备。演示音频使用原创片段及 triangelx 的 [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)（CC0）。演示曲库与示例插件均未打入 APK。

[GPL-3.0-only](LICENSE) · [第三方许可](THIRD_PARTY_NOTICES.md)
