# 0.9.22.2 Windows 本地修复测试包

日期：2026-12-09，Asia/Shanghai。对外版本 `0.9.22.2`，构建号 `71`；内部 npm 版本保持 `0.9.22`。本记录说明先行 Windows 测试包和兼容修复的验证范围。开发验证阶段没有发布 GitHub 或更新生产服务；后续正式发布与线上切换单独执行、验证和记录。

## 问题与本次修改

客户日志证明独立 App Server 已完成初始化，但旧桌面 IPC 连接返回 `ENOENT`，手机读取到的是 `live=false` 的已保存记录。向电脑持有的原对话发消息时，独立进程遇到已有写入方，旧路径又找不到桌面控制连接。这与“中继在线但原对话不能操作”的表现相符，不能仅凭这些日志断言某个桌面版本已移除 `thread-owner-discovery`。

Windows 新路径调用所选已安装 CLI 的 `app-server proxy`，连接现有共享服务。先读取 `thread/loaded/list`，确认包含原对话，再加入并核对返回的对话 ID；成功后通过同一服务读取实时记录、发送或追加消息、停止任务、修改设置及回应收到的审批。修改设置后重新读取服务端结果；审批答复返回提出请求的连接。

共享连接不可用时，保留已有桌面 IPC 路径。手机新建对话可使用真实 App Server，不再以旧 IPC 可用作为前提。共享对话不会被当作连接器独占的对话，空闲释放或关闭连接器时只关闭本次代理客户端，不关闭桌面或共享服务。

消息使用固定的客户端消息 ID。提交后断连只按该 ID 查回执，不改换写入方再次发送。已经创建对话、但首条消息结果未知时，也保留“结果未确认”的状态，避免重复创建。

新增本地共享连接诊断，含连接开始、可用、不可用、对话确认及断开。日志不包含聊天正文、凭据或任意路径。旧 `0.9.22.1` 中继不会记录新事件名，需要电脑本地日志辅助判断，详见 [连接诊断](connection-diagnostics.md)。

## 实际测试与包检查

测试在 macOS 上执行，使用隔离的受控后端；没有访问客户账号、原对话或正在运行的桌面任务。受控后端用于验证协议和分支行为，不能代替官方 Windows 桌面实测。

- 完整 `npm test`：311/311 通过。随后调整了断连结果分类、审批清理与说明文字；最终相关回归 98/98 通过。
- 新增共享控制测试 16 项，包含缺少旧 IPC 时操作同一已加载对话、运行中追加消息、实时更新、停止、设置写入后重新读取及新客户端重读、审批原连接、拒绝无关共享服务、保留旧路径、未知发送结果不重复提交，以及关闭期间取消请求。
- 实际启动隔离代理子进程，通过标准输入输出交换 JSON-RPC；关闭代理后原测试后端仍可连接。
- 实际加密手机请求经过独立中继、companion 和代理子进程到达受控共享后端；验证重复请求去重、写入后读取同一对话，以及重连后读取结果。手机请求由协议测试客户端发出，未运行真实 Android 界面。
- 同一受控场景对比：修改前返回 `DESKTOP_OWNER_UNAVAILABLE`；修改后向原已加载对话提交一次 `turn/start`。这不是客户实机前后对比。
- `npm run package:windows -- --out .private/windows-repair-0.9.22.2/package` 成功。最终 ZIP 中 940 个清单文件的 SHA-256、ZIP 完整性、EXE 内嵌 ZIP、PE 文件版本及本次修改模块与源码一致性均通过。
- 包内默认配置只有公开的 `relay`、`caCert`、`pin`；已检查未包含配置中的已知凭据值。Windows EXE 未签名，未在 Windows 上运行。

最终相关回归命令：

```sh
node --test --test-reporter=spec \
  test/shared-desktop-control.test.mjs \
  test/standalone.test.mjs \
  test/connection-diagnostics.test.mjs \
  test/connection-readiness.test.mjs \
  test/desktop-sharing.test.mjs
python3 .private/windows-repair-0.9.22.2/verify-package.py
```

| 本地文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| `releases/windows/Codex-Pocket-Connector-0.9.22.2-Windows.exe` | 2924032 | `deeaa10c56f5baade5f6a9173f62297361c9560f1faf5db68e465c04af768398` |
| `releases/windows/Codex-Pocket-Connector-0.9.22.2-Windows.zip` | 2970960 | `f076046454b3ceadd768089fd489fc4994fa2669f76572496539dd926fc2d091` |

项目 `.private/windows-repair-0.9.22.2/` 保存修改前副本、测试日志、受控前后对比及包校验记录。交付目录保留 `0.9.22.1` 和 `0.9.22.2`；原 `0.9.22` EXE、ZIP 转存到该私有目录的 `retained-0.9.22/`，可移回。

## 待完成的原场景验收

客户桌面必须确实提供可访问、且持有原对话的共享服务，或者仍提供可工作的旧 IPC。若两者均没有，原对话控制仍未解决；本次没有通过重启、另建对话或改变写入锁来冒充修复。

当前没有可用的 Windows 实机环境，未使用 PD/Parallels。因此 Windows 最终 EXE 的启动、原桌面对话发送、实时状态、停止及审批仍待原环境验收；没有据打包或受控测试宣布客户故障已修复。桌面专用工具、已经挂起的旧审批、Windows 原生删除与归档也尚未验证。没有性能提升结论。

现场先运行新版连接器，在电脑原来那条对话里从手机发送一条消息，检查是否进入同一对话并实时返回结果。若仍失败，只收集该时间段的两个连接日志文件；依次确认 `desktop.shared.ready`、`desktop.shared.thread.attached` 或相应失败事件，不需要发送整个配置目录或聊天内容。
