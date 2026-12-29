# 为 Semplice 编写第一个插件

[English](README.en.md) · [类型声明](semplice.d.ts) · [清单规范](manifest.schema.json) · [示例](examples) · [项目主页](../README.md)

插件 API **1.0.0**。使用 JavaScript 编写功能，返回页面内容，由 Semplice 绘制列表、表单和按钮。只需要公开仓库、一个文本编辑器和安装了 Semplice 1.0.0 或更新版本的安卓设备。

## 先在手机上试试

1. 在「探索」点「＋」或在「插件管理」点添加按钮。选「从手机安装」打开原始文件，或选「从链接安装」粘贴下表中的 HTTPS 直链，点「继续」。
2. 核对 ID、版本、作者、签名、域名和权限。示例均为未签名脚本，可以先查看源码。仅勾选愿意授予的权限，再点「确认安装」。
3. 返回「探索」打开插件。遇到问题时，在插件管理中展开对应条目，检查权限、依赖和上次运行错误。

| 可导入的文件 | 操作与预期结果 | 所需权限 |
| --- | --- | --- |
| [你好，Semplice](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js) | 点「点我试试」，看到成功提示 | 无 |
| [曲目检查器](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/local-music-inspector.js) | 搜索本地曲目，点结果查看专辑、艺术家与时长 | 曲库 |
| [歌词演示](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/demo-lyrics-provider.js) | 搜索「海风」，预览示例歌词，选择一首测试曲目并查看保存确认。可直接取消 | 曲库、歌词 |

这三个示例使用本地数据。歌词示例中的文本仅供测试，确认保存会修改所选歌曲在播放器里的歌词。建议选择单独的测试曲目。

## 从单文件开始

把下面内容保存为 UTF-8 编码的 `hello.js`。首行的清单必须完整保留在同一行。把 `example.my-greeting` 和作者改成自己的标识，再导入文件。

```js
// @semplice {"id":"example.my-greeting","name":"每日问候","version":"1.0.0","author":"Your name","description":"显示一句问候语。","apiVersion":"^1.0.0","capabilities":["explore"],"permissions":[]}
definePlugin({
  home({lang}) {
    return {
      title: lang === "zh" ? "每日问候" : "Daily greeting",
      rows: [{title: "Hello, Semplice!"}],
      actions: [{title: "♫", method: "wave"}]
    };
  },
  wave() {
    return {message: "♪ ♫ ♪"};
  }
});
```

脚本加载时只注册一次 `definePlugin`。宿主打开插件时调用 `home(input)`，点击按钮后调用按钮指定的同名方法。只返回 `message` 会保留当前界面。每次调用都会启动新的隔离环境，跨调用的状态可放在按钮的 `data` 或已授权的 `semplice.storage` 中。

## 打包 ZIP

复制 [template](template) 目录，编辑 `manifest.json` 和 `index.js`。模板通过一个表单保存问候语。打包工具需要 Python 3.10+ 和 Node.js 22+，签名或验证签名还需要 OpenSSL。以下命令在主仓库根目录运行。

```sh
python3 sdk/pack.py sdk/examples/hello-semplice.js
python3 sdk/pack.py sdk/template -o build/my-first-plugin.zip
python3 sdk/pack.py build/my-first-plugin.zip
node sdk/test.mjs
python3 sdk/test_pack.py
```

- 工具检查清单和 JavaScript 语法，打包时只收录清单、入口、声明的图标和 `assets/` 目录。运行示例测试时只加载仓库内的演示脚本。
- `assets/` 中的 `node_modules`、`__pycache__` 和 `.pytest_cache` 目录会自动跳过。工具拒绝包含 PEM 私钥标记的文件。发布前请检查 ZIP 内容，确保没有令牌或其他凭据。
- ZIP 根目录直接放置清单和入口。入口默认 `index.js`。多文件项目请先将 JS 依赖打包到同一个入口，运行环境没有 Node、DOM、`require` 或原生 Android 对象。
- 图标推荐 256 × 256 像素的 PNG，亦可使用 WEBP、JPG 或 JPEG。普通资源可使用 JS、JSON、图片、TXT 或 Markdown。脚本需要的数据请在构建时合入入口。程序不会自动加载额外的脚本文件。
- ZIP 上限 8 MiB，展开后共 16 MiB，最多 128 项。单文件脚本和 ZIP 每个文件最多 4 MiB，清单最多 64 KiB。路径用正斜线，各段用英文字母、数字、下划线、点和连字符，首字符为字母、数字或下划线。
- 在编辑器中引用 [semplice.d.ts](semplice.d.ts) 即可获得接口提示。将 [manifest.schema.json](manifest.schema.json) 作为编辑器的外部 JSON Schema 关联，清单中不添加额外字段。

