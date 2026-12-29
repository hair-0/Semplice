# 更新记录

## 随 Semplice v1.0.3-beta 提供

[AI 曲库工具 v1.0.5](extensions/ai-library/CHANGELOG.md) 支持把已保存在应用内的选择写回音频。合并写回的标签和封面可以一同撤销。[批量操作台 v1.0.4](extensions/batch-workspace/CHANGELOG.md) 会保留未写入同名 LRC 的步骤，可单独重试写文件。两个插件均沿用原有权限。

## 随 Semplice v1.0.2-alpha 提供

AI 曲库工具、批量操作台和听歌统计升至 1.0.3。曲库工具和批量操作台支持全选与部分选中，核对写回方式后再执行。听歌统计不再需要曲库权限。曲库健康检查保持 1.0.0，AI 统计保持 1.0.2。

## 随 Semplice v1.0.2 提供

新增 [曲库健康检查 v1.0.0](extensions/library-health/CHANGELOG.md)，仅按需在本机检查。其余四个插件更新至 v1.0.2。曲库工具支持逐来源显示检索结果，批量操作台支持按步骤恢复和撤销。两份报告支持日期比较与分享图片。听歌统计的分时记录默认关闭，生成歌单另需曲库权限。

## 插件 v1.0.1（开发版本）

四个插件并入 Semplice 主仓库。AI 曲库工具支持多来源独立检索和单结果预览。批量操作台使用单独的步骤与确认按钮。两个统计插件增加趋势图、占比图和年度活动日历。已卸载的插件可离线恢复。

## [v1.0.0](https://github.com/hair-0/SempliceExtension-Public/releases/tag/v1.0.0)

首批四个配套插件适用于 Semplice JavaScript API 1.x。各自使用独立签名包，可按需安装和更新。

- [AI 曲库工具](extensions/ai-library/CHANGELOG.md) 支持发行版本比对、封面选择、歌词处理和歌单预览。
- [批量操作台](extensions/batch-workspace/CHANGELOG.md) 负责安排多首歌曲的处理顺序，保存任务进度。
- [听歌统计](extensions/listening-statistics/CHANGELOG.md) 按时间段汇总播放排行和收听趋势。
- [AI 统计](extensions/ai-statistics/CHANGELOG.md) 记录模型用量和费用估算，提供预算设置与修改记录。
