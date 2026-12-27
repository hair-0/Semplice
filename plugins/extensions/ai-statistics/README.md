<img src="icon.png" width="64" alt="">

# AI 统计

[内置签名包 v1.0.2](../../../app/src/main/assets/plugins/ai-statistics-1.0.2.zip) · Semplice API 1.x · [安装与更新](../../README.md) · [更新记录](CHANGELOG.md)

了解模型用量、费用与任务记录，管理预算或撤销修改。

## 核对模型用量并设置预算

1. 启用 AI 统计后，通过 AI 曲库工具完成一次已授权的模型调用。
2. 按模型或功能查看占比，切换指标比较调用、Token 和已知费用的趋势。点折线上的日期或过去一年的日历圆点，再点「查看所选日期」核对当天记录。费用未知的调用单独说明，不计入费用图。
3. 在「预算与单价」输入月预算及计价表。打开「修改记录」可核对并撤销仍可恢复的更改。

<p align="center">
  <a href="../../docs/images/ai-statistics.png"><img src="../../docs/images/ai-statistics.png" alt="折线图分别显示成功和失败的调用次数，下方列出所选日期的明细" width="31%"></a>
  <a href="../../docs/images/ai-statistics-ring.png"><img src="../../docs/images/ai-statistics-ring.png" alt="不同模型调用占比" width="31%"></a>
  <a href="../../docs/images/ai-statistics-calendar.png"><img src="../../docs/images/ai-statistics-calendar.png" alt="每日活动日历和模型排行" width="31%"></a>
</p>

可查看本周、本月、今年和自定义时间段的用量，检查失败分类和平均耗时。预算按当月已知费用计算。费用未知的调用会标明，不能将它们视作免费。预览统计图片后再选择分享目标。

## 权限与数据

仅读取和管理播放器中的统计、单价与修改记录。此插件不请求网络，也不需要模型密钥。

预算为美元估算值，0 表示关闭预算提醒。计价表的键使用服务商名称、空格、斜杠、空格和模型名，示例见下方。价格需要你按服务商实际费率更新。

示例字段分别代表每百万输入与输出 token 的费用，以及每分钟音频的费用。数值只演示格式。

```json
{"Example / my-model":{"input":1.5,"output":4,"audioMinute":0.01}}
```

[清单与授权域名](manifest.json) · [入口脚本](index.js) · [本地测试](../../docs/development.md)