## 页面与接口

页面方法接收 `lang`、`query`、`data`、`fields` 和可选的 `task`。授予曲库权限后，还可能得到 `track` 和 `selected`。返回值应可序列化为 JSON。详见 [类型声明](semplice.d.ts)。

| 字段 | 宿主行为 |
| --- | --- |
| `rows` | 列表，支持 `title`、`subtitle`、远程 `image`、0 到 1 的 `bar`、按钮及勾选用的 `selectable` |
| `actions` | 每个操作包含 `title`、`method`，可附加 `data` 对象。方法名使用字母、数字和下划线，以字母或下划线开头 |
| `query` | 显示搜索框并以该字符串作为提示。提交时调用 `search(input)` |
| `fields` | 每项提供 `key`、`label`、`value`。提交时由 `input.fields[key]` 读取。密码样式只隐藏显示，密钥交给宿主的模型设置管理 |
| `message` | 显示简短的操作提示。需要切换页面时同时返回列表、表单、搜索框或按钮 |

每页最多展示 1,000 行、30 个表单字段，每个按钮组最多 40 项，最多选择 500 条。页面返回值和插件发给宿主的调用参数最多嵌套 64 层对象或数组。请使用分页，避免提交大段嵌套数据。

以下调用均返回 Promise。权限名称与清单 `permissions` 中的字符串一致。用户可以拒绝或随时撤回授权，请处理调用失败、取消和结果为空的情况。

| 命名空间 | 常用操作 |
| --- | --- |
| `semplice.library` | `list({query,offset,limit})` 每次最多 250 首，`get({id})` 查详情，`propose`、`portrait` 提交修改建议 |
| `semplice.player` | `current()` 查看当前播放，`play({id})` 播放本地歌曲，或传入远程媒体描述 |
| `semplice.lyrics` | `get({id})` 读取歌词，`propose({id,text})` 提交预览，可附加字符串 `translation`。设置 `writeBack:true` 会另行申请写入旁挂歌词文件 |
| `semplice.storage` | `get({key})` 和 `set({key,value})` 操作插件私有 JSON。值为 null 时删除。每个版本上限 512 键、1 MiB |
| `semplice.network` | `request({url})` 返回状态码、部分响应头和正文。支持 GET、HEAD、POST，站点和重定向必须符合清单域名，`wait({ms})` 最多等待 5 秒 |
| `semplice.downloads` | `add(media)` 提交下载请求。用户确认后由宿主管理队列 |
| `semplice.ai` | `configure()` 打开模型设置，`generate({task,prompt})` 请求生成，`transcribe({id})` 请求听写。调用前由用户确认发送内容，可能产生费用 |
| `semplice.statistics` | `listening({days})`、`ai({days})`、`history()` 读取本地数据。预算修改和撤销需用户确认 |
| `semplice.events` | `plugins()` 和 `progress({message})` 需要 events 权限，`current()` 还需要 player 权限。自播放器 1.0.1 起，`plugins()` 跳过待授权的预装插件。跨插件的 `events.call` 仅向签名验证通过的批量操作台开放，接收曲目的插件须有曲库权限 |
| `semplice.ui` | `message({message})` 显示进度，无须额外权限。打开外部链接的 `open({url})` 需要 network 和用户确认 |

### 标签和图表

播放器 v1.0.2 增加了可选页面字段，API 版本保持 1.0.0。把同组按钮放进 `toolbar`，设置相同的 `group`，用 `selected: true` 标注当前项。普通操作放在 `actions`，主按钮可设为 `kind: "primary"`。歌曲和候选项放入 `rows`。`track` 显示选中曲目，读取本地封面需要曲库权限。连续两个页面设为 `replace: true` 可在切换筛选时保留滚动位置。

