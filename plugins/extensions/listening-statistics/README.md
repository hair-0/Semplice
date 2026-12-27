<img src="icon.png" width="64" alt="">

# 听歌统计

[内置签名包 v1.0.2](../../../app/src/main/assets/plugins/listening-statistics-1.0.2.zip) · Semplice API 1.x · [安装与更新](../../README.md) · [更新记录](CHANGELOG.md)

按时间段查看收听趋势、歌曲、艺人与专辑排行。

## 查看本周最常播放的歌曲

1. 为插件授予统计权限，播放几首本地歌曲后打开「听歌统计」。
2. 切到「近 7 天」和「曲目」，比较播放时长和次数。点歌曲可播放，点「隐藏封面」可精简列表。
3. 在柱状图和折线图之间切换，点选日期查看数值。切换至艺人或专辑查看占比。横向滑动日历，点选圆点后按「查看所选日期」核对当天记录。

<p align="center">
  <a href="../../docs/images/listening-statistics-bar.png"><img src="../../docs/images/listening-statistics-bar.png" alt="听歌统计柱状图" width="31%"></a>
  <a href="../../docs/images/listening-statistics-ring.png"><img src="../../docs/images/listening-statistics-ring.png" alt="曲目收听占比" width="31%"></a>
  <a href="../../docs/images/listening-statistics-calendar.png"><img src="../../docs/images/listening-statistics-calendar.png" alt="收听点阵日历和排行" width="31%"></a>
</p>

选择自然周、月、年或自定义日期后，可从趋势查看每日详情，也可预览并分享统计图片。分时统计默认关闭，在本机自愿开启后只记录此后的收听时长。可单独关闭或清除。播放器的「设置 → 基本设置 → 收听数据与推荐」也提供清除入口，停用或卸载插件后仍可用。生成本页排行歌单需另授曲库权限，只包含可用的本地曲目。

## 权限与数据

统计数据由播放器在本地汇总。播放权限用于点击歌曲试听，存储权限用于保留封面显示偏好。此插件不请求网络。

没有记录的日期保留空条，便于比较连续日期。全天统计按设备当地日期分组。首次启用前没有采集到的数据无法补录。

[清单与授权域名](manifest.json) · [入口脚本](index.js) · [本地测试](../../docs/development.md)
