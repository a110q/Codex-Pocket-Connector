# 0.9.22.1 发布记录

2026 年 12 月 8 日已发布 Codex Pocket **0.9.22.1 / build 70**。中继升级检查于北京时间 **22:46:43** 完成，软件更新清单于 **22:49:34** 切换成功。电脑与服务器新增连接诊断，用于查清 Windows 连接中断、Codex 未就绪和恢复失败；原始 Windows 故障尚未确定根因。

## GitHub 与正式包

- [GitHub Release v0.9.22.1](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.22.1)。源码与标签提交为 `0d399de716148ab8be7efcd6cc2a05043b93bbd4`；后续发布记录提交不移动该标签。
- 本次源码的 17 个变更文件逐项核对通过。两个 GitHub 工作流成功：`48081652558`、`48080110721`。
- 五个公开附件均核对大小和 SHA-256：Android APK、macOS ZIP、Windows EXE、Windows 免安装 ZIP、`SHA256SUMS.txt`。私钥、管理员资料和生产数据库不在公开源码或正式包中。
- 本地正式包位于项目 `releases/android`、`releases/mac`、`releases/windows`，每个平台保留 `0.9.22`、`0.9.22.1`。更早版本保存在本次私有归档中，可恢复。

构建与候选清单准备命令：

```sh
npm run package:mac
npm run package:windows
POCKET_OFFICIAL_RELEASE=1 ./scripts/build-android.sh release
node scripts/prepare-update.mjs --key .private/update-signing-private.pem --notes PATH_TO_RELEASE_NOTES.txt
```

| 附件 | 大小（字节） | SHA-256 |
| --- | ---: | --- |
| Codex-Pocket-0.9.22.1.apk | 4910193 | `7a8728649e0be6bec9f8ddccbf2753acb2c2b1e49e7e6226cc01c687eb82c829` |
| Codex-Pocket-Connector-0.9.22.1-macOS.zip | 5291280 | `3241771f2d018d09d16f3e28d53f988af882d7ace993cf0daa7eebb1e2394570` |
| Codex-Pocket-Connector-0.9.22.1-Windows.exe | 2921472 | `c3bf917c8a3b59c7308f2cf536166ab1be00f767fb09eb854a8f78d3e7132dfa` |
| Codex-Pocket-Connector-0.9.22.1-Windows.zip | 2968799 | `776d7c63cfe5c78355cd2b14d9c3558b867466364b7aec67e5fd166c1a107945` |
| SHA256SUMS.txt | 420 | `5e54bfc854d3c2f49a93c75dfa63c13fd9117a3bfeea7382efb6e66756379b36` |

## 线上服务与回退记录

全程通过用户指定的 1Panel 终端操作。中继镜像更新为 `codex-pocket-relay:0.9.22.1`，镜像 ID 为 `sha256:6fe434d4f425af611643cf65a03037041bfc4bae0d051d68cefee4c0d778c5ea`。最终检查为 running、healthy，重启计数 0。

中继保留原端口、数据目录、证书目录、环境配置和资源限制。原数据库结构及已有账号核对通过，没有迁移数据库。切换前保存数据库一致性备份；新实现只在备份副本上做兼容性测试，原有 13 张表的结构和内容重新读取后保持不变。

软件更新服务保留原容器，无需重启。新增 `public/packages/0.9.22.1/`，先核对安装包，再原子替换 `public/updates/stable.json`。本版清单 SHA-256 为 `54f2f709733c152cdd73a66ee5c2903875ab55d728689bf55c4113bea4db56ab`。

回退材料保留在服务器：

- `/opt/codex-pocket/backups/release-0.9.22.1-20261208/`：原编排、环境配置和数据库一致性备份。旧镜像 `codex-pocket-relay:0.9.21.1` 保留。
- `/opt/codex-pocket-updates/backups/release-0.9.22.1-20261208/`：原 `0.9.22` 签名清单。原清单 SHA-256 为 `d7878b9afa8519cdefdc885a53a0a7f34dd39bb501ffc7431ea16f6cd2b3169d`。

服务器 Python 3.6 不提供 SQLite 备份方法，首次准备阶段因此停止，生产服务当时未切换。改用 SQLite 命令行从只读源执行在线一致性备份，并用已提交与未提交事务实测备份结果后继续。失败记录和原脚本均保留；没有通过直接复制运行中的数据库绕开一致性检查。

## 实际验证

- 新增诊断测试 12/12、完整 Node 回归 295/295 通过；清洁公开源码再次运行 `npm test`，295/295 通过。
- Mac universal 包包含 arm64、x86_64，通过严格签名检查。最终 `.app` 实际启动，线上切换后点击“重新检测”，当前和最新版本均为 `0.9.22.1`，显示“当前已是最新版本。”。
- Windows 包内 940 个文件逐项核对通过。Mac、Windows 包内诊断模块在 Mac 上执行真实写入和独立重读，通过。
- Android 正式 APK 签名与上一版相同。在独立 API 34 模拟器上从 `0.9.22 / 69` 保留数据安装升级至 `0.9.22.1 / 70`，启动成功、无崩溃记录，中文首页截图已实际查看。该隔离实例没有真实账号数据。
- 实际构建的新中继镜像在隔离环境验证 TLS、电脑和手机认证、配对、诊断上报、服务器连接编号关联、诊断不转发给手机、加密消息继续传输和真实关闭事件；敏感测试标记没有进入日志。测试容器未挂载生产数据。
- 公网清单通过 Ed25519 验签，三个更新包实际下载并通过大小和 SHA-256 校验；与 GitHub 正式包一致。
- 实际 Node 更新程序以 `0.9.22 / 69` 检测，macOS、Windows、Android 下载分支均获得本版并达到 `ready`。macOS、Windows 旧版检测为 `available`，本版检测为 `current`。这些下载分支在 Mac 上执行。
- 公网中继健康接口返回 200，匿名管理请求和未知电脑凭据均返回 401；TLS 证书链、主机名及指纹检查通过。服务器确实记录了本版启动事件，以及与公网未知凭据请求对应的拒绝事件；未使用生产账号执行写入测试。
- 测试结束后正常退出本轮 Mac 实例并核对测试端口关闭，独立 Android 模拟器已关闭。未停止其他客户端或修改用户模拟器数据。

完整验证说明见 [连接诊断验证记录](verification-0.9.22.1.md)，使用方法见 [连接诊断](connection-diagnostics.md)。私有证据位于项目 `.private/publish-0.9.22.1-20261208/`，不公开分发。

## 尚未验证

未使用 PD/Parallels。Windows 最终程序的原生启动、连接及升级尚待实机验收，不能把打包、下载或在 Mac 上执行 Windows 分支报成 Windows 故障已修复。Android 验证为 API 34 模拟器，用户真机仍待验收。Mac 使用 ad-hoc 签名，未 Apple 公证；Windows 未签名。

新增电脑诊断需要用户安装新版连接器后才会开始上报，旧电脑只会留下服务器能观察到的连接事件。新增日志无法补回过去未记录的信息；本次没有宣称 Rust 迁移或性能提升。