`metrics` 支持 12 项。每页至多 4 个 `charts`，可给每张图设置 `controls`。柱状图和折线图（`bar`、`line`）最多 720 个点，环图（`ring`）最多 8 项，日历（`calendar`）最多 366 个连续日期，标签为 `YYYY-MM-DD`。数据点提供 `label`、非负有限的 `value` 和可选的 `detail`。`failed` 代表总数中的失败部分，`unknown` 标记费用不全的日期。

已声明并获得统计权限的插件可在 `input.features?.statsSummary` 为真时调用 `semplice.statistics.summary`。按本地日历统计今日、近 7 天、近 30 天或全部时间（`days: 0`）。全部时间的趋势按月汇总。日历始终覆盖过去一年。每页返回最多 50 条排行，`more` 为真时将 `offset` 增加 50。占比按所选指标取前五项及其余合计。费用只加总已知值，`unknown` 是费用未知的次数。详见[类型声明](semplice.d.ts)和[听歌统计示例](../plugins/extensions/listening-statistics/index.js)。

### v1.0.2-alpha 的勾选行为

- 曲目行设置 `selectable` 为稳定 ID 后，播放器在列表顶部显示「全选本页」。首次加载默认选中符合条件的行。用户已清空的行在同一范围内重新加载时不会自动选回。已有明确选区时，以传入的选区为准。
- 同一查询的各页沿用 `selectionScope`，新查询换用新的值。每页建议不超过 500 条可选记录。超过已选上限时保持原选区并提示用户缩小范围。只有授予曲库权限后才能收到 `input.selected`。
- 由插件管理的行可设 `checkState` 为 `"none"`、`"some"` 或 `"all"`，并配置 `method` 与 `data`。这一用法请省略 `selectable`。连续返回相同的非空 `selectionGroup` 时，页面原位更新，避免每次勾选都多出一个返回步骤。
- 宿主已经移除 `semplice.library.playlist`。请从脚本中移除创建歌单的入口和调用。API 版本仍为 1.0.0，新增页面属性均为可选。

### 1.0.2 的可选能力

- `input.features?.editPreviews` 为真时，可在检索前调用 `semplice.library.get({id, preview: "tags"})`。编辑封面或同时更改封面和标签时选 `"artwork"`，修改歌词时选 `"lyrics"` 并申请歌词权限。把返回的 `previewId` 与歌曲 `id` 一起交给 `library.propose` 或 `lyrics.propose`。标识只在当前插件页面内有效，最多保留 64 次预览。保存后或收到过期提示时请重新读取歌曲并让用户确认。请勿将标识写入偏好、批量任务或上传服务。

- `input.features?.lyricRows` 为真时，使用 `preview: "lyrics"` 取得预览标识，再调用 `semplice.lyrics.get({id, format: "sourceRows"})` 读取原文数组。用 `semplice.lyrics.propose({id, previewId, translations})` 提交等长的单行译文数组，保留原文和时间信息。预览过期、数量不符或某行为空时，播放器会拒绝保存。
- 在播放器 v1.0.2-beta 及以后，若 `input.features?.lyricReceipts` 为真，给 `lyrics.propose` 传入 `receipt:true` 可在保存并回读成功后得到 `{id, rows, location}`。其中 `rows` 为保存的歌词行数，`location` 为 `"app"`（仅限应用）或 `"app+sidecar"`（同时保存同名 LRC）。即使请求了 `writeBack:true`，也请根据实际返回位置提示用户。未请求回执时仍返回布尔值。
- 自 v1.0.3-beta 起，若歌词已保存在应用内但未能写入同名 LRC，回执可带有 `sidecarIssue` 和本地化的 `message`。请保留已保存的草稿，让用户单独重试文件写入。向 `library.propose` 传入 `receipt:true` 可获得 `{changed, location}`。位置为 `"app"` 或 `"file"`，已一致的字段返回 `changed:false`。较早的宿主仍返回布尔值。
- `input.features?.filterMissing` 为真时，可调用 `semplice.library.filterMissing({missing: "metadata", query: "", offset: 0, limit: 100})`。筛选缺少歌词的歌曲用 `"lyrics"`，同时需要歌词权限。返回的 `items` 最多 100 条。下一次将返回的 `offset` 原样传回，直到达到 `total`。每次调用最多检查约 20 秒，空页也可能还有后续结果。切换条件时从头开始。
- `input.features?.statsPeriods` 为真时，统计汇总支持 `days: 90` 和 `days: 365`，也可用 `period` 选择 `week`、`month`、`year` 或 `custom`。自定义范围需要 `from` 和 `to`，格式为 `YYYY-MM-DD`，含首尾两天，上限 366 天，截止日期不能超过今天。周从周一开始。自然周期比较上期同一进度，滚动和自定义范围比较紧邻的等长区间。读取 `previous` 和 `yearAgo` 前请判断是否存在。
- 插件 API 仍为 1.0.0。分时数据、扫描任务、批量恢复、版本检索和报告分享由宿主限制给对应的内置签名插件。其他插件可使用上述公开方法。扩展能力标志不会跳过权限检查。

