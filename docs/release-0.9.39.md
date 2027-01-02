# Codex Pocket 0.9.39

构建号 104。[下载正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.39) · [查看源码](https://github.com/a110q/Codex-Pocket-Connector/tree/v0.9.39) · [使用手册](USER_GUIDE.md)

**手机和电脑连接器请一起更新。** 两端分别点「检测更新」。电脑下载后，退出旧版 Pocket 连接器，再打开新版。安卓点「下载安卓更新」，待校验通过后点「安装更新」，在系统弹窗中选「更新」。请勿先卸载或清除数据。

| 旧版发现更新 | 下载并校验 | 系统确认 | 升级后再次检测 |
| --- | --- | --- | --- |
| ![发现 0.9.39](../design/review/0.9.39/available.png) | ![校验通过](../design/review/0.9.39/download.png) | ![选择更新](../design/review/0.9.39/confirm.png) | ![已是最新版本](../design/review/0.9.39/current.png) |

## 在原对话同步设置

先在电脑端确认「跨端同步已连接」。打开手机的「模型与权限」即可查看当前对话的模型、推理强度和远程访问权限。在电脑上只改权限，手机也会刷新。手机保存后会从电脑读回结果。如果两边都改了同一项，先核对，再选择使用哪边的设置。[查看操作说明](USER_GUIDE.md#模型推理和权限)

如果电脑没有提供完整的权限信息，手机会显示「权限待核对」。共享控制是否可用、模型能否在任务运行中切换，取决于电脑上的 Codex。权限通常从下一条消息生效。

## 查看上下文和中断状态

- 在聊天右上角「⋯」里开启「显示上下文占用」。点百分比查看已用 Token 和总容量。这个数字与账号剩余额度无关。选项默认关闭，重启后保留选择。
- 对话列表和聊天页会标出中断、可能中断、已停止或已取消。遇到「可能中断」先点「刷新状态」。如果电脑对退出和手动停止给出同样的记录，手机显示「已停止」。不会自动重发任务。[查看继续任务的条件](USER_GUIDE.md#退出-codex-后找回未完成的任务)
- 手机已连接时，电脑端自动收起二维码。经常离开电脑使用手机时，建议在 Mac 连接器的「离开电脑前准备」中手动开启「允许已配对手机自动启动」。这项设置默认关闭。[查看作用和限制](USER_GUIDE.md#离开电脑前准备)

## 验证范围

- 中文 Android 14 模拟器通过线上更新从 0.9.38.3 覆盖升级。安装后读取到构建号 104，APK 的 SHA-256 与 GitHub 下载件一致。测试未使用真实登录账号。
- Mac 旧版连接器已从线上下载新版，新版启动后检测显示已是最新版本。应用内更新的三个文件与 GitHub 对应附件逐字节一致。Mac 使用本机临时签名，未经 Apple 公证。Windows 已核对 EXE 和 ZIP 里的文件，未做 Authenticode 签名，实机连接待验证。
- 已用签名 APK、Mac 连接器、官方 Codex 命令行和模拟模型验证同一条隔离对话的双向同步、权限单独变动、上下文占用与重启保留。没有操作用户真实对话或实体手机。
- 发布源码通过 551 项 Node 测试。Android 单元测试 46 项、中文模拟器回归测试 58 项均通过。此次更新了签名清单和安装文件，保留原有中继和数据库。

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.39/SHA256SUMS.txt)

| 文件 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.39.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.39/Codex-Pocket-0.9.39.apk) | `c706dce4bb4ed98cf951443c41d0025164e77f81aca77e8007d1dfb7b5d58593` |
| [Codex-Pocket-Connector-0.9.39-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.39/Codex-Pocket-Connector-0.9.39-macOS.zip) | `b96c95367833edcd4e0efd5b079dc6a7838509dac7a75453dcb3e62f1feeaba4` |
| [Codex-Pocket-Connector-0.9.39-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.39/Codex-Pocket-Connector-0.9.39-Windows.exe) | `74e2ec9b7c3936193c85420466731a9bcf82151d6e242cab94abea164044026e` |
| [Codex-Pocket-Connector-0.9.39-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.39/Codex-Pocket-Connector-0.9.39-Windows.zip) | `24c82b989fd515865bf866dd3db1527d9694dc146d7b5d7c6ee8c2ca203596f8` |
