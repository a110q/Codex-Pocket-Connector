# Codex Pocket 0.9.30（90）发布记录

电脑在线不代表每条对话都能发送。聊天页会提示能否发送，暂时不能发送时可以保留草稿，刷新不会自动发送。请在「连接诊断」核对两端版本。电脑下载后只需退出旧版 Codex Pocket 连接器，再打开新版，不用退出 Codex。 [查看发送与确认步骤](USER_GUIDE.md#电脑在线但原对话无法发送)

## 下载与更新

- [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.30) 已发布，标签 `v0.9.30` 指向 [b2aaa3a](https://github.com/a110q/Codex-Pocket-Connector/commit/b2aaa3a323b2d58bee0b15cfe73667382b102a5c)。主分支和版本标签的自动检查均已通过。
- [Android APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.30/Codex-Pocket-0.9.30.apk) · [macOS ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.30/Codex-Pocket-Connector-0.9.30-macOS.zip) · [Windows EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.30/Codex-Pocket-Connector-0.9.30-Windows.exe) · [Windows 免安装 ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.30/Codex-Pocket-Connector-0.9.30-Windows.zip) · [校验文件](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.30/SHA256SUMS.txt)。
- 应用内稳定版已从 [0.9.29.1（89）](release-0.9.29.1.md) 升至 0.9.30（90）。请在手机「设置」和电脑连接器「关于与更新」分别点「检测更新」，两端一起升级。

## 验证范围

发布前已备份旧清单和发布记录，先从公网完整下载并校验三个新包，再切换清单。上线后清单验签通过，与本地签署的候选文件逐字节一致。中继和更新服务没有重启。

运行 0.9.29.1（89）发布时的更新模块，Android、macOS 和 Windows 三个平台都能检测并下载新版，内容与 GitHub 实际下载的文件一致。传入 0.9.30（90）均显示已是最新版本。

- Android 正式包：模拟器从 0.9.29.1 原地升至 0.9.30，冷启动后手动检测显示已是最新版本。另用 0.9.29 的 APK 实际检测并下载线上 0.9.30，应用内校验通过。使用 ADB 安装线上同一份 APK 后，首次安装时间保持不变，冷启动显示 0.9.30。
- Mac：通用应用通过本地签名验证，隔离启动、鉴权和线上更新检测通过。未经 Apple 公证。
- Windows：EXE 和 ZIP 已核对，GitHub 的 Windows 状态目录测试通过。未签名，尚未完成实机连接验收。
- 此版本不改变对话权限。旧版连接器可能显示「未报告版本」；个别用户遇到的 `owner-unavailable` 仍需在原设备、原对话复测。

## 安装包校验值

```text
6f044f3dd645a710decfa8295a53b9359f14a084c9db1f1462927073c7322cc7  Codex-Pocket-0.9.30.apk
40955d59870e358159abf638b2822a7a3ac6f9416f7160aaea3ce2cda282e2e0  Codex-Pocket-Connector-0.9.30-macOS.zip
ef6513d08c07fada812cce548d5630ff2e3feb8df14f8cce16be314117642599  Codex-Pocket-Connector-0.9.30-Windows.exe
230ae217082118112dff3aac1b70391be1e60e4d58c372483bb497668da2e6a0  Codex-Pocket-Connector-0.9.30-Windows.zip
```
