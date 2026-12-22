# Codex Pocket 0.9.29.1（89）发布记录

如果电脑已连接、原对话却发不出消息，新版会在确认桌面应用和原对话支持排队后，尝试把消息交给原对话队列，无需退出 Codex。断线后手机先查回执，不自动重发；明确拒绝时会保留草稿。 [查看发送与确认步骤](USER_GUIDE.md#电脑在线但原对话无法发送)

## 下载与更新

- [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.29.1) 已发布，标签 `v0.9.29.1` 指向 [ea410b5](https://github.com/a110q/Codex-Pocket-Connector/commit/ea410b56b1ef621baba1c45162dc17267f8e36d0)。主分支和版本标签的自动检查均已通过。
- [Android APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29.1/Codex-Pocket-0.9.29.1.apk) · [macOS ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29.1/Codex-Pocket-Connector-0.9.29.1-macOS.zip) · [Windows EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29.1/Codex-Pocket-Connector-0.9.29.1-Windows.exe) · [Windows 免安装 ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29.1/Codex-Pocket-Connector-0.9.29.1-Windows.zip) · [校验文件](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.29.1/SHA256SUMS.txt)。
- 应用内稳定版已从 [0.9.29（88）](release-0.9.29.md) 升至 0.9.29.1（89）。请在手机「设置」和电脑连接器「关于与更新」分别点「检测更新」，两端一起升级。

## 验证范围

发布前已备份旧清单和发布记录，先从公网完整下载并校验三个新包，再切换清单。上线后清单验签通过，与本地签署的候选文件逐字节一致。中继和更新服务没有重启。

以 0.9.29（88）的版本参数运行项目更新模块，Android、macOS 和 Windows 三个平台都能检测并下载新版，内容与 GitHub 实际下载的文件一致。传入 0.9.29.1（89）均显示已是最新版本。

Android 正式包在模拟器中通过升级与启动检查，Mac 通过隔离启动和鉴权检查。Windows 自动检查不等于实机连接验收。旧日志没有足够信息判断所有发送失败都属于同一种情况。[测试与限制](verification-0.9.29.1.md)

## 安装包校验值

```text
353c9f0f9a1e76450164d13397fcfb7e57843e9a621ff2190735cd377ede37b5  Codex-Pocket-0.9.29.1.apk
0cccd95b237974c28fa7750888078cc8e71aee75267f0186b9b06aafe5dcbb5f  Codex-Pocket-Connector-0.9.29.1-macOS.zip
501b13c9697c866014e043a1146645a815cc22ae24429f3464c3c643c4aaa17d  Codex-Pocket-Connector-0.9.29.1-Windows.exe
05c2837541537010468bb875acdff1ae449ce9c0bf3ddd3d80c8ca9d3c66a069  Codex-Pocket-Connector-0.9.29.1-Windows.zip
```
