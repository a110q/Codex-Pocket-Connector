# Codex Pocket 0.9.29（88）发布记录

在工作空间点「刚完成」→「全部来源」，按项目或目录找回对话。手机可以放大查看电脑提供的图片，也能按电脑支持情况编辑排队消息、移出队列或打开侧边聊天。超长对话未读完时会明确提示。 [查看操作步骤](USER_GUIDE.md#管理排队消息)

## 下载与更新

- [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.29) 已发布，标签 `v0.9.29` 指向 [67e66ff](https://github.com/a110q/Codex-Pocket-Connector/commit/67e66ffbd7fd9703f376ecc4d7140b15831056d8)。主分支和版本标签的自动检查均已通过。
- [Android APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29/Codex-Pocket-0.9.29.apk) · [macOS ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29/Codex-Pocket-Connector-0.9.29-macOS.zip) · [Windows EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29/Codex-Pocket-Connector-0.9.29-Windows.exe) · [Windows 免安装 ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29/Codex-Pocket-Connector-0.9.29-Windows.zip) · [校验文件](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29/SHA256SUMS.txt)。
- 应用内稳定版已从 [0.9.28（87）](release-0.9.28.md) 升至 0.9.29（88）。建议手机和电脑连接器分别点「检测更新」，两端一起升级。

## 验证范围

发布前已备份旧清单和发布记录，先从公网完整下载并校验三个新包，再切换清单。上线后清单验签通过，与本地签署的候选文件逐字节一致。中继和更新服务没有重启。

以 0.9.28（87）的版本参数调用项目更新模块，Android、macOS 和 Windows 三个平台都能检测并下载新版，内容与 GitHub 实际下载的文件一致。传入 0.9.29（88）均显示已是最新版本。这是更新链路验证，不是三端实机安装验收。[测试与限制](verification-0.9.29.md)

## 安装包校验值

```text
3d21dbc094285c3165994ea80a827fbac646da81c597f63a840bf3ab2c505193  Codex-Pocket-0.9.29.apk
c81c6bad1021f9032c962f4cd857f09102fad4068f6869b0780a3c3b045f53d7  Codex-Pocket-Connector-0.9.29-macOS.zip
26949140d972771b14b5357cad16e167d7aae0c846bdbbd64234c5bff793cd02  Codex-Pocket-Connector-0.9.29-Windows.exe
6fb06969e5e4980a0a95f5bf9359efded58fef31b333b2b2f007b7512b3760b5  Codex-Pocket-Connector-0.9.29-Windows.zip
```
