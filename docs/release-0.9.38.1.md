# Codex Pocket 0.9.38.1

2026 年 12 月 31 日发布，构建号 101。[下载正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.38.1) · [查看源码](https://github.com/a110q/Codex-Pocket-Connector/tree/v0.9.38.1) · [使用手册](USER_GUIDE.md)

**请在手机和电脑连接器上分别点「检测更新」。** 安卓安装时在系统弹窗点「更新」，保留原应用和数据。电脑端先下载新版，退出旧版 Pocket 连接器后再打开新版。本次无需更改中继或数据库。

![从旧版发现更新、下载校验、系统确认到新版检查的四步实测](../design/review/0.9.38.1/update.png)

## 在原对话继续工作

修复部分 Mac 已经打开 Codex，手机却因连接器未能识别桌面应用而无法发送的问题。电脑独占原对话时，手机可以沿用原设置尝试排队发送。需要原对话允许输入并支持排队。看到「已排队」后请等电脑处理，避免重复发送。

原对话可实时控制时，保存模型、推理强度和权限后会向电脑重新核对。新设置应用到后续消息。停止任务时会核对正在运行的那一轮，避免误停新任务。若需要开启共享控制，可在 Mac 下次启动桌面应用前，在连接器的「连接 Codex」或「配对手机」点「开启跨端同步」，核对是否显示「跨端同步已连接」。

## 电脑暂时无法修改设置时

可选「重试原对话」，也可关闭设置面板按原设置发送。0.9.38.1 的「带上下文继续」在确认三项设置后会创建一条新对话，无法控制原任务。未主动选择权限时默认只读，原任务和草稿留在原处，不自动发送。

![手机遇到电脑独占对话时，重试、确认与保留历史的续聊操作](../design/review/0.9.38.1/continue.png)

## 验证范围

- [GitHub 项目和 Windows 检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52900559886)通过。电脑端 499 项测试、Android 单元测试 46 项和中文模拟器界面测试 22 项通过。
- 中文 Android 14 模拟器通过线上「检测更新」从 0.9.38 升至 0.9.38.1，首次安装时间保持不变。已安装 APK 与 GitHub 文件逐字节一致，再次检测显示已是最新版。另用隔离环境验证了升级后配对和草稿保留。
- Mac 旧版连接器从线上下载新版，新版再次检测显示已是最新。三个平台的更新文件与 GitHub 附件一致。Mac 使用本机签名，未经 Apple 公证。Windows 已核对 EXE 与 ZIP 的内容，未做 Authenticode 签名，实机连接待验证。
- 在独立的 Codex 本地服务中验证了原对话发送、设置回读、停止、继续和命令审批。测试对话使用本机固定回复。详见[隔离测试记录](research/2026-12-31-mac-desktop-control.md)。

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.1/SHA256SUMS.txt)

| 文件 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.38.1.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.1/Codex-Pocket-0.9.38.1.apk) | `668969e2c61c592d9e2a7517c3b7cff4e1076a186c7e9eedd731d9b7f0f43f21` |
| [Codex-Pocket-Connector-0.9.38.1-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.1/Codex-Pocket-Connector-0.9.38.1-macOS.zip) | `a7a56feaa33d263eec25a32ba85cac6eccd796613f2c5173761fa9874640f833` |
| [Codex-Pocket-Connector-0.9.38.1-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.1/Codex-Pocket-Connector-0.9.38.1-Windows.exe) | `019a38e5ce3a60ef18191665642bd923ae78b1d4ce9b46be5001fefb68d04ed7` |
| [Codex-Pocket-Connector-0.9.38.1-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.1/Codex-Pocket-Connector-0.9.38.1-Windows.zip) | `e43a78b5cdc882a67d8ff02ed38dba27ae2db79eee949ceb9d799e388f0cc349` |
