# Codex Pocket 0.9.27（86）发布记录

建议手机和电脑连接器一起升级。只升级手机时，旧连接器仍由电脑决定如何发送。已排队不代表已执行；看到「送达待核对，暂勿重发」时，请先核对原对话和回执。详见[运行中如何发送](USER_GUIDE.md#接着处理正在运行的任务)。

## 下载渠道

- **[GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.27)**：已标为 Latest。标签 `v0.9.27` 指向 `af06795b0a8c9ccb1083187b26e8d39e086ae6d6`。已比对 Android APK、macOS ZIP、Windows EXE、Windows ZIP 和 [SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.27/SHA256SUMS.txt) 的文件名、大小和 SHA-256，均与本地一致。
- **应用内更新**：稳定版已切换到 0.9.27（86）。手机和电脑连接器可分别点「检测更新」。

## 应用内更新验证

1. 在 [0.9.26（84）](release-0.9.26.md) 仍生效时，备份原清单和发布记录，从公网完整下载新版 Android APK、macOS ZIP 和 Windows EXE，三个文件均与 GitHub 附件一致。
2. 切换后从公网重新读取稳定版清单，证书、固定指纹和 Ed25519 签名验证通过，内容与本地候选清单逐字节一致。清单 SHA-256：`e7b590ed486ce332f721d12b34965a1427c9a0c002bde797122715b15541f6a6`。
3. 使用项目更新模块分别传入三个平台和 0.9.26（84）的版本参数，均发现 0.9.27 并下载完成。按 0.9.27（86）检查，三个平台均显示已是最新版本。此项验证了更新检测和下载，不代表三端实机安装验收。
4. 中继和更新服务均健康，容器、启动时间和重启计数未变。未迁移数据库。保留了上一版安装包，恢复旧清单不会自动降级已安装的应用。

## 安装包校验值

已从 GitHub 完整下载四个安装包，并与通过 GitHub 附件接口读取的 `SHA256SUMS.txt` 逐项核对。校验文件直链超时时，可直接比对下列 SHA-256：

```text
8dffc5a60a952ead5215a297b71e7e77638e18f52713d5b263ea226dd80b1e35  Codex-Pocket-0.9.27.apk
5c238b984825f5d0b383ac4812603574feb1de59f9f049a0d246c870dc5b6d7c  Codex-Pocket-Connector-0.9.27-macOS.zip
928bee8cc6fb5c27c3b36b7cd8bde16e1e16ea1d05eb5709070373f4ce360a39  Codex-Pocket-Connector-0.9.27-Windows.exe
a37cdcbda58cad06bb8428f6f5d0a59a064139f0f8be0cbdd23875e1ae20e117  Codex-Pocket-Connector-0.9.27-Windows.zip
```

## 验证范围

[主分支检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/50559495276)和[标签检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/50559690156)均通过。中文 Android 14 模拟器已安装签名包并核对版本。发送、断线回执和审批在隔离测试环境验证，未用实体手机与真实账号完成跨网络联调。macOS 包使用本地签名，未经 Apple 公证；Windows 包未签名，尚未在 Windows 实机验证。详见[本地验收记录](verification-0.9.27.md)。
