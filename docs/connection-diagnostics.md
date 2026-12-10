# 连接诊断

电脑连接器和中继更新后，可以从服务器区分“手机或电脑掉线”和“电脑在线，但 Codex 尚未就绪”。新增日志只保存固定的事件名、错误码、系统类型、版本和耗时；不保存聊天正文、错误原文、stderr、文件路径、配对码或账号凭据。

## 0.9.22.3 一键导出

在“连接 Codex”或“连接遇到问题？”页面点击“导出连接诊断”，未连接成功时也可使用。

- 在浏览器中打开连接器：生成 JSON 下载文件，按浏览器提示保存。
- Windows、macOS 安装版窗口：在当前连接器状态目录的 `diagnostics` 文件夹新增 JSON 副本，重新读取确认内容一致后，再尝试打开文件所在的文件夹。每次使用新文件名，保留以前导出的文件；不会修改原日志。若文件夹未能自动打开，页面显示实际保存路径。
- 没有日志会如实提示没有连接记录；保存失败显示错误，不会提示保存成功。

导出只读取当前连接方式对应的 `connection-diagnostics.jsonl` 和 `.previous`，每个最多读取末尾 256 KiB。局域网使用状态目录内的 `lan` 子目录，自建中继使用该中继自己的状态目录。文件内容会再次按固定字段检查；不直接复制原始日志，不包含安装路径、账号配置或聊天记录。无法完整读取的部分记录在 `readIssues` 中。

导出文件包括当前软件版本、固定的连接事件和错误码、匿名电脑编号，以及是否找到并验证了 Codex 程序。`appserver.discovery.failed` 表示运行检查失败；`appserver.spawn.failed` 表示真正启动时失败。`attempt` 是本次启动检查的候选序号，不能当作用户点击次数。

安装版的保存请求和浏览器导出请求均要求本机管理认证。具体改进及验证边界见 [0.9.22.3 改进记录](patch-0.9.22.3.md)。

## 服务器查看

维护者部署的容器名称为 `codex-pocket-relay`。在服务器终端查询故障时间前后几分钟：

```sh
docker logs --since 2026-12-08T11:30:00Z --until 2026-12-08T11:45:00Z codex-pocket-relay
```

上例是北京时间 2026 年 12 月 8 日 19:30–19:45。日志中的 `at` 使用 UTC；手机、电脑和服务器的日志比较时要统一时区。自建部署也可使用 `docker compose -f deploy/compose.example.yaml logs --since 15m relay`。

每行是一条 JSON 记录。`hostRef` 是同一电脑身份的匿名编号，电脑和服务器使用相同算法生成；`connectionId` 是服务器为本次连接分配的编号。用这两个字段和故障时间关联记录，不需要客户提供配置文件。

| 事件或字段 | 可以确认什么 |
| --- | --- |
| `relay.accepted`、`role` | 手机还是电脑成功连接到中继 |
| `relay.rejected`、`httpStatus` | 连接是否被认证或权限检查拒绝 |
| `relay.replaced` | 同一身份的另一连接替换了当前连接 |
| `relay.closed`、`closeCode`、`reason` | 关闭码、服务器观察到的关闭原因和连接时长 |
| `relay.heartbeat.timeout` | 中继未收到对端心跳回应；不能仅凭此断定是网络故障还是程序暂停 |
| `relay.backpressure` | 对端发送积压，连接已因传输过慢关闭 |
| `client.desktop.state` | 电脑重连时报告的 Codex 当前状态，以及仍未恢复的最近失败 |
| `client.appserver.spawn.failed` | Codex 启动失败，例如 `ENOENT`（找不到程序）或 `EACCES`（执行权限被拒绝） |
| `client.appserver.request.failed` | 初始化、模型、对话或项目目录请求失败；含固定的方法名和错误码 |
| `client.appserver.exit` | Codex 子进程退出码或终止信号；保留 Windows 的数字退出码 |
| `client.desktop.connect.failed` | Codex 初始化未完成，包含失败阶段、尝试次数和耗时 |
| `client.desktop.ready` | Codex 已就绪；`recovered: true` 表示此前发生过失败 |
| `client.desktop.ipc.unavailable` | 桌面实时同步通道不可用；单独出现不代表 Codex 基础连接失败 |

