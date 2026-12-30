# Codex Pocket 0.9.36.2

**构建号 98** · [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.36.2) · [对应源码](https://github.com/a110q/Codex-Pocket-Connector/commit/194b27b2978043de330716b143fa03bf67dfca9d) · [上一个版本](release-0.9.36.1.md)

北京时间 2026 年 12 月 30 日发布。建议在电脑连接器和 Android 应用上分别点「检测更新」。电脑退出旧版 Pocket 后打开新版，Codex 可以保持运行，已有配对可以继续使用。

## 微软商店更新 Codex 后

商店更新可能改变 Codex 的安装目录。旧连接器继续使用原路径时，手机可能显示电脑在线，原对话却发不出消息。

新版连接器会检查当前 Windows 用户的商店记录。只有应用和发布者唯一匹配、新程序能启动并成功建立连接，才会保存新位置。连接器也会检查旧目录仍在的情况，等正在进行的发送和审批结束再切换。普通安装保留手动选择的路径。

| 手机上看到的情况 | 建议操作 |
| --- | --- |
| 电脑在线，Codex 正在重连 | 保留草稿并等待。恢复后手机会刷新原对话，核对上次发送结果。 |
| 上次未发送 | 点「刷新对话」，核对原对话和排队消息。确认没有送达后再手动发送一次。 |
| 送达待核对 | 点「查看」核对原消息，暂时不要重发。 |
| 一直找不到更新后的 Codex | 如果有多个副本或安装来源改变，请在电脑的「连接 Codex」中展开「更改 Codex 安装位置」，选中当前安装目录后点「保存并重新连接」。 |

## 验收记录

- [Linux 和 Windows 自动检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52677771031)均通过。Windows 使用真实 PowerShell 和模拟商店注册信息，覆盖旧目录消失或保留、跨盘更新、多个候选、发布者变化、初始化失败和重启后回读。客户电脑的商店自动更新和原对话尚未实机复测。
- 本地 Node.js 测试 485 项、Android 单元测试 46 项、模拟器回归 231 项以及账号与连接测试 12 项通过。
- 中文 Android 14 模拟器用正式 APK、隔离中继、Mac 正式包中的连接器和模拟桌面对话验证了发送流程。首次发送被拒，草稿保留，刷新未重发。手动重试后原对话只收到一条消息。
- 另一台模拟器用 0.9.36.1 从正式更新服务下载，经系统安装器覆盖升级。首次安装时间不变，读回的 APK 与 GitHub 附件及本地交付包一致。再次检测显示已是最新版。实体手机尚未验证。

![旧版下载并校验、系统确认更新、新版检测结果](../design/review/0.9.36.2/update.png)

## 发布与校验

- GitHub 五个附件已下载校验。上一版更新模块按三个平台实际下载，安装包与对应 GitHub 附件逐字节一致。签名清单已切换，中继和更新服务未重启，数据库未变更。
- Mac 两版正式应用已分别启动，旧版实际下载新版，新版检测为当前版本。系统短版本号为 0.9.36，完整版本以连接器内的 0.9.36.2 和构建号 98 为准。双架构签名通过，未经 Apple 公证。
- Windows EXE 和 ZIP 中的文件已核对。EXE 未做 Authenticode 代码签名，Windows 成品在客户电脑上的启动和连接仍待实机验证。

### 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.2/SHA256SUMS.txt)

| 安装包 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.36.2.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.2/Codex-Pocket-0.9.36.2.apk) | `82e136b92b8fe1d84a8ca4e65255f0b7d7b62d441f6f1464c959c2e7f1572c7e` |
| [Codex-Pocket-Connector-0.9.36.2-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.2/Codex-Pocket-Connector-0.9.36.2-macOS.zip) | `ec43c9e9b6b8a9679e9ca5d2dafc28f3043d0772003a1ee5e3a40ab5328a07d5` |
| [Codex-Pocket-Connector-0.9.36.2-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.2/Codex-Pocket-Connector-0.9.36.2-Windows.exe) | `ec7a5c2fcbdd047f6273a0f2978724b8e01fac1022219b0d2c0f98af24ef8be6` |
| [Codex-Pocket-Connector-0.9.36.2-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.2/Codex-Pocket-Connector-0.9.36.2-Windows.zip) | `4501924d092796c9d8da42b7b629754bad0e642828f7d48622370c0bfb3505fe` |
