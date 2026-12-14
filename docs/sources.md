# Semplice 静态音源格式 v1

这是 0.1.0 的历史格式。0.2.0 起保留旧目录数据，但不再导入、搜索或下载这些清单。当前插件请使用 [JavaScript 开发指南](../sdk/README.md)。

音源是 UTF-8 JSON 文档。可以保存到本机，也可以放在能直接返回 JSON 的 HTTPS 静态托管站，无需运行搜索 API。搜索在设备上按标题、艺人匹配，只有用户导入 HTTPS 清单或点击下载时才发出网络请求。

历史示例见 [example-source.json](../app/src/androidTest/assets/example-source.json)。音频由 triangelx 创作，在 Wikimedia Commons 以 CC0 发布。 [文件和许可](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav)

~~~json
{
  "schemaVersion": 1,
  "id": "semplice.cc0-example",
  "name": "Semplice CC0 Demo",
  "tracks": [
    {
      "id": "emotional-piano",
      "title": "Emotional Piano",
      "artist": "triangelx",
      "downloadUrl": "https://upload.wikimedia.org/wikipedia/commons/7/70/Emotional_piano.wav",
      "mimeType": "audio/wav"
    }
  ]
}
~~~

- 音源 ID 和曲目 ID 由 1 到 64 个 ASCII 字母、数字、点、下划线或连字符组成，首字符必须是字母或数字。曲目 ID 在当前音源中唯一。重导入同一个音源 ID 会替换其目录。
- 名称最多 100 字符。标题和可选艺人最多 200 字符。清单最多 2 MiB、5,000 首曲目。
- 下载地址必须直接指向可访问的 HTTPS 音频文件。无 URL 内账号密码、不接收非 HTTPS 重定向，不支持自定义请求头、认证或脚本。支持 audio/mpeg、audio/flac、audio/mp4、audio/aac、audio/wav、audio/ogg 和 audio/opus 及常见 MIME 别名。
- 下载单文件上限为 256 MiB。断网时任务等待网络，取消或失败后重试会重新传输。取消和失败的未发布文件不会出现在曲库。删除音源只会移除曲目目录，不影响下载过的文件。
- 若要换一首曲目，用新的曲目 ID。更新同 ID 曲目的地址不会覆盖已经下载的可用文件。
