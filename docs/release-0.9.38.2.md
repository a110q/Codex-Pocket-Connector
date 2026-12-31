# Codex Pocket 0.9.38.2

2027 年 1 月 1 日发布，构建号 102。[下载正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.38.2) · [查看源码](https://github.com/a110q/Codex-Pocket-Connector/tree/v0.9.38.2) · [使用手册](USER_GUIDE.md)

**手机和电脑连接器都要更新。** 两端分别点「检测更新」。电脑下载完成后，退出旧版 Pocket 连接器，再打开新版。升级连接器可以保持 Codex 运行。

安卓请点「下载安卓更新」，通过校验后点「安装更新」，在系统弹窗中选「更新」。请勿先卸载或清除应用数据。安装后再次点「检测更新」，确认当前版本和最新版本都是 0.9.38.2。

| 发现新版 | 下载校验通过 | 系统确认更新 | 升级后再次检测 |
| --- | --- | --- | --- |
| ![旧版发现 0.9.38.2](../design/review/0.9.38.2/available.png) | ![下载完成，点安装更新](../design/review/0.9.38.2/download.png) | ![安卓安装器，点更新](../design/review/0.9.38.2/confirm.png) | ![当前已是最新版本](../design/review/0.9.38.2/current.png) |

## 在原对话修改设置、停止和审批

手机切换设置时保留原对话和草稿。Mac 用户若需开启共享控制，可在下一次启动 Codex 前，在连接器的「连接 Codex」或「配对手机」中点「开启跨端同步」。看到「跨端同步已连接」后，在手机打开原对话。

电脑支持运行中切换时，模型和推理强度可以从本轮下一步生效。权限从下一条消息生效，当前命令仍需单独审批。输入框已有草稿或附件时也能停止任务。

电脑独占对话时，手机会提示设置未更改。可按原设置尝试排队发送，等共享连接恢复后点「重试原对话」。能否排队取决于电脑上的 Codex。排队不能代替停止、审批或实时切换。[查看原对话控制与归档测试](research/2026-12-31-original-thread-control.md)

## 归档和恢复

在聊天页点「… → 归档对话」，也可以在工作空间长按对话。任务运行或等待审批时，归档会等待任务结束。请先处理待审批事项。要找回记录，在工作空间点「… → 已归档」，打开对话后点「恢复对话」。旧版创建的「续聊」可单独归档和恢复。

## 连接恢复与网页预览

连接器分批处理长对话，给心跳和手机操作留出处理时间。手机连续收不到心跳回复时，会在原连接上再次确认。重连期间保留草稿，发送结果不确定时请先核对原对话和排队列表，避免重复发送。

在中文 Android 14 模拟器与 Mac 的隔离测试里，暂停电脑接收 48.81 秒后恢复，约 1.10 秒后电脑处理完原对话的历史读取。这个时间从解除暂停开始算，不含手机绘制。恢复后手动发送一次，电脑收到一条消息。

手机和电脑都更新后，打开电脑上的普通 HTTP 网页可减少网络往返。模拟往返延迟 130 毫秒，使用约 4.1 MB、包含 30 个模块的测试页，改前和改后各测五次，加载中位耗时从 3.59 秒降至 1.45 秒。实际公网速度随网络和页面变化。[查看测试方法和结果](research/2026-12-31-connection-preview.md)

## 发布验证

- [GitHub 项目和 Windows 检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/53002008233)通过。连接器 519 项、Android 单元测试 46 项、中文模拟器综合测试 94 项和隔离 Codex 服务测试 8 组均通过。
- 中文 Android 14 模拟器通过线上更新从 0.9.38.1 升至 0.9.38.2，首次安装时间保持不变。已安装 APK 与 GitHub 下载文件逐字节一致。此次升级未使用真实登录账号。
- Mac 旧版连接器从线上下载新版，新版启动后检测显示已是最新。三端更新文件与 GitHub 附件一致。Mac 使用本机临时签名，未经 Apple 公证。Windows 已核对 EXE 和 ZIP 内容，未做 Authenticode 签名，实机连接待验证。
- 本次更新了应用内发布清单和安装文件，无需更换中继或迁移数据库。

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.2/SHA256SUMS.txt)

| 文件 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.38.2.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.2/Codex-Pocket-0.9.38.2.apk) | `ab72a9779ae1f1f1585adc37d83448109ecafd062f4f6c9389d75ab212874869` |
| [Codex-Pocket-Connector-0.9.38.2-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.2/Codex-Pocket-Connector-0.9.38.2-macOS.zip) | `0f8ed543dee05dab460e85f269dd1852794df8802e6e048ab57e2075d36d794c` |
| [Codex-Pocket-Connector-0.9.38.2-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.2/Codex-Pocket-Connector-0.9.38.2-Windows.exe) | `2f6b6cea5c4a00d115891aa70c7d3d42d178d4dde92210d505ae0e8d859a00c1` |
| [Codex-Pocket-Connector-0.9.38.2-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.2/Codex-Pocket-Connector-0.9.38.2-Windows.zip) | `b9d68fc1862723f597ee61ba95772915867814695d5aa2c52fb1c99c7a11a2b5` |
