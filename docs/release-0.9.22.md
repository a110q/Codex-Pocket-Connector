# 0.9.22 发布记录

2026 年 12 月 5 日已发布 Codex Pocket 0.9.22（构建号 69）。线上软件更新清单于北京时间 12:57:06 切换成功。电脑与 Android 使用本轮液态玻璃界面，建议两端同时更新。

本文件记录正式包和上线结果。`ui-0.9.22.md`、`verification-0.9.22.md` 中的“未发布”指此前本地开发验收阶段；本次正式发布结果以本文件为准。

## GitHub 和安装包

- 发布地址：https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.22
- 发布源码及标签提交：`0bcc77ca5fad55d851e17fd3e28fbe9d0d0f68ca`。后续文档提交不移动该标签。
- 五个附件：Android APK、macOS ZIP、Windows EXE、Windows 免安装 ZIP、`SHA256SUMS.txt`。GitHub 返回的大小、上传状态和 SHA-256 与本地正式包逐项一致。
- 发布源码的 26 个文件逐项比对通过；两个 GitHub 工作流均成功：`47480851809`、`47480486757`。
- 正式包保存在本项目 `releases/android`、`releases/mac`、`releases/windows`，每个平台保留 0.9.21.1、0.9.22。更早的 0.9.21 包已移至本次私有归档，可恢复，不随新版分发。

构建命令：

```sh
npm run package:mac
npm run package:windows
POCKET_OFFICIAL_RELEASE=1 ./scripts/build-android.sh release
```

Mac universal 包通过严格签名检查；Android 签名与 0.9.21.1 一致，官方中继配置检查通过；Windows 包内 939 个文件逐项核对通过。公开源码与正式包的隐私检查通过，私钥和管理员资料未进入发布内容。

## 线上服务

通过用户指定的 1Panel 终端与同一管理页面完成上传、服务器读回校验和签名清单切换。服务器直连 GitHub 下载超时，改由管理页面上传同一批正式包；没有降低文件或签名校验要求。

软件更新目录新增 `public/packages/0.9.22/`，原子替换 `public/updates/stable.json`。原清单与发布记录已保留在服务器 `/opt/codex-pocket-updates/backups/release-0.9.22-20261205/`。新清单 SHA-256 为 `d7878b9afa8519cdefdc885a53a0a7f34dd39bb501ffc7431ea16f6cd2b3169d`。

中继的五个业务文件及依赖与当前版本一致，本轮只更新客户端和软件下载内容。因此保留原中继镜像 `codex-pocket-relay:0.9.21.1` 继续运行。中继与下载服务均为 healthy，容器身份、启动时间保持不变，重启计数为 0；未迁移数据库，未修改生产账号或对话。

## 验证结果

- 清洁的公开源码重新运行 `npm test`：283/283 通过。开发阶段 Android JVM 33/33、原生 UI 与布局 35/35 通过，详细范围见 `verification-0.9.22.md`。
- Mac 正式发行 `.app` 实际启动；上线后在原生窗口点击“重新检测”，当前版本、最新版本均为 0.9.22，显示“当前已是最新版本。”。
- Android 正式 APK 在本轮独立 API 34 模拟器上，从 0.9.21.1 / 68 保留数据安装升级至 0.9.22 / 69；启动成功，无崩溃记录，中文首页截图已实际查看。该隔离实例没有真实账号数据。
- 公网更新清单通过 Ed25519 验签，与本次候选清单一致；三个更新包均实际下载并通过大小和 SHA-256 校验。
- 实际 Node 更新程序以 0.9.21.1 / 68 检测：macOS、Windows、Android 三个下载分支均下载 0.9.22 并达到 `ready`。macOS、Windows 的 0.9.22 / 69 检测结果为 `current`。这些下载分支在 Mac 上执行，不代表 Windows、Android 原生更新流程全部验收。
- 公网中继健康接口 200；匿名管理请求 401；TLS 主机名、证书链和指纹检查通过。未使用生产账号执行写入测试。
- 测试结束后正常退出本轮 Mac 正式包实例，并关闭本轮独立模拟器；精确进程、Mac 测试端口及 adb 设备列表已复查。没有停止其他客户端或修改用户模拟器数据。

发布证据和服务器操作记录保存在项目 `.private/publish-0.9.22-20261205/`，不公开分发。

## 尚未验证

Windows 最终程序的原生连接与升级、Android API 29–32 玻璃降级效果及用户真机仍待验收。Mac 使用 ad-hoc 签名，未 Apple 公证；Windows 未签名。没有宣称 Rust 迁移或性能提升。
