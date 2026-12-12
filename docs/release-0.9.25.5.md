# 0.9.25.5 发布记录

2026 年 12 月 12 日（北京时间），Android、macOS、Windows 发布 **0.9.25.5（构建号 82）**。手机和电脑连接器都请在「关于与更新」中检查更新。0.9.25.4 仅供本地测试，上一正式版是 0.9.25.3。

Mac 上的 Codex 可以保持运行。手机留在原聊天页，即使显示「历史记录」，也可以直接发送。电脑已有任务时，支持排队的桌面会先完成原任务，再处理手机消息。看到「已排队 · 等待电脑处理」后无需重发。排队不能实时停止原任务。旧版桌面可能不支持排队，Windows 仍使用原有共享连接。详见[发送与确认步骤](USER_GUIDE.md#电脑在线但原对话无法发送)。

[GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.25.5) 发布时标为 Latest，标签指向 `f693440f0659958fdbe49a99994d873cb79e7bc7`。Android APK、macOS ZIP、Windows EXE、Windows ZIP 和 `SHA256SUMS.txt` 的文件名、字节数及 SHA-256 均与本地一致。

## 线上更新

备份旧版清单和发布记录后，保持 0.9.25.3 生效，从公网逐一下载并核对三个新版安装包，再切换稳定版清单。回读的清单与本地文件逐字节一致，证书和 Ed25519 签名校验通过。清单 SHA-256 为 `47cd33bf1abc90efd3f62e3ac3f7fa722c3435284b4b2e4be9d2a18dfdf866ed`。

以 0.9.25.3（80）的版本参数运行更新程序，三个平台均发现新版，实际下载的 Android APK、macOS ZIP、Windows EXE 与 GitHub 附件校验值一致。以 0.9.25.5（82）检查，三个平台均显示已是最新版本。

更新服务与中继均健康，容器及启动时间未变，没有数据库迁移。服务器保留旧版安装包，旧清单和发布记录备份在 `backups/release-0.9.25.5-20261212/`。回退清单不会自动降级已安装的应用。

## 验证范围

- 公开源码 Node 测试 353 项、Android JVM 测试 33 项通过。GitHub [主分支检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/48957943349)和[标签检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/48958219015)通过。
- 中文 Android 14 模拟器 8 项测试通过。正式 APK 和 Mac 包内服务在隔离的 Codex 0.177.1、固定回复服务上联测，原进程和对话保持不变，手机只需发送一次，同页收到回复。未在用户的真实手机和对话上测试。详见[免重启发送验收](verification-0.9.25.5.md)。
- Mac 双架构本地签名通过，未做 Apple 公证。Android 签名与上一版一致。Windows 核对 940 个文件，未签名，尚未做 Windows 实机连接验收。
