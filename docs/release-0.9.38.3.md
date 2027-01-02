# Codex Pocket 0.9.38.3

构建号 103。[下载正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.38.3) · [查看源码](https://github.com/a110q/Codex-Pocket-Connector/tree/v0.9.38.3) · [使用手册](USER_GUIDE.md)

**手机和电脑连接器请一起更新。** 两端分别点「检测更新」。电脑下载后，退出旧版 Pocket 连接器，再打开新版。安卓点「下载安卓更新」，待校验通过后点「安装更新」，在系统弹窗中选「更新」。请勿先卸载或清除数据。

| 旧版发现更新 | 下载并校验 | 系统确认 | 升级后再次检测 |
| --- | --- | --- | --- |
| ![发现 0.9.38.3](../design/review/0.9.38.3/available.png) | ![校验通过](../design/review/0.9.38.3/download.png) | ![选择更新](../design/review/0.9.38.3/confirm.png) | ![已是最新版本](../design/review/0.9.38.3/current.png) |

## 出门前在 Mac 上做什么

在「连接 Codex」或「配对手机」展开[离开电脑前准备](USER_GUIDE.md#离开电脑前准备)。点「检查文件夹权限」，按 macOS 提示分别允许桌面、文稿、下载。其他目录可单独选择检查。换装、撤销权限或增加位置后，系统可能再次询问。手机访问仍受配对、对话和文件权限限制。

确认「跨端同步已连接」。需要时可勾选允许已配对手机在发送或调整设置时启动桌面应用并开启同步。此项默认关闭，仅在应用已退出时生效。保持电脑唤醒、联网并运行连接器。

## 在手机上继续原对话

- 电脑独占原对话时，消息可能显示「等待电脑接收」。任务运行时，等待下一轮处理的消息会显示「已排队」。请先确认原对话的接收状态，避免重复发送。
- 调整设置受限时，面板保留选择。恢复共享后点「重试原对话」。支持的模型和推理强度可在本轮下一步切换。工具审核要求不兼容时，面板会提示从下一条消息生效。权限从下一条消息生效。
- 有对应记录的手机上传图片可以在排队时、发送后、重新进入原对话时打开。缺少关联记录的历史图片可能仍需在电脑上查看。跨目录预览支持当前对话中明确交付的 PNG、JPEG、GIF 和 WebP。

## 验证范围

- 中文 Android 14 模拟器通过线上更新从 0.9.38.2 覆盖升级。安装后读取到构建号 103，APK 的 SHA-256 与 GitHub 下载件一致。测试未使用真实登录账号。
- Mac 旧版连接器已从线上下载新版，新版启动后检测显示已是最新版本。应用内更新的三个文件与 GitHub 对应附件逐字节一致。Mac 使用本机临时签名，未经 Apple 公证。Windows 已核对 EXE 和 ZIP 里的文件，未做 Authenticode 签名，实机连接待验证。
- 在本地加密连接中，中文 Android 模拟器重复打开同一张约 4.34 MB 的 PNG。各测三轮，项目内首次与再次显示的中位耗时分别为 1,121 和 242 毫秒，跨目录分别为 1,165 和 257 毫秒。再次打开仍需校验权限和文件版本，三轮均未重传原图。以上是同版本、同一对话内的测量，公网耗时随网络和设备变化。
- 发布源码通过 539 项 Node 测试，Android 相关测试通过 74 项。此次更新了签名清单和安装文件，保留原有中继和数据库。

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/SHA256SUMS.txt)

| 文件 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.38.3.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-0.9.38.3.apk) | `265092c057fcfb34a6505bb00af45513d8519a94c215e26d56d3f4da433460c6` |
| [Codex-Pocket-Connector-0.9.38.3-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-Connector-0.9.38.3-macOS.zip) | `1d5d50be0f6ccc8935e844bf890617189d9745dffaa66edd3b56c64f20a35ccb` |
| [Codex-Pocket-Connector-0.9.38.3-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-Connector-0.9.38.3-Windows.exe) | `de59e9da01e695982fa40ddb0084d8968551b12f8cb9d71e35baa883317af84d` |
| [Codex-Pocket-Connector-0.9.38.3-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-Connector-0.9.38.3-Windows.zip) | `6718a181f03811d5c654f23c0ffef1496268589c1def612c73971ac7da5874cf` |
