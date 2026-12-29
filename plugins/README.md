<p align="center">
  <a href="extensions/library-health/"><img src="extensions/library-health/icon.png" width="54" alt="曲库健康检查"></a>　
  <a href="extensions/ai-library/"><img src="extensions/ai-library/icon.png" width="54" alt="AI 曲库工具"></a>　
  <a href="extensions/batch-workspace/"><img src="extensions/batch-workspace/icon.png" width="54" alt="批量操作台"></a>　
  <a href="extensions/listening-statistics/"><img src="extensions/listening-statistics/icon.png" width="54" alt="听歌统计"></a>　
  <a href="extensions/ai-statistics/"><img src="extensions/ai-statistics/icon.png" width="54" alt="AI 统计"></a>
</p>
<h1 align="center">Semplice 内置插件</h1>

[English](README.en.md) · [返回播放器](../README.md) · [开发与验证](docs/development.md) · [更新记录](CHANGELOG.md)

Semplice v1.0.2-beta 自带以下五个签名插件。首次打开时默认全选。取消不需要的权限后再确认，关闭弹窗不会授权。播放本地音乐无需开启插件。

| 插件 | 使用方法 | 随包版本 |
| --- | --- | --- |
| [曲库健康检查](extensions/library-health/) | 按需检查缺失信息、失效文件与重复版本，只标记问题 | 1.0.0 |
| [AI 曲库工具](extensions/ai-library/) | 核对当前歌曲或点「选择歌曲」。查找发行版本、重试封面预览、整理歌词 | 1.0.4 |
| [批量操作台](extensions/batch-workspace/) | 编辑处理流程、勾选曲目，经确认后逐首处理。中途退出可继续 | 1.0.3 |
| [听歌统计](extensions/listening-statistics/) | 按时长或次数比较收听趋势、曲目和艺人占比、过去一年的收听足迹 | 1.0.3 |
| [AI 统计](extensions/ai-statistics/) | 查看模型调用、失败次数、Token 和已知费用，设置预算并核对修改记录 | 1.0.2 |

<p align="center">
  <a href="docs/images/listening-statistics.png"><img src="docs/images/listening-statistics.png" alt="近七天收听时长" width="31%"></a>
  <a href="docs/images/listening-statistics-ring.png"><img src="docs/images/listening-statistics-ring.png" alt="曲目占比" width="31%"></a>
  <a href="docs/images/listening-statistics-calendar.png"><img src="docs/images/listening-statistics-calendar.png" alt="过去一年收听足迹和歌曲排行" width="31%"></a>
</p>

点柱子或在折线上滑动可逐日查看数值。点环形图或图例查看占比，左右滑动点阵日历可查看更早的日期。截图使用演示数据。

在「探索」右上角可以切换列表或卡片。使用「AI 曲库工具」选择封面时，请核对艺人、专辑和发行版本。播放器会复用已校验的预览图。预览失效时，重新加载并确认后再保存。

## 更新和恢复

升级时一次性补齐「曲库健康检查」。听歌统计移除了曲库权限。分时统计可自愿开启，只保存在本机。

从早期版本覆盖升级时，已安装的原版签名插件随播放器更新。配置、已授予的权限和停用状态随之保留。新增权限或访问域名需要再次确认。主动回退的版本在同一版播放器中不会被再次替换。

卸载后若想恢复，点「探索 → ＋ → 恢复内置插件」，选择插件并核对签名。无需联网。曾选择「卸载并保留设置」的插件可沿用原配置。也可以从[应用资源目录](../app/src/main/assets/plugins/)核对签名包和 SHA-256 清单。

## 安装其他插件

在「探索」点「＋」，选择本地 ZIP、带清单的 JS 或公开 HTTPS 文件直链。需要登录时，在手机浏览器登录有权限的账号，从发布页的 Assets 下载单个插件 ZIP，保留原文件并用 Semplice 打开或分享。私有插件单独分发，只有上表五个插件随播放器提供。

可一次选择或分享最多 12 个文件，预览总量上限 16 MiB。先核对名称、版本和签名，再逐个确认权限。某个文件损坏或网盘读取超时，不影响其他可用文件。把出错的文件下载到手机后可单独重试。正在核对时收到新分享，可保留当前导入，也可切换到新文件。

插件更新中心可比对外部包和已装版本，也可保存公开 HTTPS 发布页地址，之后用浏览器打开。

[编写插件](../sdk/README.md) · [GPL-3.0-only](LICENSE) · [第三方说明](THIRD_PARTY_NOTICES.md)