### 网络与音源

清单中的 `domains` 使用小写主机名，例如 `["music.example.org","*.cdn.example.org"]`。通配符只匹配子域名。仅可使用公开 HTTPS 地址。不要附带密码、Cookie、模型密钥或访问令牌。域名变更时也应提示用户重新核对。

音源插件声明 `stream` 能力及 `network`、`player` 权限。提供下载功能时再声明 `download` 能力和 `downloads` 权限。通过 `tracks({sourceId})` 返回媒体描述数组，`resolveAudio({sourceId,trackId})` 返回 `{urls,referer}`。两个 ID 均使用 1 到 192 个英文字母、数字或 `._~-`。请始终保存稳定 ID，临时播放地址在实际播放时获取。只处理允许使用的音频，原站拒绝请求时向用户说明限制。

v1.0.2-beta 支持在 `downloads.add({...media, receipt:true})` 中请求回执。`state` 为 `QUEUED` 表示已经排队，`ACTIVE` 表示已有任务，`SAVED` 表示曲库中已有文件。请求播放远程音轨时，`player.play({...media, receipt:true})` 返回的 `REQUESTED` 仅表示播放器已接收请求。未请求回执及旧版宿主仍使用布尔结果。播放和下载的最终状态以宿主为准。

音源返回的候选地址逐条核对，保留前三个合法、不重复的 HTTPS 地址。优先提供同一音轨同一编码的备用地址。来源明确要求验证、登录或限流时请停止自动重试。

## 更新与分发

插件 ID 使用稳定的小写标识，例如 `org.example.lyrics`。版本使用三段数字，独立于播放器。API 和依赖支持精确版本及 `^1.0.0` 形式的兼容范围。`dependencies` 是必需插件的 ID 和版本映射，缺失、停用或循环依赖时无法运行。

更新时保留 ID，将版本升至例如 `1.0.1` 后重新导入。确认前可查看新版本权限和域名。宿主保留上一版本的插件包和私有配置快照，回退时不会恢复已撤销的权限。清除数据会一并清理上一版本的配置快照。

第三方可发布未签名的 JS 或 ZIP，附带代码、版本说明和 SHA-256 校验值。用户应自行确认来源。受保护的 ID 及已签名插件要求发行方签名。自定义发行版可替换宿主信任的公钥，签名私钥请始终保存在仓库外。

```sh
python3 sdk/pack.py sdk/template -o build/signed.zip --key "$SIGNING_KEY" --public-key "$PUBLIC_KEY"
python3 sdk/pack.py build/signed.zip --require-signature --public-key "$PUBLIC_KEY"
```

签名使用 P-256 和 SHA-256。按 ZIP 内文件路径升序排列，逐行拼接小写 SHA-256、两个空格、相对路径和 LF。对 UTF-8 清单签名，将 DER 编码签名保存为根目录的 `signature.der`，签名文件本身不参与摘要。工具默认使用 [发行方公钥](official-plugin.pem)。本地验证使用自选密钥时，原版应用仍仅信任内置公钥。

[参与开发](../CONTRIBUTING.md) · [安全反馈](../SECURITY.md) · [许可证](../LICENSE)
