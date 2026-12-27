# 开发与验证

四个公开插件从 Semplice v1.0.2 起在 [plugins/extensions/](../extensions/) 维护。每个插件目录包含 `manifest.json`、`index.js`、`icon.png`、使用说明和更新记录。播放器每次操作都会重新建立脚本环境，跨操作状态由按钮参数或插件私有存储传递。详见 [Semplice SDK](../../sdk/README.md)。

## 离线测试

在 Semplice 项目根目录使用 Node.js 22+、Python 3.10+ 和 OpenSSL。测试使用本地夹具，不需要网络和模型密钥。

```sh
node plugins/tests/plugins.test.mjs
python3 tools/test_bundled_plugins.py
python3 sdk/pack.py plugins/extensions/ai-library
python3 sdk/pack.py app/src/main/assets/plugins/ai-library-1.0.1.zip --require-signature
(cd app/src/main/assets/plugins && sha256sum --check SHA256SUMS)
```

脚本测试涵盖中英文页面、候选筛选、目录故障、歌词时间轴、批量恢复和统计。宿主测试检查签名、配置迁移、升级和回退。模拟结果无法保证外部目录或付费模型当前可用。

## 发布内置插件

1. 修改源码并更新相应插件的清单版本和更新记录。执行脚本测试。旧版随包 ZIP 的摘要应先保留到 `PackageStore.kt` 的 `BUNDLED_RELEASES`。
2. 发行维护者使用仓库外的发行密钥为变更的插件签名。命令形如 `python3 sdk/pack.py plugins/extensions/<id> -o app/src/main/assets/plugins/<id>-<version>.zip --key "$SIGNING_KEY"`。用 `--require-signature` 验证后，在资源目录中仅保留每个插件的当前签名 ZIP。
3. 在资源目录执行 `sha256sum *.zip > SHA256SUMS` 和 `sha256sum SHA256SUMS`。核对结果，将清单摘要写入 `tools/check_bundled_plugins.py` 的 `INDEX_SHA256`。同步更新宿主版本映射、首次授权提示和迁移测试。
4. 运行[完整构建验证](../../docs/build.md)。校验脚本将签名包与仓库中的源文件逐一比对。构建只读取已签名包，不需要发行私钥。

第三方开发者请从 [SDK 模板](../../sdk/template/) 开始，使用独立 ID 和作者名。四个保留 ID 需要发行签名。私有插件源码、安装包、访问令牌和签名私钥请保存在本项目之外。
