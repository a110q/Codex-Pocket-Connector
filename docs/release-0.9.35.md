# Codex Pocket 0.9.35

**构建号 95** · [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.35) · [对应源码](https://github.com/a110q/Codex-Pocket-Connector/commit/2657db9234e94975af142ceff5c3e55b3f60146d) · [自动检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52441581624)

北京时间 2026 年 12 月 29 日 11:42 切换应用内稳定更新，11:43 发布 GitHub 正式版。上一版为 [0.9.34](release-0.9.34.md)。请同时升级手机和电脑连接器。现有账号和配对可保留。

## 在手机上打开历史对话里的文档

点击 Codex 回复中的文件链接。电脑保持在线时，已授权的项目文件可直接打开。如果文件在其他目录，按下面的步骤操作。

1. 在手机核对文件名，点「请电脑确认」。
2. 在电脑连接器检查对话、大小和完整路径。确认是要打开的文件后，点「允许此文件」。
3. 手机自动打开文件。点「保存到手机」可在「下载 / CodexPocket」中找到原件。要看完整排版，点「保存并选择应用」。

![从聊天中的蓝色链接申请并打开 PDF](../design/review/0.9.35/approval.png)

每次请求最多等待两分钟。关闭预览会取消请求。授权只适用于这次连接、这条对话和文件的当前版本。其他文件需要单独确认，文件更改或断线重连后也要再次确认。

原件找不到时，请先核对文件位置。电脑不在身边时，若有「请 Codex 重新交付」，可点它生成一段可编辑的草稿。若回复里有多份文档，请补上所需文件名再发送。已删除的原件无法凭链接恢复。

[Word、Excel 和 PowerPoint 预览](../design/review/0.9.35/office.png) · [文件类型和限制](USER_GUIDE.md#在手机上打开交付文件)

应用内预览上限为 50 MB，保存交付原件最多 100 MB。手机向电脑上传普通文件的上限由管理员单独配置。

## 已验证的范围

- 中文 Android 14 模拟器用 0.9.34 正式客户端检测到更新，下载并通过校验，使用系统安装器升级。安装后首次安装时间不变，回读已安装 APK 与 GitHub 附件一致，再次检查显示当前版本和最新版本均为 0.9.35。
- 使用隔离中继、模拟的助手回复和正式 Mac 包内的连接器，验证有 63 个已有交付文件的独立对话。手机先后点两份 PDF，电脑分别允许和拒绝，结果互相独立。另验证 Word 正文和表格、Excel 工作表切换、PowerPoint 翻页。手机保存的四份文件与原件一致。用独立测试应用验证 PPTX 只读打开。
- Node.js 448 项，Android 单元测试 44 项，设备回归 216 项，另有 12 项账号、换绑和服务切换测试通过。GitHub 的 Linux 和 Windows 检查通过，包括真实磁盘文件路径和逐份授权。
- Mac 新旧版应用均已在隔离状态下启动，旧版可下载与 GitHub 相同的更新包。Mac 签名校验通过，未经 Apple 公证。Windows 安装包内容和压缩包校验通过，EXE 未做 Authenticode 签名。Windows 桌面实际连接、用户原始文档及第三方办公软件实机未验证。

![旧版完成校验、系统确认更新、新版检测结果](../design/review/0.9.35/update.png)

## 发布与校验

应用内更新服务保留了上一版清单和发布记录。切换前逐个下载三端安装包，切换后核对证书指纹、清单签名和版本。中继与更新服务均未重启，无数据库变更。旧版更新模块按三个平台实际下载的文件与 GitHub 附件一致。

### 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.35/SHA256SUMS.txt)

| 安装包 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.35.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.35/Codex-Pocket-0.9.35.apk) | `63814b63fa434d8079970ff02a292707b8131e6f88bc909047dccc4b5512df98` |
| [Codex-Pocket-Connector-0.9.35-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.35/Codex-Pocket-Connector-0.9.35-macOS.zip) | `bf43b1d8c4ee9f51681d33b80067be85968473091de338a1e5b6a4c555dec55b` |
| [Codex-Pocket-Connector-0.9.35-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.35/Codex-Pocket-Connector-0.9.35-Windows.exe) | `4065fb417d4e9a47a60122b065d772173f516b26745165a8c752ebf876318c1d` |
| [Codex-Pocket-Connector-0.9.35-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.35/Codex-Pocket-Connector-0.9.35-Windows.zip) | `63c92709ff0f338b05e10a67e8ba8b409e5646710f7b1a58b0392960c9ce93aa` |
