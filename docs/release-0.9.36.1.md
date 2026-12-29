# Codex Pocket 0.9.36.1

**构建号 97** · [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.36.1) · [对应源码](https://github.com/a110q/Codex-Pocket-Connector/commit/d1398b69da9bba722c20224614285f00c979e247)

北京时间 2026 年 12 月 29 日发布。上一版为 [0.9.36](release-0.9.36.md)。手机和电脑连接器需要分别升级。退出旧连接器后打开新版即可，Codex 可以保持运行。

## 在手机上调整设置

消息等待确认时，模型和推理强度仍可调整，权限和重复发送暂时停用。保存失败会保留选择并显示原因。断线后手机按原编号查询结果，切换对话或电脑时分别核对。

![保存失败后改选并回读](../design/review/0.9.36.1/settings.png)

## 发送失败后如何处理

修正部分 Mac 跨端同步状态和 Windows 分层安装路径被误判为桌面未运行的问题。连接器仍需核实对应的安装及对话。

- **上次未发送** 表示电脑明确拒绝了这次请求。点「刷新对话」，检查草稿，再点发送。刷新不会自动发送。如果仍未恢复，请核对连接器选择的安装位置和桌面应用的运行状态。
- **送达待核对** 表示暂时无法确定电脑是否已经收到。请先查看原对话和排队记录，以免重复发送。

![明确拒绝后保留草稿，刷新并手动发送](../design/review/0.9.36.1/send.png)

## 验收记录

- 中文 Android 14 模拟器以两种宽度运行正式 APK，使用隔离中继、Mac 正式包内的连接器和模拟桌面对话。设置被拒后可改选，保存后回读一致。消息首发明确失败，刷新没有重发，手动重试后只交付一次。
- 另一台模拟器从正式更新服务下载，系统安装器完成覆盖升级。首次安装时间不变，已安装 APK 与本地交付包及 GitHub 附件逐字节一致。再次检测已是最新版。
- Node.js 465 项、Android 单元测试 44 项、设备回归 228 项、账号与连接测试 12 项通过。GitHub 的 Linux 与 Windows 自动检查通过。
- Mac 新旧连接器分别在隔离环境启动，旧版实际下载更新并核对内容。Mac 签名通过，未经 Apple 公证。Windows EXE 和 ZIP 内容已核对，EXE 未做 Authenticode 签名。Windows 实机连接、实体手机与用户原对话尚未验证。

![旧版下载校验、系统确认更新、新版回读](../design/review/0.9.36.1/update.png)

## 发布与校验

已核对旧版与新版清单、签名、安装包大小和 SHA-256 校验值。GitHub 五个附件均经下载回读，应用内三端更新包与对应附件一致。更新服务保留前一版清单。未重启公网中继，未进行数据库迁移。

### 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.1/SHA256SUMS.txt)

| 安装包 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.36.1.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.1/Codex-Pocket-0.9.36.1.apk) | `82052c5a462d1c66b8d7657de65d406ba928cd9b24e708c252911c6d5e817626` |
| [Codex-Pocket-Connector-0.9.36.1-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.1/Codex-Pocket-Connector-0.9.36.1-macOS.zip) | `0e09c0cfc8a590da49d43114d69eaf5f646c4f6284deaae727ad1beb6d1c613a` |
| [Codex-Pocket-Connector-0.9.36.1-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.1/Codex-Pocket-Connector-0.9.36.1-Windows.exe) | `8a2c003b08f9f373e4f31bfe7f918046579434956de14f09ee58fd791a5f1d69` |
| [Codex-Pocket-Connector-0.9.36.1-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36.1/Codex-Pocket-Connector-0.9.36.1-Windows.zip) | `8b73833d4c4fb5e6b0b44700dc921dea2df697a71a996938fd96281da18d8db4` |
