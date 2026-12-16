# Codex Pocket 0.9.26（84）发布记录

本版将液态玻璃界面用于 Android 和电脑连接器，调整导航、工作空间筛选、聊天输入和深浅色主题。连接协议、消息发送逻辑和权限范围沿用上一版。建议手机和电脑连接器分别在“关于与更新”中检查更新。

## 发布与下载验证

以下时间取自 GitHub 和更新服务发布记录，按北京时间显示。

- 2026-12-16 21:11，[GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.26) 标为 Latest。标签指向 `63d978f0540695ec973754c9bbe367931f5f560b`。Android APK、macOS ZIP、Windows EXE、Windows ZIP 和 `SHA256SUMS.txt` 的名称、大小及 SHA-256 均与本地一致。
- 旧版 0.9.25.6 仍生效时，备份原清单及发布记录，从公网完整下载并核对三个更新包。21:20 切换稳定版清单。线上清单与本地文件逐字节一致，服务器证书、固定指纹与 Ed25519 签名验证通过。清单 SHA-256：`861dcd8d1d629598c3778ad11e2f621bf0e794a06e8f7ebcc0f85e732a4098c1`。
- 使用更新程序分别传入 Android、macOS、Windows 平台和 0.9.25.6（83）的版本参数，均检测到 0.9.26 并完整下载对应安装包，摘要与 GitHub 附件一致。以 0.9.26（84）检查，三个平台均显示已是最新版本。
- 中继和更新服务均健康，容器、启动时间和重启计数未变。未迁移数据库。保留了上一版安装包；恢复旧清单不会自动降级已安装的应用。

## 验证范围

[主分支检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/49803829221)和[标签检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/49804565362)均通过。中文 Android 14 模拟器完成了正式包原位升级；Mac 实机验证了启动和页面切换。macOS 包使用本地签名，未经 Apple 公证。Windows 包未签名，尚未在 Windows 实机运行。公网下载测试不代表实体手机和电脑已完成真实账号配对、聊天验收。详见[界面验收](verification-0.9.26.md)。
