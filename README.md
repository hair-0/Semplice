<p align="center">
  <img src="docs/images/gram_light.png" width="96" height="96" alt="Semplice 留声机应用图标">
</p>
<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Android 本地音乐播放器" width="100%"></p>

<p align="center"><strong>选一个音乐文件夹，放一张唱片。离线听歌，跟着歌词唱，把喜欢的歌收进歌单。</strong></p>
<p align="center">Android 10+　·　v1.0.0　·　GPL-3.0-only</p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases"><b>下载 APK</b></a>　·　
  <a href="https://github.com/hair-0/SempliceExtension-Public">配套插件</a>　·　
  <a href="docs/releases/v1.0.0.md">升级指南</a>　·　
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

1. 在 [Releases](https://github.com/hair-0/Semplice/releases) 选择已发布的 APK。大多数手机选 `arm64-v8a`，不确定就选通用包 `Semplice-1.0.0.apk`。
2. 在「歌曲」点「本机曲库」，添加单曲或选择音乐文件夹。你也可以在「设置 → 权限管理 → 音乐文件夹」管理目录。
3. 点歌，再点底部播放栏。轻触封面可切换黑胶和静态封面。在「播放」调整倍速、音量和定时，在「歌词」导入 LRC、校准时间或打开桌面歌词。

**本地播放无需登录或安装插件。** 换机前可在设置中导出备份。请单独复制音频文件，妥善保管未加密的备份。

## 给自己的播放器加一个工具

v1.0.0 **不预装任何插件**。首次打开「探索」，可以导入插件、管理权限，或阅读开发指南。

想给歌曲补封面、批量整理专辑，或看看这周最常播放的歌？[配套插件图文指南](https://github.com/hair-0/SempliceExtension-Public)提供 **AI 曲库工具、批量操作台、听歌统计、AI 统计** 四个独立的签名 ZIP。按需下载，直接导入即可。批量处理前请先启用 AI 曲库工具。

<p align="center">
  <a href="docs/images/v1/library.png"><img src="docs/images/v1/library.png" alt="音乐库的专辑网格" width="31%"></a>
  <a href="docs/images/v1/explore.png"><img src="docs/images/v1/explore.png" alt="纯净安装的探索页" width="31%"></a>
  <a href="docs/images/v1/plugin-example.hello-semplice.png"><img src="docs/images/v1/plugin-example.hello-semplice.png" alt="手动导入的公开示例" width="31%"></a>
</p>

1. 在「探索 → 导入插件」选择本地 `.js` 或 `.zip`，也可粘贴下载直链并点「读取链接」。想先体验导入流程，可以使用[零权限示例](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js)。
2. 查看来源、版本、权限与访问域名，确认后导入。未签名脚本的作者身份未经验证，请只导入你信任的代码。
3. 回到「探索」打开插件。更新时重新导入同一插件的新版本，配置会随之保留。可在「设置 → 插件管理」停用、撤销权限或回退到上一版。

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

[独立构建与测试](docs/build.md) · [参与开发](CONTRIBUTING.md) · [验证记录](docs/verification-v1.0.0.md) · [安全反馈](SECURITY.md)

</details>

截图来自 Android 测试设备。演示音频使用原创片段及 triangelx 的 [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)（CC0）。演示曲库与示例插件均未打入 APK。

[GPL-3.0-only](LICENSE) · [第三方许可](THIRD_PARTY_NOTICES.md)
