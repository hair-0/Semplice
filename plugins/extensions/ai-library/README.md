<img src="icon.png" width="64" alt="">

# AI 曲库工具

[内置签名包 v1.0.2](../../../app/src/main/assets/plugins/ai-library-1.0.2.zip) · Semplice API 1.x · [安装与更新](../../README.md) · [更新记录](CHANGELOG.md)

比对歌曲信息和封面，听写、校时、翻译歌词或创建歌单。

## 比较不同发行版本的专辑封面

1. 点模式切换按钮，选「专辑封面」。使用当前歌曲或点「选择歌曲」，核对歌名和艺人后点「查找版本」。单条结果直接预览，多条结果可按需挑选。
2. 按专辑名、年份和发行地区挑选。手动选择可直接预览封面，也可点「请模型推荐」并检查将发送的数据。
3. 核对图片后，选择「仅应用内」或「写入原文件」。原文件写入还取决于播放器的写入设置与系统授权。

<p align="center">
  <a href="../../docs/images/ai-library.png"><img src="../../docs/images/ai-library.png" alt="选择歌曲入口" width="31%"></a>
  <a href="../../docs/images/track-picker.png"><img src="../../docs/images/track-picker.png" alt="搜索本地歌曲" width="31%"></a>
  <a href="../../docs/images/selected-track.png"><img src="../../docs/images/selected-track.png" alt="编辑选中歌曲的检索词并查找版本" width="31%"></a>
</p>

点「查找版本」后可以先查看已返回的结果。对不确定的匹配请核对艺人、时长、发行版本和封面来源。个别来源暂不可用时可重试。查找发行版本本身无需使用语言模型。

## 权限与数据

联网用于 Apple Music、MusicBrainz、Deezer、LRCLIB 及相应图片服务。模型与听写服务通过播放器配置，逐次确认后调用。存储权限保存模式与提示词。

设置模型前也可手动比较版本。听写和校时会发送音频。文字处理只提交对应内容。建议先用测试曲目核对效果，并在更改原文件前保留备份。

[清单与授权域名](manifest.json) · [入口脚本](index.js) · [本地测试](../../docs/development.md)
