# 连接诊断（0.9.22.1）

电脑连接器和中继更新后，可以从服务器区分“手机或电脑掉线”和“电脑在线，但 Codex 尚未就绪”。新增日志只保存固定的事件名、错误码、系统类型、版本和耗时；不保存聊天正文、错误原文、stderr、文件路径、配对码或账号凭据。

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

这次增加的是排查证据。既有 Windows 故障仍需更新后再次发生时的日志，才能确认具体根因。
