# Codex Pocket 0.9.33

**构建号 93** · [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.33) · [对应源码](https://github.com/a110q/Codex-Pocket-Connector/commit/22c83780d4c43691e872bbe0c5d982c7b891068e) · [自动检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52139118440)

北京时间 2026-12-28 00:55 发布 GitHub 正式版，2026-12-28 01:00 切换应用内稳定更新。上一个线上版本为 [0.9.31](release-0.9.31.md)。建议手机和电脑连接器同时升级，已有配对可保留。

## 在手机上使用

- **找对话**　工作空间按项目列出对话。点「待我处理」找审批和问题，点「刚完成」找最近 24 小时的结果。
- **看进度**　聊天页展示执行时间线。点步骤可查看详细内容，电脑提供时会显示耗时和文件增删行数。
- **处理审批**　核对电脑、工作目录和命令。完整可见的短命令可以直接决定，长命令、多行命令等需点「查看并审批」。若详情超出一屏，滑到末尾才能允许一次，随时可拒绝。系统权限弹窗或普通终端的交互仍需回电脑处理。
- **管理账号**　设置页按用途分组。管理员打开「用户中心」可查看全部账号，打开「管理中心」可直接处理待审批申请。

[界面实测](../design-qa.md) · [终端操作说明](USER_GUIDE.md#在手机上处理电脑的终端命令) · [设置和后台](../design/review/0.9.33/settings.png)

## 发布和验证

先备份旧版清单和发布记录。三端安装包均通过公网下载校验后再切换稳定清单。切换前后核对了数字签名、文件大小和 SHA-256 校验值。中继和更新服务均保持运行，未迁移数据库。

![旧版下载校验通过与新版检测结果](../design/review/0.9.33/update.png)

| 验证对象 | 结果 |
| --- | --- |
| Android 正式包 | 中文 Android 14 模拟器从 0.9.31 自动发现新版并下载，显示校验通过。系统要求授权安装来源，保留原权限设置。使用从 GitHub 下载的同一 APK 经 ADB 覆盖升级，首次安装时间不变，重开显示已是最新。另一次配对升级验证原电脑仍在。 |
| 手机审批 | 测试对端模拟提前到达的 Windows 共享桌面审批。未读完时无法允许，读完允许一次，另一条直接拒绝。每条只收到对应决定一次，重开对话回读通过。未在用户原始终端上验证。 |
| Mac | 从 GitHub 下载 ZIP，解压后与本地应用逐文件一致。通用版通过签名校验。旧版连接器实际启动后发现并下载新版，新版实际启动后报告已是最新。未经 Apple 公证。 |
| Windows | EXE 内嵌文件和 ZIP 清单校验通过。GitHub Windows 启动目录检查通过。EXE 未做 Authenticode 签名，Windows 实机启动与连接待验证。 |
| 自动检查 | 416 项 Node 测试、38 项 Android 单元测试、390 dp 上 192 项 Android 测试通过。另有 320 dp、360 dp 和独立终端审批联动检查。Android 静态检查为 0 错误、37 条警告。 |

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.33/SHA256SUMS.txt)。下列文件均从正式发布页重新下载过。应用内更新分发 APK、Mac ZIP 和 Windows EXE，三者均与 GitHub 对应文件逐字节一致。

| 文件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| [Android APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.33/Codex-Pocket-0.9.33.apk) | 5,123,974 | `126da187853cb74535e775eea25202c4d6615a01cdf7a8048006805d8d7f0f3b` |
| [Mac ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.33/Codex-Pocket-Connector-0.9.33-macOS.zip) | 5,306,369 | `3d0dc451fc7d95dd2d4c009b685a74be79f230f818c06697f59a59c45abffbc3` |
| [Windows EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.33/Codex-Pocket-Connector-0.9.33-Windows.exe) | 2,941,440 | `d82d8c9c169ca853d119b1932bdb92a8b49f76d09bf4a7147210d3281e8183fe` |
| [Windows 免安装 ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.33/Codex-Pocket-Connector-0.9.33-Windows.zip) | 2,988,670 | `7b0827e2586d0c34cad55be77bbb8c4096eaa7f38cfacb357685c506d28e8472` |
