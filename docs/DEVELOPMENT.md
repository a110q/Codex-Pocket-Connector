# 源码构建

公开源码不含维护者实际公网配置、签名私钥和管理员账号。`config/` 模板使用 `XX`，需要先替换为自己的配置。

## 环境

- Node.js >= 22.13，运行 `npm ci` 安装锁定依赖。
- Android：Android Studio、JDK 17+、SDK Platform 37 / Build Tools 37；建议使用 Android Studio 自带 JBR。
- macOS：macOS 主机与 Xcode Command Line Tools，生成 Apple Silicon / Intel 通用应用。
- Windows：Zig x64 交叉编译工具链，通过 `POCKET_ZIG` 指定；打包需要 `zip` 命令，可使用 macOS / Linux 或配置好工具的 Windows 环境。

## 客户端配置

先 [部署中继](SELF_HOSTING.md)，再生成客户端公开配置：

```sh
node scripts/configure-server.mjs \
  --relay https://XX:24443 \
  --cert /absolute/path/to/cert.pem
```

`XX` 是自己的域名或 IP。`--cert` 只能读取服务器**公开证书**，不能使用私钥。生成文件已被 `.gitignore` 排除：

| 位置 | 用途 |
| --- | --- |
| `.private/client-defaults.json` | 桌面打包使用的中继地址、公开证书及指纹 |
| `connector-defaults.json` | 从源码运行连接器时的同类配置 |
| `android/app/src/main/assets/server.json` | APK 内置地址、证书固定指纹、可选 APK 签名指纹 |

真实配置请勿强行 `git add -f`。本机已有的 `.private/companion.json` 可能含设备身份和配对密钥，不能用它作为公开模板。

## Android

```sh
./scripts/build-android.sh debug
```

Release 使用自己的签名。参考 `config/android-signing.properties.example` 创建 `.private/android-signing.properties`；将 keystore 放到 `.private/android-release.jks`。Gradle 当前使用别名 `codex-pocket`，密码从私密 properties 读取。

```sh
./scripts/build-android.sh release
```

输出位于 `releases/android/`。自己的签名无法覆盖维护者 APK。需要签名异常检测时，取得自己 APK 的 SHA-256 签名证书指纹后，用配置脚本的 `--signing-sha256 <64位十六进制指纹>` 参数更新，再构建一次，并在中继环境变量配置相同指纹。

### 0.9.36.2 Windows 商店更新恢复

Windows 连接器从当前用户的商店注册信息核对应用名和发布者。仅在唯一匹配时跟随安装目录变化。旧配置可以从标准 WindowsApps 路径识别同一应用。启动时先验证命令行程序版本，完成初始化后再原子保存位置。普通手动路径不跨安装迁移。已有对话和代理使用已确认的程序，发送过程中不重新选应用。

连接器会检测原程序消失的情况，并定期核对仍保留旧目录的更新。连接空闲时只重连连接器持有的目录服务和代理。保留独立的对话进程与手机连接，恢复后用原操作编号查询回执。手机接收的安装状态仅含固定类别，诊断日志不记录安装路径。可运行 `node --test test/windows-codex.test.mjs test/windows-recovery.test.mjs test/connection-readiness.test.mjs` 回归。Windows 检查还会在 PowerShell 中模拟当前用户的商店注册表项。

### 0.9.38.2 原对话控制、归档与连接恢复

Mac 上的 `lsappinfo` 可能返回多行进程报告。解析唯一的进程编号后，对多行报告另查同一用户和已选应用内的主程序路径。识别到应用正在运行只满足排队条件之一。实时控制还要找到原对话对应的写入方。

发送和保存设置都可以通过已验证的 Mac 共享连接恢复空闲原对话。核对同一连接、对话编号、记录路径和工作目录后再提交。停止只交给已有写入方，须核对正在运行的任务编号。审批仍按对话、请求、内容版本和对应连接处理。电脑独占时的消息队列仅传递输入，不能用来改权限、切模型或代替审批。

设置只针对原对话。连接器拒绝旧版的 `thread.settings.fork` 请求。共享控制下，服务支持时可在当前任务的下一步调整模型和推理，权限从下条消息生效。归档遇到运行中任务或审批时等待，完成后再核对归档状态。见[原对话验证](research/2026-12-31-original-thread-control.md)。

长对话同步分批处理。心跳重试时可在当前通道用独立编号确认连接，保留原来的超时期限。普通 HTTP 请求按两端能力合并首读，旧端继续使用原协议。见[连接与网页复测](research/2026-12-31-connection-preview.md)。

