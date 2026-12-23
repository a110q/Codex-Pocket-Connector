# Codex Pocket 0.9.31（91）发布记录

## 恢复手机绑定

清除应用数据、重装或换手机后，在「公网连接」中输入原账号和密码。若出现绑定冲突，点「恢复手机绑定」，在原手机验证过的电脑上确认；普通账号也可以申请管理员审批。

- **有已验证的电脑**：打开新版连接器，在「账号与设备 → 刷新绑定 → 核实并处理」中确认是本人申请，输入手机显示的 6 位核对码。申请 10 分钟内有效。
- **没有可用电脑**：普通账号可申请管理员审批，申请 24 小时内有效。管理员应先通过已知联系方式核实申请人，不能仅凭机型或核对码批准，也不能审批自己的申请。请勿向他人发送密码。

审批前原绑定不变，申请可以撤回。获批后，在申请手机点「确认后登录」。旧手机授权失效，电脑列表保留；请在每台电脑上更新配对二维码，再用新手机扫码。已有账号可能需要先用原手机连接一次，才能使用电脑确认。[详细步骤](USER_GUIDE.md#清除应用数据重装或换手机后如何登录)

## 下载与更新

- [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.31) 已发布，标签 `v0.9.31` 指向 [cec7b6c](https://github.com/a110q/Codex-Pocket-Connector/commit/cec7b6c22a727d98ff9615a2dfb0c31456ddd3e4)。主分支和版本标签的自动检查均已通过。
- [Android APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.31/Codex-Pocket-0.9.31.apk) · [macOS ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.31/Codex-Pocket-Connector-0.9.31-macOS.zip) · [Windows EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.31/Codex-Pocket-Connector-0.9.31-Windows.exe) · [Windows 免安装 ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.31/Codex-Pocket-Connector-0.9.31-Windows.zip) · [校验文件](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.31/SHA256SUMS.txt)。
- 应用内稳定版已从 [0.9.30（90）](release-0.9.30.md) 升至 0.9.31（91）。请在手机和电脑连接器分别点「检测更新」。电脑只需退出旧版连接器，再打开新版，不用退出 Codex。
- 使用账号服务的自建中继需要先备份并升级至 0.9.31 或更高版本，才能提供在线换绑。

## 验证范围

公网中继升级前已备份数据库和配置，新增两张表和一个索引。重启中继后，已核对原账号、电脑和手机绑定、登录会话，健康检查通过。更新服务未重启。旧清单已备份；切换前从公网下载并校验三端安装包，切换后核对了线上清单的签名及内容。

- 换绑：在隔离测试中继和中文 Android 模拟器上验证了提交申请、错误核对码被拒、管理员批准、重新登录和旧手机失去授权。线上验证了未登录的审批请求会被拒绝，未使用真实用户账号换绑。
- 更新：用 0.9.30 的更新模块分别检测并下载三端新版，与 GitHub 附件逐字节一致。旧版更新模块首次下载 Mac 包时出现一次连接失败，复测通过，原因未确认。0.9.31 的三端更新检查均返回当前已是最新版本。
- Android：中文模拟器上的 0.9.30 正式版检测到新版，下载并校验通过。系统安装器要求授权，测试未更改权限；用 ADB 覆盖安装相同的正式 APK 后，首次安装时间不变，冷启动显示 0.9.31，手动检测已是最新版本。
- macOS：通用应用通过本地签名校验，隔离启动、鉴权及线上更新检测通过。未经 Apple 公证。
- Windows：已核对 EXE 和免安装 ZIP，GitHub 的 Windows 状态目录测试通过。EXE 未签名，尚未完成 Windows 实机启动和连接验收。

## 安装包校验值

```text
1ae05078449ca34d307f11c899cc92406b2d9ae92eed4bbdf3bc26e81d0856f5  Codex-Pocket-0.9.31.apk
18420c274ee17d0cd53b176635b1edbab4ab17672f77efc1e6b006545a377f5c  Codex-Pocket-Connector-0.9.31-macOS.zip
57fae1dee3b3e5889b2ee892f5d8850a7c727fd07c55d46f2de92a0c9c5612bb  Codex-Pocket-Connector-0.9.31-Windows.exe
9f40ae31793a7bc1407bb1721e90b74eee4497f47492fe0b7ded001095fba829  Codex-Pocket-Connector-0.9.31-Windows.zip
```
