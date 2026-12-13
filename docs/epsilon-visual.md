# Semplice v0.1.7-epsilon · 外观与交互

## 第一次打开

新装或首次从旧版本进入 epsilon 时，应用会重设一次当前外观。已保存的主题预设、歌单、音乐文件、插件开关和资料库仍保留。之后更改外观、重开应用或恢复配置都不会再次触发重设。

- 默认使用兰紫流动渐变、25 dp 圆角和 60% 不透明度的液态玻璃卡片。最近播放与下载管理并排，音乐库使用列表，像素舞台关闭。
- 字号为 100%，英文用 Crimson Text，中文用霞鹜文楷，序号用 Dancing Script。完整的 [霞鹜文楷 Regular](https://github.com/lxgw/LxgwWenKai/blob/f4cc16fa07f7d115135d203065e711d43c3076d3/fonts/TTF/LXGWWenKai-Regular.ttf) 随包提供，保留[字体授权](../app/src/main/assets/licenses/OFL-LXGW.txt)。默认在首次显示汉字或打开文字输入框时加载字库，页面之间共享已解压的字体。Noto Sans SC 和 Noto Serif SC 改为按需下载，校验文件后离线留存。旧预设引用 Noto 时，准备好字体前使用系统字体。
- 在「设置 → 基本设置 → 默认启动页面」选择歌曲、音乐库、探索、设置或上次所在主页面。此项影响冷启动。旋转屏幕保留当前页面，通知和分享链接仍可打开指定内容。

## 背景和可读性

「统一使用全局背景」默认开启，所有主页面、播放页、歌词和队列都使用当前明暗主题的全局背景。关闭后可单独设置各页，未设置的页面继承全局背景。切回全局时保留各页配置。图片、动画和视频可选择居中裁剪、完整显示、模糊延展、拉伸填充或手动构图。手动模式支持拖动、双指缩放至 400% 和一键复位。模糊延展的视频边缘取自静态预览，减少重复解码。

四种流动渐变由 [WallpaperMotion.kt](../app/src/main/java/app/semplice/player/design/WallpaperMotion.kt) 的色值和 Canvas 绘制生成，不包含第三方壁纸素材。项目许可适用于相关代码。导入的背景图片或视频由使用者自行选择。

对比度模式直接调整图标颜色，统一衬底和高对比度模式在工具栏整行增加衬底。Android 13 及以上可对壁纸逐像素限制明暗范围，旧设备和节能模式降低壁纸不透明度。跟随封面取色是可选项，影响播放控件和底栏。开启统一背景后，专辑封面不会替换全局壁纸。

## 播放与像素舞台

点播放大封面进入「封面显示」。经典、唱片、沉浸、极简四种布局共用同一播放状态。唱片布局会临时使用黑胶样式，切换回其他布局后沿用先前的静态或黑胶选择。唱针随播放进度从外圈移向内圈，暂停时抬起，换曲后重新落针。沉浸布局优先展示歌词。极简布局收起工具文字说明。动态效果会在省电、息屏或系统停用动画时降级。

像素舞台使用本地时钟、固定日期节日、播放状态和可用的低频节拍。天气默认关闭，开启时手动输入城市并确认。系统地理编码服务查询城市名，应用向 [MET Norway](https://api.met.no/weatherapi/locationforecast/2.0/documentation) 发送保留两位小数的城市坐标，无需定位权限。天气仅随可见舞台按需刷新，正常结果至少缓存一小时。无法解析城市或天气服务不可用时保留本地场景。清除城市可关闭天气并移除本机缓存，授权不随配置迁移。天气数据来自挪威气象局，遵循其[使用条款](https://developer.yr.no/doc/TermsOfService/)和 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。

## 回归检查

- `EpsilonVisualTest` 覆盖一次性迁移、主题继承、双指构图边界、图标对比度、布局选择、唱针角度和天气降级。
- `EpsilonVisualDeviceTest` 在滑动、进入子页和连续反向点击导航后校验歌曲列表左右边界，容差为 1 像素。
- `ReliabilityDeviceTest` 覆盖离线读取内置完整字库。Semplice 内置字库解压后为 25,928,940 字节，SHA-256 为 `2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b`。
- 可选 Noto 字体取自 [delta 固定提交](https://github.com/hair-0/Semplice/tree/89cdd564724c5b54f8bf2b6d6f3b6c3a7c9be699/app/src/main/assets/fonts)。两套字库均已完整取回并核对原文件和解压后的 SHA-256。摘要与 [FontCatalog.kt](../app/src/main/java/app/semplice/player/data/FontCatalog.kt) 一致。

导航和玻璃材质参考 [Compose Pager](https://developer.android.com/develop/ui/compose/layouts/pager)、[Melox](https://github.com/Inefy-03/Melox) 与 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)。背景动效与天气授权参考 [HypnoticCanvas](https://github.com/mikepenz/HypnoticCanvas)、[Breezy Weather](https://github.com/breezy-weather/breezy-weather) 和 [Android Geocoder](https://developer.android.com/reference/android/location/Geocoder)。
