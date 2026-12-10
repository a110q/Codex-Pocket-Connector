# 0.9.22.3 发布记录

2026 年 12 月 10 日（北京时间）完成 `0.9.22.3 / build 72` 三端打包、GitHub 正式发布和线上服务更新。此次改进 Codex 启动检查、备用程序选择、中文失败说明和真实诊断导出，具体行为见 [改动说明](patch-0.9.22.3.md)。

源码标签 `v0.9.22.3` 指向 `a573a8586026a826e22d8e273217e57e171809c5`。相对于上一发布后的源码基线，本轮只提交 11 个相关文件，逐个核对与清洁测试源码一致；未将开发工作区中其他历史改动一起提交。发布记录随后作为文档提交更新，标签保持不变。

## 安装包

| 附件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| Codex-Pocket-0.9.22.3.apk | 4910197 | `db3943a72d23c8e39dadbfbdbcd00b0fa04903fee640f0329180966f37ddd2ec` |
| Codex-Pocket-Connector-0.9.22.3-macOS.zip | 5297494 | `1a7ebbd9ad98e020d8455484755755fc5a92e53a2e3a9ffb08db97b3aeaad568` |
| Codex-Pocket-Connector-0.9.22.3-Windows.exe | 2928128 | `73eca9b053b5a0a9fd1b5439ef25956514ba22bb2b2278709dab513e51e54c2e` |
| Codex-Pocket-Connector-0.9.22.3-Windows.zip | 2975003 | `ed21d19878647578d48c39ba916709d6b22cbea31a2949831ff66d5ec2d6fa27` |

GitHub 另附 `SHA256SUMS.txt`。全部 5 个附件已核对大小和 GitHub digest；Release 已公开、非预发布、标为 Latest，标签指向上述提交。Mac 为双架构 ad-hoc 签名，未 Apple 公证；Windows EXE 未签名；Android 沿用既有签名。

本地交付文件保存在 `releases/mac`、`releases/windows`、`releases/android`，每个平台保留最近两版。更早的本轮保留副本在 `.private/publish-0.9.22.3-20261210/retained-old-releases/`，不公开分发。

## 线上结果

通过用户指定的 1Panel 终端操作，未使用 SSH 或 PD/Parallels。

- 中继镜像为 `codex-pocket-relay:0.9.22.3`，镜像 ID 为 `sha256:b95e4d8414ee2e1912fa35f4d3b6ce44ff554be067e7481316a2ce1fc09d7abb`；目标中继运行且 healthy，更新服务运行且 healthy，更新服务容器没有重建或重启。
- 切换前备份配置、签名清单和数据库，先完成隔离认证、消息和数据库副本兼容测试。切换后核对既有账号仍在、表结构相同、挂载和环境一致；未执行数据库迁移或修改真实账号。
- 公网 `/healthz` 返回 200；匿名管理和无效电脑凭据返回 401。真实账号生产写入未测试。
- 签名清单为 `0.9.22.3 / build 72`，SHA-256 为 `6a23f4fe46fc901a92dd62825a0dc97b424628f5559bf5a26d21d76e457fca7d`，与本地候选完全一致，TLS、证书指纹及 Ed25519 验签通过。
- 旧版参数下的客户端更新逻辑完整下载三端软件包，读取文件后哈希均匹配；新版参数下三平台均显示 `current`。Mac 正式窗口点击重新检测后显示 0.9.22.3 和“当前已是最新版本”。

## 验证与限制

Node 测试 325/325、Android 单元测试 33/33、GitHub CI 成功。Mac 正式窗口、诊断保存再读、线上版本检查通过；Android API 34 中文模拟器从上一正式 APK 原位升级、冷启动通过，未验证真实账号数据保留；Windows 包内 940 个文件完整性及日志写入再读通过，**客户 Windows 原始 EPERM 仍待实机验收**。所有候选被系统拒绝时，本版仍可能连接失败，需要导出的实机诊断继续定位。

完整范围见 [验证记录](verification-0.9.22.3.md)。本轮 Mac 和 Android 测试实例均已退出，隔离容器无残留，保留验证文件用于复查。

## 备份与回退边界

服务器保留：

- `/opt/codex-pocket/backups/release-0.9.22.3-20261210/`：切换前 Compose、运行环境和 SQLite 一致性备份。
- `/opt/codex-pocket-updates/backups/release-0.9.22.3-20261210/`：切换前签名清单和发布记录。
- `/opt/codex-pocket/releases/0.9.22.3-20261210/`：本次镜像构建上下文与验证文件；旧镜像和 0.9.22.2 软件包继续保留。

本次未执行回退。需要回退时先核对当前容器和配置，再使用备份回到 0.9.22.2 镜像与清单，仅重建目标中继。不要直接恢复旧数据库，以免丢失上线后的新数据；也不要删除数据目录。回退清单不会自动降级已安装客户端。签名私钥、管理员资料和服务器凭据不在公开附件中。
