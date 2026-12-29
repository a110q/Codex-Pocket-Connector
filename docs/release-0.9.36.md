# Codex Pocket 0.9.36

**构建号 96** · [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.36) · [对应源码](https://github.com/a110q/Codex-Pocket-Connector/commit/27ab490c3bec8c1707c043f0d28ba2a742ddc291) · [自动检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52485618460)

北京时间 2026 年 12 月 29 日发布。上一版为 [0.9.35](release-0.9.35.md)。请同时升级 Android 应用和电脑连接器，保留原有配对。

## 从手机打开 Codex 交付的文档

点回复里的文档链接即可打开。文件在其他本机目录时，不再需要回电脑逐份确认。电脑需保持在线并运行连接器。首次配对和命令审批按原规则处理。

![点开 PDF 并保存原件](../design/review/0.9.36/direct.png)

点「保存到手机」可在「下载 / CodexPocket」中找到原件。要看完整排版，点「保存并选择应用」。[Word、Excel 和 PowerPoint 预览](../design/review/0.9.36/office.png) · [文件类型和限制](USER_GUIDE.md#在手机上打开交付文件)

连接器重新核对当前对话中助手明确交付的链接，只允许读取对应文档的当前版本。重连或原件变化后，请重新点击链接。内置预览上限 50 MB，保存原件最多 100 MB。上传限额由管理员独立设置。

## 验收记录

- 中文 Android 14 模拟器上，旧版手机仍显示电脑确认提示。保留配对升级后，在同一条含 63 份交付文件的独立对话中直接打开两份 PDF。再打开 DOCX、XLSX、PPTX，5 份文件保存后回读与原件逐字节一致。使用本地隔离中继、测试对话和 Mac 正式包内的连接器。
- 另一台模拟器从正式更新服务下载并用系统安装器完成升级，首次安装时间不变，已安装 APK 与 GitHub 附件完全相同。再次检查已是最新版本。
- Node.js 452 项、Android 单元测试 44 项、设备回归 220 项、账号与换绑等 12 项通过。GitHub 的 Linux 与 Windows 自动检查通过。
- Mac 新旧版均在隔离环境启动，旧版可下载更新。Mac 签名通过，未经 Apple 公证。Windows 包清单及压缩包校验通过，EXE 未做 Authenticode 签名。Windows 桌面实际连接、实体手机和用户原件尚未验收。

![旧版下载通过校验、系统更新和新版检测](../design/review/0.9.36/update.png)

## 发布与校验

已保留上一版发布清单。切换前逐一下载三端安装包，切换后核对服务证书指纹、更新清单签名和版本。旧版更新模块下载的三个平台文件均与 GitHub 一致。公网中继与更新服务未重启，数据库无变更。

### 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36/SHA256SUMS.txt)

| 安装包 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.36.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36/Codex-Pocket-0.9.36.apk) | `17c5bda8acaff4d71ce2f551d003415fa035b5c32cfbbd540fbc79f3f26b9fae` |
| [Codex-Pocket-Connector-0.9.36-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36/Codex-Pocket-Connector-0.9.36-macOS.zip) | `a1b932b0cd5f61a6106efd5e90a2bdab01e35a9573bc349d68b302a47ec6fec2` |
| [Codex-Pocket-Connector-0.9.36-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36/Codex-Pocket-Connector-0.9.36-Windows.exe) | `aad9540383c62fb2f2df5e8520be6a7fc0141d4204b97e575d9d67fda7db6042` |
| [Codex-Pocket-Connector-0.9.36-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.36/Codex-Pocket-Connector-0.9.36-Windows.zip) | `4ea3f5d835cdaa1071def94e78c714442ebd9a4c3a7ba2ff9fa9358926e01c1f` |
