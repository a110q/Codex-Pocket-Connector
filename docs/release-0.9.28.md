# Codex Pocket 0.9.28（87）发布记录

在工作空间或任务动态点「刚完成」，就能看到最近 24 小时回复完的对话。看过的对话也会保留，可直接进去接着聊。本版修复了发一次却显示两条的问题；主动发两次相同内容仍会保留两条。

建议手机和电脑连接器一起升级。旧连接器没有提供完成时间时，可能找不到手机离线期间完成的对话。[查看使用步骤](USER_GUIDE.md#找到刚回复完的对话)

## 下载与更新

- [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.28) 已标为 Latest。标签 [v0.9.28](https://github.com/a110q/Codex-Pocket-Connector/tree/v0.9.28) 指向 [fd601bf](https://github.com/a110q/Codex-Pocket-Connector/commit/fd601bf5605c7e52ed9ac95b22099fc78b8ac259)。公开源码和测试、说明共 18 个文件已逐一比对，主分支和版本标签的 GitHub 检查通过。
- 下载：[Android APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.28/Codex-Pocket-0.9.28.apk) · [macOS ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.28/Codex-Pocket-Connector-0.9.28-macOS.zip) · [Windows EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.28/Codex-Pocket-Connector-0.9.28-Windows.exe) · [Windows 免安装 ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.28/Codex-Pocket-Connector-0.9.28-Windows.zip) · [校验文件](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.28/SHA256SUMS.txt)。
- 应用内稳定版已从 [0.9.27（86）](release-0.9.27.md) 升至 0.9.28（87）。在手机和电脑连接器分别点「检测更新」即可。

## 应用内更新验证

已核对 0.9.27 和 0.9.28 三端安装包中的更新配置，并在本地演练切换和失败回退。上线前已备份旧清单和发布记录，从公网完整下载并校验三个更新包。切换后，线上清单验签通过，内容与签署的候选文件逐字节一致。中继和更新服务未重启。

使用项目更新模块分别传入 Android、macOS 和 Windows 的平台参数：0.9.27（86）均能发现新版并下载，三个文件与 GitHub 上的对应安装包逐字节一致；0.9.28（87）均返回「已是最新版本」。这是更新链路验证，不是三端实机安装测试。

## 安装包校验值

从 GitHub 直链完整下载四个安装包和 `SHA256SUMS.txt`，文件内容与本地副本逐字节一致。

```text
ea8b775ac7513285a886b077e8f387f4e21a5b9d5cfe6687032b11c4ab4e8d7f  Codex-Pocket-0.9.28.apk
11d02f74e3bbf9d172a92c2f221e9e2863c576b55da91c13deab4c783e1fda24  Codex-Pocket-Connector-0.9.28-macOS.zip
f77445efe979ba08fce3362c5bc9b39717a0700cbe821318ae215ed068269914  Codex-Pocket-Connector-0.9.28-Windows.exe
4b07cb7ff49c1b1bfb90d5f09ee31aa4c7dbed270195379a257757ccbc69c9c1  Codex-Pocket-Connector-0.9.28-Windows.zip
```

## 验证范围

详见[本地验收记录](verification-0.9.28.md)。Android 使用签名 APK 和模拟器，电脑侧使用隔离的测试上游。macOS 已核对双架构、签名、启动和更新检测，未获 Apple 公证。Windows 已核对安装包内容，未代码签名，未完成 Windows 实机连接验收。下载校验不代表已在三端实机安装升级。
