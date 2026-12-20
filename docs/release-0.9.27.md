# Codex Pocket 0.9.27（86）发布记录

建议手机和电脑连接器一起升级。只升级手机时，旧连接器仍由电脑决定如何发送。已排队不代表已执行；看到「送达待核对，暂勿重发」时，请先核对原对话和回执。详见[运行中如何发送](USER_GUIDE.md#接着处理正在运行的任务)。

## 下载渠道

- **[GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.27)**：已标为 Latest。标签 `v0.9.27` 指向 `af06795b0a8c9ccb1083187b26e8d39e086ae6d6`。已比对 Android APK、macOS ZIP、Windows EXE、Windows ZIP 和 [SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.27/SHA256SUMS.txt) 的文件名、大小和 SHA-256，均与本地一致。
- **应用内更新**：从线上读取并验签的稳定版仍是 [0.9.26（84）](release-0.9.26.md)。0.9.27 的签名清单和三端更新包已通过本地检查，尚未切换。应用内检测和公网下载新版待验证。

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