### 0.9.36.1 对话设置与发送确认

Android 按已配对电脑和对话分别保存设置请求。升级时把旧的 `thread.settings.update` 从通用待确认记录迁出，不改动消息和审批。只把用户改过的字段发给电脑。断线后用原编号和参数查询 `command.status`，单次核对最多查询四次，随后重新读取当前对话。切换电脑或对话后，旧回调不能关闭新面板。明确拒绝和结果不明分别显示，均不自动重放。

电脑端仅在能证明写入前拒绝时返回未提交。丢失设置回执时，只对不涉及权限的模型和推理强度请求核对实时状态。Mac 已连上跨端同步时仍须确认原对话的写入方，Windows 核对所选安装、用户、登录会话和图形窗口。重新核对队列时按原消息编号去重，桌面未核实或对话位置改变时保留草稿。无需改动公网中继或数据库结构。

### 0.9.36 已配对手机直开文档

手机收到握手能力 `file.directOpen` 后，只有点击助手消息中的本机文件链接才会发送 `file.resolve` 的 `access: "open"`。被动图片解析只用 `check`。连接器每次重新读取当前对话，确认连接、主机、对话和助手的精确链接，再检查普通文档的格式、真实路径和大小。只为当前文件版本返回只读标识。换电脑、断线或文件变化后，原标识失效。

较旧的客户端继续使用下面的确认流程。同一连接中，尚在确认或已被拒绝的申请不会自动转为允许。手机不能替电脑提交审批决定。预览上限 50 MB，保存上限 100 MB，上传设置独立生效。无需变更中继和数据库。

### 0.9.35 跨目录文档确认

手机通过 `file.resolve` 的 `check`、`request`、`poll`、`cancel` 查询、申请、等待和撤回。当前项目按原有授权处理。其他目录仅接受本机助手正文中直接给出的文档链接或用途为 `output` 的文件引用。保留 Windows 盘符和原始文件名，Markdown 目标只解码一次。代码示例、用户文本和手机单独给出的路径不能生成授权。

只有经认证的本地管理接口可以允许或拒绝。请求有效期 120 秒。允许后再次核对对话链接、真实路径和文件版本，读取前后复核文件信息。断开连接时清除授权。历史交付列表不会恢复跨目录授权。中继和数据库无需改动。文件预览及保存上限沿用 0.9.34。

### 0.9.34 文件上传与交付

账号服务启动时按需创建 `upload_settings`。无配置行时读取 50 MB、版本 0。仅当前已绑定手机的有效管理员可以向 `POST /api/admin/upload-settings` 提交 `{}` 读取，或提交 `{maxFileMB, revision}` 保存。配置和操作记录在同一事务提交，版本冲突返回 409。账号刷新、管理员保存和在线电脑通知均带版本号，避免较慢的旧响应回退已确认的上限。

手机、电脑和数据库使用正整数 MB，取值范围为 1 到 2,147,483,647。1 MB 按 1,048,576 字节计算。技术范围不代表设备有足够空间。中继只向受管电脑发送配置，电脑将有效值放入加密握手或 `file.upload.limit` 事件。免账号连接保持默认值。旧手机或旧电脑仍可能限制在 50 MB，升级两端后再验证自定义上限。

普通文件保持每条 4 个、每个分片最多 192 KiB。电脑同时最多保留 12 个未完成上传，未完成文件总额取 200 MB 和单文件上限中较大者。接收、续传、校验和提交都检查限额。手机以 64 位字节偏移读写，电脑流式校验原件，取消未完成上传会释放该项预留。

聊天中的 `codex-file-citation` 只识别助手输出。沿用电脑现有的项目和当前会话授权，不能凭一段路径读取任意文件。交付文件最大 100 MB，内置预览及项目文件读取最大 50 MB。Android 通过 `PdfRenderer` 逐页显示 PDF。Office 预览只读选定压缩包内的文档内容，累计读取 XML 最多 6 MB，最多展示 32 节、500 行、40 列、6,000 个单元格和 12 万正文字符。公式取保存结果，忽略外部文档链接。原件写入系统下载目录后才可交给用户选择的其他应用，仅授予该文件的临时读取权限。

### 0.9.33 手机端导读

