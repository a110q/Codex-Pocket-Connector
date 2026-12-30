# Codex Pocket 0.9.37

**构建号 99** · [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.37) · [对应源码](https://github.com/a110q/Codex-Pocket-Connector/commit/0d03c3a07b0de6f7fe8afffc3a3502e865ef0da6) · [上一个版本](release-0.9.36.2.md)

北京时间 2026 年 12 月 30 日发布。Android 新增口袋猫和更醒目的对话来源标记。Mac、Windows 连接器同步版本，Windows 压缩包附新版操作手册。

## 小猫会告诉你什么时候需要回来

点工作空间顶部的小猫，看看当前电脑还有几项任务。它会戴上耳机敲键盘，多个任务一起运行时动作更快。等你审批或回答时它会举爪。最后一项任务完成后，小猫会庆祝最多 30 秒，这时点「查看刚完成的对话」就能回到结果。

![工作空间、任务状态和手机桌面的口袋猫](../design/review/0.9.37/phone.png)

小猫和应用图标来自同一张原画，共有休息、工作、多任务、等你处理、完成、出错、同步和离线八种状态。[查看动作演示](../design/review/0.9.37/pocket-cat.gif) · [查看工作、待处理、完成和休息](../design/review/0.9.37/action.png)

想让小猫出现在手机桌面上，先配对电脑，再到「设置 → 口袋猫」打开「桌面悬浮」，按提示允许在其他应用上层显示。悬浮默认关闭，只显示状态和数量。拖动换位置，轻点回到应用，长按关闭，锁屏隐藏。开启后会使用后台连接，电量和流量消耗取决于设备和任务量。[查看开启步骤和关闭方法](USER_GUIDE.md#让口袋猫告诉你任务进度)

## 一眼分清对话来自哪里

「刚完成」的每条对话在标题下方显示来源。紫色气泡表示独立对话，蓝色实心文件夹表示项目，描边文件夹表示目录或暂时没有匹配到的项目。点「全部来源」可筛选，长按对话可查看具体来源。

![从左到右依次为旧版、新版浅色模式和新版深色模式](../design/review/0.9.37/sources.png)

## 从旧版升级

在手机上点「检测更新」，找到新版后点「下载安卓更新」。校验完成后点「安装更新」。如果系统要求授权，允许 Codex Pocket 安装应用，返回后再点一次「安装更新」，在系统弹窗点「更新」。安装权限和桌面悬浮权限各自独立，升级时无需开启悬浮。

![从 0.9.36.2 检测更新、下载校验、系统确认到 0.9.37 再次检测](../design/review/0.9.37/update.png)

电脑端也可点「检测更新」。退出旧版 Pocket 后打开新版即可，Codex 可以保持运行。

## 验收记录

- [GitHub 的 Linux 和 Windows 自动检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52759553427)通过。本地 Node.js 测试 485 项、Android 单元测试 46 项、中文 Android 14 模拟器回归 240 项通过。
- 模拟器使用隔离配对和模拟任务，检查了任务状态切换、桌面拖动、熄屏隐藏、轻点返回、长按关闭、撤销和恢复授权。[完成时间与后台读取记录](research/2026-12-30-pocket-cat.md)
- 使用 0.9.36.2 正式 APK 从线上下载并经系统安装器覆盖升级。首次安装时间保持不变，读回的 APK 与本地和 GitHub 一致。再次检测显示已是最新版本。实体手机续航和不同厂商的后台限制尚未验证。
- Mac 旧版实际下载了新版，新版启动后显示已是最新版。Mac 同时支持 Apple Silicon 和 Intel，采用本地签名，未经 Apple 公证。Windows 已核对 EXE 内嵌内容和 ZIP 文件清单，未做 Authenticode 签名，Windows 实机连接待验证。
- GitHub 五个附件均已回读。旧版更新模块分别下载了 Android、Mac 和 Windows 更新包，与 GitHub 对应文件一致。此次仅更新下载文件和发布记录，中继未重启，数据库未迁移。

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.37/SHA256SUMS.txt)

| 安装包 | SHA-256 |
| --- | --- |
| [Codex-Pocket-0.9.37.apk](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.37/Codex-Pocket-0.9.37.apk) | `614fe5acd241aadd3be41bafc706c590db4cfab5675c209330345767f5d897a8` |
| [Codex-Pocket-Connector-0.9.37-macOS.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.37/Codex-Pocket-Connector-0.9.37-macOS.zip) | `70e34743a23be1402e319b140b7b8f89bc6270be12f866786991fcaf30e6b97d` |
| [Codex-Pocket-Connector-0.9.37-Windows.exe](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.37/Codex-Pocket-Connector-0.9.37-Windows.exe) | `7d33b9e46ca79a717574d646f65f28b55989a59f392a2532decad11492ee768f` |
| [Codex-Pocket-Connector-0.9.37-Windows.zip](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.37/Codex-Pocket-Connector-0.9.37-Windows.zip) | `79807f051b7bb0cba652a5aef975da517c40c7dfe5a1194a5184605655832d9c` |
