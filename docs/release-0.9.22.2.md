# 0.9.22.2 发布记录

2026 年 12 月 9 日已发布 Codex Pocket **0.9.22.2 / build 71**。北京时间 **20:24:35** 发布 GitHub Release，**20:29:48** 完成中继切换检查，**20:30:06** 切换软件更新清单。

本版为 Windows 增加共享服务连接路径，尝试恢复旧桌面 IPC 不可用时的原对话操作；新增对应诊断，并按消息 ID 查询断线后的发送回执。具体行为与兼容条件见 [修复说明](patch-0.9.22.2.md)。**客户 Windows 原场景尚待实机验收，不能把发布成功视为客户故障已解决。**

## GitHub 与安装包

- [GitHub Release v0.9.22.2](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.22.2)。源码与标签指向 `764656daf48742666787090cd1752e21bfb1a31b`；后续发布记录提交不移动标签。
- 相对于上版公开源码，本轮只修改或新增 11 个文件；公开内容、目录和 Git blob 哈希逐项核对通过。未提交工作区内的其他历史改动。
- GitHub 自动检查 `48300472852`、`48301280785` 均成功。
- 五个附件均核对大小与 SHA-256：Android APK、macOS ZIP、Windows EXE、Windows 免安装 ZIP、`SHA256SUMS.txt`。
- 本地 `releases/android`、`releases/mac`、`releases/windows` 保留 `0.9.22.1` 与 `0.9.22.2`。更早的 `0.9.22` 包转存项目 `.private`，可恢复。

| 附件 | 大小（字节） | SHA-256 |
| --- | ---: | --- |
| Codex-Pocket-0.9.22.2.apk | 4910193 | `50b8a403bc4e3516e8eb8a5611bacf0f46a7d672fc90b31ef4bfa9d026a4d354` |
| Codex-Pocket-Connector-0.9.22.2-macOS.zip | 5293443 | `e58804230aaee688dd57a40539965e5b4f87ee6dfaff6503d731ccfb87c69891` |
| Codex-Pocket-Connector-0.9.22.2-Windows.exe | 2924032 | `deeaa10c56f5baade5f6a9173f62297361c9560f1faf5db68e465c04af768398` |
| Codex-Pocket-Connector-0.9.22.2-Windows.zip | 2970960 | `f076046454b3ceadd768089fd489fc4994fa2669f76572496539dd926fc2d091` |
| SHA256SUMS.txt | 420 | `42844322c594ff6a48deef304cbdff5432c0f2c0e682cc65a234e84ab91b87bf` |

## 线上切换与备份

通过用户指定的 1Panel 网页终端操作。新版中继镜像为 `codex-pocket-relay:0.9.22.2`，镜像 ID 为 `sha256:96debd27f44820ed7d533c549646004d48880d2c615dfd1aa53de60508a339e0`。最终检查 running、healthy，重启计数 0。

保留原端口、证书、数据目录、环境配置和资源限制。切换前保存数据库一致性备份；兼容测试只读取备份副本并在隔离环境重新打开，原有 13 张表的结构和内容一致。切换后核对原数据库结构和已有账号，没有迁移真实数据库。

软件更新服务保留原 Caddy 容器。新增 `public/packages/0.9.22.2/`，核对安装包后原子替换 `public/updates/stable.json`。新清单 SHA-256 为 `388ef441bd930fab3d3cc76f955da6bae8537b9b4ef681f793256ef8b45d6d80`；继续使用原更新签名密钥与证书。

回退材料保留在服务器：

- `/opt/codex-pocket/backups/release-0.9.22.2-20261209/`：原编排、环境配置和数据库一致性备份；旧中继镜像 `codex-pocket-relay:0.9.22.1` 保留。
- `/opt/codex-pocket-updates/backups/release-0.9.22.2-20261209/`：原 `0.9.22.1` 签名清单，SHA-256 为 `54f2f709733c152cdd73a66ee5c2903875ab55d728689bf55c4113bea4db56ab`。

## 验证与边界

清洁公开源码 `npm test` **311/311**、安卓单元测试 **33/33** 通过。最终 Mac 包实际启动并点击“重新检测”；Android 正式 APK 在独立 API 34 模拟器中由 `0.9.22.1 / 70` 保留数据升级、冷启动并进入“关于与更新”。两端均显示当前和最新版本 `0.9.22.2`。

公网清单 Ed25519 验签、三端包实际下载及哈希校验通过；Node 更新程序三个平台下载分支均达到 `ready`。公网中继健康检查返回 200，匿名管理请求和未知电脑凭据返回 401；服务器记录了对应的本版诊断事件。完整范围见 [验证记录](verification-0.9.22.2.md)。

Windows 最终 EXE 的原生启动、原对话控制及升级仍待客户实机验收；未使用 PD/Parallels。Android 为模拟器验证，非用户真机。Mac 为 ad-hoc 签名、未 Apple 公证；Windows EXE 未签名。没有 Rust 迁移或性能提升结论。

私有测试、签名核对和部署证据保存在项目 `.private/publish-0.9.22.2-20261209/`，不随公开源码或安装包分发。