`1006` 只表示未完成正常的关闭握手，不能当作确切根因。`UNKNOWN` 表示没有可安全记录的标准错误码，不会把可能含私密信息的错误原文填进去。

## 电脑本地查看

文件保存在连接器自己的状态目录：

- Windows：`%LOCALAPPDATA%\Codex Pocket\connection-diagnostics.jsonl`。
- macOS：`~/Library/Application Support/Codex Pocket/connection-diagnostics.jsonl`。
- 指定 `POCKET_STATE_DIR` 时，使用该目录；直接运行 companion 时，文件与命令数据库 `commands.sqlite` 在同一目录。

当前文件和 `.previous` 各最多约 256 KiB，超过大小自动轮换。相同的连续故障和高频心跳每分钟最多记录一次，恢复和新的错误原因立即记录；后续同类记录中的 `suppressed` 表示省略的重复次数。

本地 `relay.disconnected` 另有网络或 TLS 标准错误码，可用于查服务器连接尚未建立时的问题。连接器在尚未连上中继时已经发生的 Codex 故障，会在连上支持诊断的中继后报告当前失败状态。完整的离线历史仍在本地，不会批量上传。

客户反馈时只需提供故障时间、系统和软件版本；需要本地补充信息时，仅提供上述两个连接日志文件。不要发送整个状态目录。

## 兼容与保留

- 新中继可以记录旧电脑和手机的连接、断开，但旧电脑不会提供 Codex 内部失败原因。
- 新电脑先检查中继公布的 `diagnostics.report` 能力，只向支持的中继报告；旧中继仍使用原加密通信。
- 诊断上报有独立的大小和频率限制，超过限制只省略诊断，不阻止正常消息，也不关闭用户连接。
- 两份 Compose 配置都设置 Docker 日志每份 10 MB、保留 3 份。需要更新容器配置后才生效；手工运行的旧容器不会自动获得此设置。
- 中继继续转发原来的加密聊天数据；诊断不解密业务消息。

`0.9.22.1` 增加的是排查证据。`0.9.22.2` 本地 Windows 测试包另加入共享服务兼容路径，具体实现和验证边界见 [本地修复记录](patch-0.9.22.2.md)；客户电脑是否提供了持有原对话的共享服务，仍需现场日志确认。

## 0.9.22.2 共享服务诊断

本地测试包会通过所选 Codex CLI 的 `app-server proxy` 尝试连接已经运行的共享服务，不启动或重启该服务。成功初始化后，还必须确认共享服务已加载目标对话，才能操作原对话。单独出现 `ready` 不代表目标对话已经可以操作。

| 本地事件 | 可以确认什么 |
| --- | --- |
| `desktop.shared.connect.start` | 开始尝试连接现有共享服务 |
| `desktop.shared.ready` | 共享服务完成初始化，尚未证明它持有目标对话 |
| `desktop.shared.unavailable` | 共享服务连接或初始化失败；继续尝试原有兼容路径 |
| `desktop.shared.thread.attached` | 目标对话在已加载列表中，且加入后返回的对话 ID 一致 |
| `desktop.shared.thread.unavailable` | 没有确认目标对话，或读取、加入请求失败；结合固定错误码判断 |
| `desktop.shared.disconnected` | 共享服务连接断开；不把已提交的消息换通道重发 |

共享连接的 `transport` 为 `shared-proxy`。日志继续只保存固定事件、标准错误码和阶段，不保存对话 ID、路径或聊天正文。重复失败按原规则合并。

已有 `0.9.22.1` 中继不识别这些新事件名，排查新路径时须取电脑本地 `connection-diagnostics.jsonl` 及 `.previous`，或同时将中继升级至 `0.9.22.2`。开发阶段先生成本地 Windows 测试包，正式发布和线上切换另行验证；原有事件的记录和加密消息传输继续使用原协议。
