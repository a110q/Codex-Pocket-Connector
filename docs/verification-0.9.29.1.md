# Codex Pocket 0.9.29.1（89）发送回归验证

本记录区分发送流程联调、正式安装包检查和未验证的实机环境。

## 复现条件

手机以公网模式进入已有对话，电脑连接器在线，对话仅能定时读取。原 Codex 进程持有对话，连接器暂时无法通过共享服务或桌面通信接口把消息交给它。旧版 Windows 分支在 `thread/resume` 明确返回 `already has an active writer` 后拒绝发送，原对话和队列都没有新增消息，手机提示「桌面 Codex 本地连接已断开」。另外，电脑确认发送请求仍在处理时，旧版手机也会误显示「送达待核对」。

## 本轮结果

- `npm test`：394 项通过，无跳过。桌面识别、原对话校验、拒绝原因和回执可用 `node --test test/desktop-sharing.test.mjs test/shared-desktop-control.test.mjs test/connection-readiness.test.mjs` 单独复测。
- Android `:app:testDebugUnitTest`：37 项通过。Android 14 模拟器中文应用界面：13 项相关交互回归通过，包含发送处理中、明确拒绝后重新读取草稿、断线与回前台、回执丢失、切换电脑、相同正文主动发送两次。核心用例为 `ThreadStatusTest#pendingHistorySendShowsProcessingThenRestoresTheDraftOnConfirmedRefusal`。
- 隔离联调：Android 聊天页实际输入并点发送，经本地加密中继、配对鉴权和连接器进入已有的 Codex CLI 0.178.0 对话，模型由本地服务固定回复。Windows、Mac 两条分支分别点一次发送，均只写一次队列。读回同一条对话，新增一条用户消息和一条回复，消息标识一致，队列已清空，原进程未变，手机只显示一次。另测首次无法确认桌面应用时明确拒绝，用户手动再点一次才入队，两次点击总共写入一次。

两条分支均在 Mac 上运行，桌面应用存活检查使用隔离进程，Windows 进程识别只测了命令构造及模拟输出。未在 Windows 实机、生产中继或用户真实对话中验收。旧手机的 `chat.send.rejected` 没有具体拒绝原因，不能据此判定不同现场都是同一原因。新版对于原对话控制相关的明确拒绝，记录限定的原因和平台标签，不记录正文和本机路径。

## 正式包检查

- Android 签名与 0.9.29 一致。Android 14 只读模拟器先安装并启动正式版 0.9.29（88），再原地升级到 0.9.29.1（89），冷启动正常，中文连接页显示新版号。发送交互回归和隔离联调使用调试包。
- macOS 双架构应用通过本地签名检查，在隔离状态下启动，读取状态时合法授权成功、未授权请求被拒绝，检测更新成功。未做 Apple 公证。
- Windows x64 单文件 EXE 和免安装 ZIP 已生成，核验了打包目录的 940 项文件及 ZIP 完整性。未签名，未在 Windows 实机上运行。
