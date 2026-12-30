# Codex Pocket 0.9.38

2026 年 12 月 31 日发布，构建号 100。[下载正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.38) · [查看源码](https://github.com/a110q/Codex-Pocket-Connector/tree/v0.9.38) · [使用手册](USER_GUIDE.md)

**手机和电脑请一起更新。** 手机从「检测更新」下载 APK，在系统弹窗点「更新」。请保留原应用和数据。电脑上退出旧版 Pocket，再打开新版，Codex 可以保持运行。使用自建中继的用户也请升级中继，以支持账号延期和旧连接消息过滤。

![从发现 0.9.38、下载校验、系统确认到更新后再次检测的四步实测](../design/review/0.9.38/update.png)

## 断线后怎么继续

在手机上切出去选附件再回来，会优先复用连接。如果发送时网络中断，手机会用原消息编号查询电脑回执。看到「电脑已接收」表示电脑收到了消息，任务结果还要等 Codex 返回。如果显示「送达待核对」，先看原对话和排队记录，避免重复发送。

当连接器无法确认桌面程序或对话可用，手机会保留草稿。检查电脑是否休眠、Codex 是否仍在运行，以及连接器是否选中了对应的安装位置。模型、推理和权限保存后会向电脑核对，暂时无法确认时会保留选择并显示原因。

## 账号和口袋猫

- 临时断网、管理页请求失败不会清除主登录。本地数据暂时读不出来时会保留原文件。登录过期时可回填上次的账号名，密码仍由用户输入或使用系统密码管理器填写。升级无法找回此前已清除的数据。
- [管理员](USER_GUIDE.md#管理员)可用已绑定的手机为普通账号延期。账号仍有效时，新增天数加到原到期日。已过期时从服务器当前时间算起。原到期日发生变化时须刷新后核对，防止重复延期。
- [口袋猫](USER_GUIDE.md#让口袋猫告诉你任务进度)会出现在对话输入框上方，可以摸摸头、喂小鱼或击个掌。键盘展开时小猫自动隐藏。

## 连接实测

使用中文 Android 14 模拟器、新旧签名包、本地加密中继和 Mac 连接器模块，模拟 Codex 后端。两个方向各增加 115 毫秒转发延迟。下表各项取中位数，计时不含模型回答时间。

| 测量区间 | 每版次数 | 0.9.37 | 0.9.38 |
| --- | ---: | ---: | ---: |
| 前台掉线到中继收到手机新连接 | 5 | 4.011 秒 | 0.661 秒 |
| 丢失首次握手到电脑收到业务请求 | 5 | 3.354 秒 | 1.108 秒 |
| 正常重启时从转发握手到首个业务请求 | 7 | 368 毫秒 | 390 毫秒 |

正常重启这组样本慢了 22 毫秒。另一次测试中，连续 10 次发送都在回执返回前断线，测试电脑共执行 10 次，查到 10 个不同的已完成消息编号。实际耗时取决于网络和电脑状态，未在用户原手机、运营商 5G 和真实 Codex 后端复测。

## 发布核对

- [项目和 Windows 自动检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52796978050)通过。本地 Node.js 测试 492 项、Android 单元测试 46 项、中文模拟器回归 293 项通过。
- 0.9.37 正式 APK 在中文模拟器通过线上「检测更新」升级到 0.9.38，首次安装时间保持不变。已安装的 APK 与 GitHub 下载文件一致，再次检测显示已是最新版。本次线上升级未使用生产账号。另用隔离环境验证了登录、配对和草稿保留。
- Mac 上实际启动两版连接器，旧版成功下载新版，新版检测显示已是最新版。Mac 包支持 Apple Silicon 和 Intel，采用本地签名，未经 Apple 公证。Windows 已核对 EXE 内嵌文件和 ZIP 清单，未做 Authenticode 签名，Windows 实机连接仍待验证。
- 公网中继已升级，核对了现有账号、设备绑定、会话和上传上限，未做数据库迁移。账号延期在隔离环境验证。GitHub 的五个附件均已下载核对，应用内三个更新包与对应附件一致。

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38/SHA256SUMS.txt)

| 文件 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.38.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38/Codex-Pocket-0.9.38.apk) | `92255de87790f818e978dbdad4b359b0e62074079108b46307582269ac7c13f3` |
| [Codex-Pocket-Connector-0.9.38-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38/Codex-Pocket-Connector-0.9.38-macOS.zip) | `675310c3832077969ffb139ab5a6d53d97ff948a6a7bc63a7d14c33797c4475b` |
| [Codex-Pocket-Connector-0.9.38-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38/Codex-Pocket-Connector-0.9.38-Windows.exe) | `4e8d3ad242daaacc8fe23162930a22d9f3a12e0732f048c6e3e59d29e04074dc` |
| [Codex-Pocket-Connector-0.9.38-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38/Codex-Pocket-Connector-0.9.38-Windows.zip) | `0c688ad711d3b6011399512062dda7144a03c91792d1718f699f97c9fac8fe6b` |