界面代码位于 `android/app/src/main/java/dev/codexpocket/app/`，实际操作路径见[使用手册](USER_GUIDE.md#项目和对话)。

| 从哪里开始 | 相关代码与行为 |
| --- | --- |
| 首页与电脑切换 | `MainActivity.kt` 的 `PocketApp` 负责导航。`PocketWorkspace.kt` 的 `DirectoryTopBar` 在「项目」顶栏放置当前电脑选择器。`WorkspaceNavigation` 在「项目」和「动态」页提供「项目」「动态」「工具」「设置」四个入口，键盘打开时隐藏。工具打开目录，电脑管理另由「管理电脑与名称」进入。 |
| 搜索与任务动态 | `WorkspaceDirectoryUi.kt` 提供放大镜和筛选栏。`WorkspaceScreen.kt` 的 `ThreadList` 在点搜索后才显示并聚焦输入框。项目和动态使用独立搜索词。动态的「全部」按 `threadActivity` 的 `actionable` 筛选，「刚完成」单独取最近 24 小时的完成记录。 |
| 执行时间线 | `ChatScreen` 配合 `TranscriptBlocks.kt` 将同一轮连续的 `tool`、`summary` 记录分组。`ExecutionTimeline.kt` 显示整组状态和可展开的步骤详情。搜索定位到组内记录时展开该组。 |
| 命令审批 | `CommandApproval.kt` 显示当前请求和详情。`PocketModel.canRespond` 校验请求是否仍可答复，`ExtendedApprovals.kt` 解析可用决定。手机随决定带回电脑提供的 `requestVersion`，连接器核对请求版本。历史执行记录和单独的等待状态都不能用于授权。 |
| 设置和后台 | `UtilityScreens.kt` 组织连接、任务通知和外观，`AccountScreens.kt` 与 `AdminToolbar.kt` 处理账号列表和筛选。管理员的「用户中心」默认显示全部账号，「管理中心」默认显示待审批。测试返回时要区分设置入口和管理通知入口。 |

消息时间经 `src/desktop-adapter.mjs` 的 `normalizeSnapshot` 和 `src/history.mjs` 的历史分页传到手机。`messages[].createdAt` 是该条记录的 Unix 时间戳，`durationMs` 是该步的非负耗时，两者均为整数毫秒。零耗时有效。缺少单条记录的时间或耗时时省略对应字段，不从整轮、相邻消息或本机时间推算。

## macOS

```sh
npm run package:mac -- --config .private/client-defaults.json
```

输出 `releases/mac/Codex-Pocket-Connector-<版本>.app`。默认临时签名，公开发行可自行添加 Developer ID 签名和公证。

## Windows

```sh
export POCKET_ZIG=/absolute/path/to/zig
npm run package:windows -- --config .private/client-defaults.json
```

PowerShell 使用 `$env:POCKET_ZIG = 'C:\Tools\zig\zig.exe'`。输出带版本号的单文件 EXE 和便携 ZIP，运行依赖官方 Codex 和 WebView2 Runtime。

`0.9.22.2` 本地测试包通过所选官方 CLI 的 `app-server proxy` 尝试连接同一 `CODEX_HOME` 下已运行的共享服务。只有 `thread/loaded/list` 包含原对话，且加入后返回同一对话 ID，才通过它发送、停止或修改设置；旧版桌面 IPC 仍作为兼容路径。连接器不为此启动共享服务，也不重启桌面。共享对话与连接器独立创建的对话分开记录，关闭代理客户端不会关闭桌面的服务。Windows 原生连接与客户原场景仍待验收，见 [修复与验证记录](patch-0.9.22.2.md)。

## 测试

```sh
npm test
cd android
./gradlew :app:testDebugUnitTest :app:lintRelease
```

`androidTest` 内部分仪器测试需要模拟器和隔离中继夹具，不应连接正式服务。编译、单元测试和静态检查不等于实机交互验收。

Node 测试包含真实 TLS / WebSocket 与加密传输、图片/文件分片和断点恢复、权限范围验证与 MCP 表单、后台提醒状态转换、自建服务验证与身份隔离、消息去重、回执核对和配对取消。

安卓不依赖外部夹具的仪器测试可以单独运行：

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.codexpocket.app.PairingImagesTest,dev.codexpocket.app.ConnectionRecoveryTest
```

账号与服务切换测试需先在项目根目录运行 `node test/support/account-ui-server.mjs`。它会创建临时中继及虚构桌面，并把连接资料保存在 `.private/account-ui-fixture.json`；不要发布该文件。模拟器使用 `adb reverse` 转发夹具端口。`AccountFlowTest` 需要 `accountRelay`、`accountPin`、`accountDevice`、`lanPairing`、`lanDesktop`、`cloudPairing`、`cloudDesktop` 仪器参数；`ServiceRoutingTest` 需要 `servicePairing`。均从夹具文件读取，勿放入公开日志。

`SelfHostingFlowTest` 会真正发送图片与文字，只能在明确授权的专用测试会话中运行。先按自建文档启动独立 Docker 中继、初始化测试管理员并连接测试电脑，再提供 `selfRelay`、`selfPin`、`selfUsername`、`selfPassword`、`selfPairing`、`selfDesktop`、`selfThread` 参数。不得使用其他人的账号或工作会话。已执行的流程和环境边界见 [0.7.7 验收记录](verification-0.7.7.md)。

### 工作空间、时间线与后台回归

从项目根目录运行时间字段测试，覆盖桌面记录转换、近期消息、历史分页与搜索定位。

```sh
node --test --test-name-pattern='message timing' test/desktop-adapter.test.mjs test/history.test.mjs
```

在独立 Android 模拟器上按上面的 `class` 参数选择 `dev.codexpocket.app` 包内的测试。使用隔离的应用数据，避免覆盖日常使用的配对资料。

- `UiRedesignTest` 覆盖首页、筛选与搜索、待处理定位、执行记录和审批。`CommandApprovalTest` 检查长命令读到末尾才能允许、拒绝入口、缺少内容、请求替换和切换电脑。
- `SettingsLayoutTest` 检查窄屏大字和深浅外观。`SettingsAdminFlowTest` 从设置进入两种管理入口并返回。`AdminUsersTest` 检查五个分类、搜索与筛选、失败后保留输入和回读。

### 文件联动测试

仅在未登录公网账号的独立调试模拟器执行。以下夹具启动后在本机监听，返回 `relayPort` 和 `fixturePath`。用 `adb reverse tcp:<端口> tcp:<端口>` 将设备指回测试服务。将夹具 JSON 安全复制到指定的应用私有路径。文件含临时配对资料，不能打印或提交。每轮启用新夹具，结束时关闭该服务及对应转发。

- `node test/support/upload-settings-ui-server.mjs` 对应 `files/qa-upload-<端口>.json`。运行 `UploadSettingsIntegrationTest` 时传 `uploadFixturePort=<端口>`。默认手输 512 MB 并实传 201 MB。用 `UPLOAD_FILE_MB=51` 启动并传 `uploadFileMB=51` 可复测快捷 100 MB。两项均设为 `1024` 可验证 1 GB 的上限边界，先确认两端磁盘空间。核对普通用户 403、在线同步、电脑收到一次且内容相同、降额拦截和草稿保留，最后回读测试库 50 MB 与版本 3。
- `OFFICE_FIXTURES=1 node test/support/file-view-ui-server.mjs` 对应 `files/qa-view-<端口>.json`。生成样本需要 Python 3.9 以上、openpyxl 和 python-pptx。运行 `FileViewIntegrationTest` 时传 `viewFixturePort=<端口>`。检查中文文件引用、PDF 翻页、工作表切换、幻灯片和下载原件摘要。可单独运行 PDF 方法并传 `launchViewer=true` 调用系统阅读器。未启用 Office 样本时办公文档用例不会执行。
- 另跑 `OfficePreviewTest`、`FileCitationUiTest`、`SettingsAdminFlowTest` 和 Node 的 `test/accounts.test.mjs`、`test/file-uploads.test.mjs`、`test/upload-policy.test.mjs`、`test/file-links.test.mjs`。无夹具的跳过结果不计入联动验收。

### 终端审批联动

在独立模拟器中测试手机与本机连接器之间的完整回执流程。夹具只监听本机回环地址，模拟 Windows 共享桌面发来的审批事件。此项不能替代 Windows 实机和用户原对话的验收。

1. 从项目根目录运行 `node test/support/terminal-approval-ui-server.mjs`，等待 `TERMINAL_APPROVAL_READY`。记下 `relayPort`、`fixturePath` 和 `resultsPath`，以下用 `<端口>` 表示该次启动的 `relayPort`。
2. 用 `adb reverse tcp:<端口> tcp:<端口>` 转发到本机。将 `fixturePath` 指向的文件放入调试应用私有目录的 `files/qa-terminal-approval-<端口>.json`。该文件含一次性配对资料，勿打印、提交或放进发布包。
3. 运行 `dev.codexpocket.app.TerminalApprovalIntegrationTest` 时传入仪器参数 `terminalFixturePort=<端口>`。未传参数时该测试会跳过，须确认 `allowAndDeclineThroughConnectorThenReopenBothThreads` 实际执行。
4. 核对两条原对话重新打开后均无待处理请求、最后一条消息分别为允许和拒绝的回执。还要检查 `resultsPath` 中的 `passed` 为 `true`。夹具要求两条请求都在 `thread/resume` 返回前送达、版本匹配、各收到一次对应决定并完成回读。

本版的界面、升级和终端回执检查见 [0.9.33 验收记录](../design/QA.md)。

## 跨端删除和归档验收

当独立 App Server 明确报告对话已有写入方时，连接器只会把操作交给**已经持有同一对话**的本地共享 App Server。连接器不会尝试接管写入锁，也不会仅隐藏手机列表项。请求回执丢失时，用原生接口核对结果，不重复提交删除。

macOS 连接器在「连接 Codex」和「配对手机」检查桌面状态。只有确认桌面进程或对应的 Codex 子进程已连接同一共享服务，才显示「跨端同步已连接」。桌面未启动时可点「开启跨端同步」；桌面已打开时保留现有进程。

0.9.25.5 的免重启路径仅处理原对话发送。实时连接不可用且原对话已有写入方或正在运行时，重新检查 Mac 桌面、对话 ID、记录路径、项目目录和输入条件。核对队列后用手机原请求 ID 调用 `thread/queue/add`，由原写入方消费；不调用 `thread/queue/start`，不转移写入锁。回执不明时只查记录和队列。读取历史时先读队列再按消息 ID 去重，`live` 仍按实际实时连接状态返回。详见[免重启验收](verification-0.9.25.5.md)。

验收使用独立的 `CODEX_HOME`、桌面用户目录和配对。由连接器管理接口打开真实 macOS 桌面；在隔离测试中额外指定独立桌面配置，不触及用户正在运行的实例。测试对话必须先出现在普通列表，并在提交操作时仍处于已加载状态。验收同时核对：

- 独立 App Server 拒绝写入，共享服务却能完成删除；桌面始终在线并收到 `thread/deleted`。
- 连接器返回 `verified: true`；原生读取找不到目标，普通与归档列表均无目标，其他对话不受影响。
- 归档时桌面收到 `thread/archived`，目标仅出现在归档列表；电脑端发起的归档也同步到安卓列表。

`SharedDesktopManagementTest` 通过 `isolatedSharedDesktop` 仪器参数接收一次性隔离对话及配对资料，通过 `adb reverse` 连接本机中继。只有隔离夹具才能运行此删除测试。默认的私有 stdio 连接不会自动切换；Windows 不直接使用此 Unix 套接字路径，`0.9.22.2` 为管理请求增加了官方 CLI 代理入口，但尚未用真实 Windows 验证占用时的删除，不应据此宣称该场景已修复。

## 目录

在仓库根目录运行 `npm ci` 和 `npm test`。中继入口为 `npm run relay`，电脑连接服务入口为 `npm run companion`。直接调用脚本时请使用 `node src/relay.mjs` 或 `node src/companion.mjs`。私有配置和本地数据仍从原来的位置读取。

[产品说明](PRODUCT.md) · [设计规范](../design/DESIGN.md) · [界面验收](../design/QA.md)

```text
android/                       安卓 Compose 客户端
desktop/                       macOS / Windows 原生启动器
scripts/                       配置、打包、管理员工具
test/                          Node 测试和隔离夹具
deploy/                        中继容器配置
config/                        公开默认配置和脱敏模板
design/                        设计规范、图标与界面验收
src/web/                       电脑连接器与本机管理页面
docs/                          使用、自建、开发文档
src/accounts.mjs               账号、权限和设备配额
src/relay.mjs                  HTTPS / WSS 中继
src/companion.mjs              电脑连接服务与加密消息处理
src/desktop-adapter.mjs        桌面 IPC 适配
src/standalone-adapter.mjs     Codex App Server 适配
src/history.mjs                消息分页、历史窗口与搜索定位
src/relay-profiles.mjs         自建中继校验与服务身份隔离
src/image-uploads.mjs          加密通道中的图片分片接收与校验
src/file-uploads.mjs           普通文件上传、校验与本地附件引用
src/approvals.mjs              审批版本、命令决定、目录和网络权限范围及 MCP 响应校验
.private/                      本机私密数据，禁止提交
releases/                      本地构建产物，只发布到 Release
```
