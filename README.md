<p align="center"><img src="design/brand/codex-pocket-logo.png" width="84" alt="Codex Pocket 标志"></p>
<h1 align="center">Codex Pocket</h1>
<p align="center"><strong>把电脑上的 Codex，装进口袋。</strong></p>
<p align="center">在安卓手机上查看项目、继续对话、处理审批，让任务在你自己的电脑上执行。</p>
<p align="center">
<a href="https://github.com/a110q/Codex-Pocket-Connector/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/a110q/Codex-Pocket-Connector?color=1677ff"></a>
<a href="LICENSE"><img alt="MIT" src="https://img.shields.io/badge/license-MIT-22a06b"></a>
<img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-22a06b">
<img alt="Windows 11" src="https://img.shields.io/badge/Windows-11-1677ff">
<img alt="macOS 13+" src="https://img.shields.io/badge/macOS-13%2B-555555">
</p>
<p align="center"><a href="#下载安装">下载安装</a> · <a href="#第一次使用">第一次使用</a> · <a href="docs/USER_GUIDE.md">使用手册</a> · <a href="docs/SELF_HOSTING.md">自建中继</a> · <a href="docs/DEVELOPMENT.md">源码构建</a></p>

![Android 0.9.33 的工作空间、执行时间线和账号管理](design/review/0.9.33/mobile.png)

> 独立社区项目，与 OpenAI 无隶属关系。需要先安装并登录官方 Codex 桌面应用。手机截图来自中文 Android 模拟器，项目、对话和账号均为隔离测试数据。

## 能做什么

| 在手机上 | 支持的操作 |
| --- | --- |
| 项目与对话 | 查看本地项目及其对话，搜索、新建、继续聊天，长按重命名、归档、恢复或删除 |
| [执行时间线](docs/USER_GUIDE.md#查看-codex-的执行过程) | 展开执行步骤，查看命令、工具调用和文件修改。电脑提供数据时会显示耗时和增删行数 |
| [工作空间](docs/USER_GUIDE.md#项目和对话) | 按项目整理对话，可切换电脑，按「全部」「运行中」「待我处理」「刚完成」筛选 |
| [终端审批](docs/USER_GUIDE.md#在手机上处理电脑的终端命令) | 点「待我处理」，核对发起电脑、工作目录和完整命令，允许一次或拒绝。系统权限弹窗仍需在电脑处理 |
| [连接与任务状态修复](docs/patch-0.9.9.1.md) | 0.9.9.1 修复首次确认丢失的恢复缺口，列表直接同步桌面运行状态，并保留连接诊断 |
| [桌面排队任务](docs/patch-0.9.8.2.md) | 支持查看等待自动发送的内容，队列变更同步、发送后去重 |
| 模型与权限 | 切换可用模型、推理强度、权限模式，处理命令、文件修改、目录/网络权限审批及常见 MCP 表单，停止任务 |
| [图片与文件发送](docs/USER_GUIDE.md#图片文件和网页) | 每条最多 4 个普通文件，支持断点恢复。单个文件默认 50 MB，管理员可在手机上输入自定义上限，例如 1024 MB |
| 多电脑任务提醒 | 前台切换电脑与后台运行时接收任务结果和审批提醒，点击打开对应电脑和对话 |
| [连接恢复](docs/patch-0.9.8.1.md) | 区分中继在线与 Codex 就绪，端到端加密心跳、自动恢复及发送回执检查 |
| [任务状态](docs/task-status.md) | 对话左侧显示运行、等待审批或输入；项目折叠后保留活动数量，前台自动刷新，无需开启通知 |
| 自建中继 | 电脑配置地址与公开证书，手机扫码切换服务，无需重新构建客户端 |
| [文件与网页](docs/USER_GUIDE.md#在手机上打开交付文件) | 在聊天里点文件名，查看 PDF、Word、Excel、PowerPoint、图片、文本和代码。可保存原件、交给其他应用打开，也可预览电脑本地网页 |
| [历史与命令结果展示](docs/patch-0.9.9.3.md) | 历史命令结果不再重复告警；向上自动分页；本地 HTML 交互预览；Markdown 表格按行列显示 |
| [检测更新](docs/patch-0.9.10.md) | 安卓与电脑连接器内检测、查看说明、下载校验；维护者的更新服务已上线，0.9.9.3 及更早版本需先手动安装新版 |
| 工作空间工具 | 文件树、搜索、@引用、Git 状态与红绿差异、审查、提交/推送；0.9.1 暂时移除手机草稿 PR 入口 |
| 技能、插件与任务 | 技能与插件管理、Pocket 定时任务、额度及 Token/上下文统计 |
| 多台电脑 | 保存多个配对并切换，按电脑隔离聊天缓存与草稿 |
| [联系我们](docs/patch-0.9.11.md) | 查看、放大、保存个人微信和微信群二维码；管理员维护联系方式与有效期 |
| [电脑在线状态](docs/patch-0.9.12.md) | 在线显示绿点，离线灰点，未知空心灰点；前台约 15 秒刷新 |
| 账号管理 | 一个 APK 按角色展示菜单；管理员审批、停用、续期、[删除账号](docs/account-deletion.md)、管理设备和查看安全提醒 |

[手机直接打开文档](design/review/0.9.36/direct.png) · [办公文件预览](design/review/0.9.36/office.png) · [PDF 和外部应用](design/review/0.9.34/pdf.png) · [上传设置](design/review/0.9.34/limits.png)

[手机审批实测](design/review/0.9.33/approval.png) · [设置与账号管理](design/review/0.9.33/settings.png) · [界面验收](design/QA.md)

![电脑连接器选择连接方式](design/review/0.9.25.2/mac-hover.png)

## 下载安装

**[0.9.38.3（构建号 103）](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.38.3) 已上线。** 请在手机和电脑连接器上分别点「检测更新」。在 Mac 连接器展开[离开电脑前准备](docs/USER_GUIDE.md#离开电脑前准备)，提前检查文件夹权限和跨端同步。手机能查看已关联的上传图片，重复打开时可复用原图。电脑独占原对话时，手机会区分「等待电脑接收」和任务运行中的排队。[升级截图与实测结果](docs/release-0.9.38.3.md)

清除应用数据、重装或换手机后，在「公网连接」中输入原账号和密码。若出现绑定冲突，点「恢复手机绑定」，在原手机验证过的电脑上确认；普通账号也可以申请管理员审批。[查看换绑步骤](docs/USER_GUIDE.md#清除应用数据重装或换手机后如何登录)

电脑升级时只需退出旧版连接器，再打开新版，**不用退出 Codex**。[查看校验值](docs/release-0.9.38.3.md#安装包校验值) · [下载校验文件](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/SHA256SUMS.txt)

| 平台 | 下载 | 使用方式 |
| --- | --- | --- |
| Android 10+ | [APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-0.9.38.3.apk) | 安装或升级；管理员和普通用户使用同一个包 |
| Windows 11 x64 | [EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-Connector-0.9.38.3-Windows.exe) · [ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-Connector-0.9.38.3-Windows.zip) | 直接运行 EXE；需要 WebView2 Runtime |
| macOS 13+ | [Mac APP 压缩包](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.38.3/Codex-Pocket-Connector-0.9.38.3-macOS.zip) | 解压得到 `.app`；支持 Apple Silicon / Intel。已打开的 Codex 可以保持运行 |

Mac 包尚未 Apple 公证，Windows EXE 尚未代码签名。请核对下载来源；如系统拦截，可使用系统提供的「仍要打开」或「更多信息」入口。Windows 版本仍需更多实机反馈。

## 第一次使用

![首次连接四步](docs/images/quick-start.png)

1. **准备电脑。** 安装并登录 [官方 Codex](https://chatgpt.com/codex)，再打开 Codex Pocket 电脑连接器。
2. **连接 Codex。** 按网络环境选择「局域网直连」「公网连接」或「自建中继」。自动识别失败时，在第二步手动选择 Codex 安装位置。连接成功后才能进入第三步。
3. **手机选择连接方式并扫码。** 默认公网先登录已批准账号。局域网与自建中继无需登录，直接扫码。自建中继在手机首页选择「自建中继 → 扫码配置服务」。
4. **电脑确认。** 在电脑允许这台手机。项目与对话加载后，即可从手机继续工作。

电脑端不需要填写聊天 ID，也不需要服务器 root 密码。使用期间保持电脑、Codex 和连接器运行。

### 局域网还是公网？

| | 局域网直连 | 公网远程 |
| --- | --- | --- |
| 场景 | 手机和电脑在同一 Wi-Fi / 局域网 | 手机流量、外出 Wi-Fi 等跨网络场景 |
| 公网中继 | 不需要 | 需要 |
| 账号审批 | 不需要 | 注册申请，由中继管理员批准 |
| 配对 | 手机扫码，电脑确认 | 手机扫码，电脑确认 |
| 地址 | 电脑私有 IPv4 地址 | 配置的 HTTPS 公网服务 |

**本仓库 Release 安装包预设维护者的公网服务。** 注册不等于批准，是否开放由管理员决定。仓库不提供默认管理员账号或密码。公开源码的部署配置以 `XX` 为示例，不包含维护者的实际配置。自建服务请看 [自建中继](docs/SELF_HOSTING.md)，电脑配置后手机扫码即可连接，无需重新构建客户端。

## 如何连接

![公网与局域网架构](docs/images/architecture.png)

手机提供操作界面，电脑连接器对接已安装 Codex 的 App Server 和桌面 IPC。任务、命令与文件操作在电脑执行。公网模式通过中继传输加密消息，局域网模式直接连接电脑。详细操作见 [使用手册](docs/USER_GUIDE.md)。

## 隐私与功能边界

- 使用 HTTPS / WSS、证书固定和 AES-256-GCM。中继可以看到账号、设备和连接元数据；任务内容按配对密钥加密传输。
- 手机配对与缓存加密保存。安装包包含公开连接配置，不包含服务器 root 密码、SSH 私钥、管理员密码或其他用户配对数据。
- 混淆和完整性检测增加篡改成本，无法保证禁止反编译或发现离线分析。
- 只同步可见事件与摘要，不读取隐藏推理。当前覆盖本机 Codex 项目与聊天；远程主机、ChatGPT Work 全量目录、完整终端及 OpenAI 专用身份验证/专用 MCP 控件尚未覆盖。Pocket 定时任务独立于官方任务，需连接器运行；用量取决于账号接口，缺失时显示原因。
- 网页预览不共享电脑浏览器 Cookie、标签或扩展。交付文件保存原件上限 100 MB，应用内预览和项目文件读取上限 50 MB，文本预览上限 512 KB。手机上传到电脑的普通文件上限单独设置。
- 断网后不自动重发结果不确定的操作。先恢复连接并核对任务，再决定是否重发。

**0.9.16.1** 修复 v13 会话和运行状态兼容、无关广播断连及 Windows 更新下载位置打开失败；更新页显示完整路径并保留已下载文件。225 项 Node 测试及真实 Mac v13 读取通过；Windows 仍待实机验收。详见 [更新说明](docs/patch-0.9.16.1.md) 与 [验证记录](docs/verification-0.9.16.1.md)。

**0.9.16** 新增任务完成蓝点，修复实时内容恢复、状态同步和中文长回复排版。详见 [更新说明](docs/patch-0.9.16.md) 与 [验证记录](docs/verification-0.9.16.md)。

**0.9.15.4** 修复独立电脑连接器的运行状态同步、历史缓存缺失后的分页恢复及确认问答排版。217 项 Node、33 项 Android JVM、20 个 Android 交互测试通过；Windows 仍待实机验收。详见 [更新说明](docs/patch-0.9.15.4.md) 与 [验证记录](docs/verification-0.9.15.4.md)。

**0.9.15.1** 新增手机回复图片、交付折叠和筛选滑动，按电脑可见项目清单同步移除结果。207 项 Node 测试通过，0.9.15 的 33 项 Android JVM 与 13 项相关交互回归通过；Windows 仍待实机验收。详见 [更新说明](docs/patch-0.9.15.1.md) 与 [验证记录](docs/verification-0.9.15.1.md)。

**0.9.14.1** 修复安卓首次安装来源授权导致进程结束后重复下载的问题，已下载安装包可离线恢复。详见 [更新说明](docs/patch-0.9.14.1.md) 与 [验证记录](docs/verification-0.9.14.1.md)。

**0.9.14** 新增用户自选的自动更新提示，包含手机界面、运行状态筛选、执行摘要和交付文件展示改进。详见 [更新说明](docs/patch-0.9.14.md) 与 [验证记录](docs/verification-0.9.14.md)。

![发现新版本后由用户决定更新](design/review/0.9.14/desktop-update-prompt.png)

**0.9.12.1** 申请账号时实时提示密码需要 10–128 个字符及当前长度，提交时明确说明原因；保留超长输入供修改，不发送无效申请。包含联系方式、在线绿点、检测更新，以及历史分页、本地 HTML 和 Markdown 表格修复。198 项 Node、26 项 Android 单元测试及相关界面回归通过；Windows 仍待实机连接验收。详见 [更新说明](docs/patch-0.9.12.1.md) 与 [验证记录](docs/verification-0.9.12.1.md)。

**0.9.9.1** 更新手机界面与桌面排队消息同步；列表读取桌面实际运行状态，前台约每 5 秒刷新。首次连接主动确认并在同一连接内重试，增加恢复后可查看的连接诊断。184 项 Node、21 项 Android JVM 测试，以及连接、状态和诊断界面 28 项模拟器回归通过；正式 APK 覆盖安装和冷启动通过。Windows 11 仍待实机连接验收。详见 [修复说明](docs/patch-0.9.9.1.md)、[界面说明](docs/ui-0.9.9.md) 与 [验证记录](docs/verification-0.9.9.1.md)。

![新版手机聊天界面](design/review/0.9.9/native-chat.png)

**0.9.8.1** 改进手机与电脑连接恢复、持续显示运行状态，新增执行过程折叠，并补充管理员删除账号。连接与状态 43 项、界面 25 项模拟器回归通过，另有 170 项 Node、21 项 Android JVM 测试通过；Windows 11 仍待实机验收。详见 [更新说明](docs/patch-0.9.8.1.md) 与 [验证记录](docs/verification-0.9.8.1.md)。

![执行过程默认折叠，展开查看完整工具记录](design/review/0.9.8.1/tool-process-comparison.png)

**0.9.8** 修复大历史快照处理、增量同步和重复读取，减少发送前等待；Android 支持桌面同步重启后接收新的版本序列。详见 [更新说明](docs/patch-0.9.8.md) 与 [验收记录](docs/verification-0.9.8.md)。

**0.9.6** 统一电脑连接器与 Android 界面，完善浅色/深色主题、连接卡片、电脑切换、项目列表和聊天输入反馈。已验证原生界面及 360dp 小屏键盘布局。详见 [更新说明](docs/patch-0.9.6.md)、[验收记录](docs/verification-0.9.6.md) 与 [实际截图](design/review/0.9.6/)。

**0.9.5** 为网页转发增加可协商压缩，减少大型脚本经过公网时的流量；显示下载进度，持续下载不会再被固定 30 秒超时中断，刷新会重建连接。详见 [更新说明](docs/patch-0.9.5.md) 与 [验收记录](docs/verification-0.9.5.md)。

**0.9.3** 修复重复连接实例相互抢占导致的反复重连，并区分授权失效和临时断网；缩小聊天中的断线与待确认提示，键盘弹出时仍可编辑草稿。详见 [更新说明](docs/patch-0.9.3.md) 与 [验收记录](docs/verification-0.9.3.md)。

**0.9.2** 支持点击顶部电脑名称下拉切换、给电脑设置易识别的名称；修复切后台或重连后发送一直等待确认的问题，自动查询操作结果而不重发。同时修复电脑移除后 `Unauthorized` 导致无法改绑账号。详见 [更新说明](docs/patch-0.9.2.md) 与 [验收记录](docs/verification-0.9.2.md)。

**0.9.1** 重做紧凑工具页，隐藏无效授权和受限操作，并补齐前台与后台多电脑任务提醒。电脑和手机均建议更新；中继无需升级。提醒需开启通知与后台运行权限，强行停止 App 后不会继续提醒。详见 [更新说明](docs/patch-0.9.1.md) 与 [验收记录](docs/verification-0.9.1.md)。Windows 11 仍待实机验收。

## 开发与自建

```sh
git clone https://github.com/a110q/Codex-Pocket-Connector.git
cd Codex-Pocket-Connector
npm ci
npm test
```

[项目目录](docs/DEVELOPMENT.md#目录) · [连接器与中继源码](src/) · [产品说明](docs/PRODUCT.md) · [设计规范](design/DESIGN.md)

- [源码构建](docs/DEVELOPMENT.md)：三端构建、自有签名与测试。
- [自建 HTTPS 中继](docs/SELF_HOSTING.md)：证书、环境变量、管理员初始化和客户端配置。
- [安全反馈](SECURITY.md)：反馈前移除密码、Token、完整二维码和个人对话。

## 反馈与贡献

欢迎通过 [Issues](https://github.com/a110q/Codex-Pocket-Connector/issues) 反馈。请注明版本、手机与电脑系统、连接方式、复现步骤，并提供脱敏截图或日志。提交前运行相关测试；界面改动建议附上使用虚构数据的截图。

连接故障的服务器查询方法及电脑日志位置见 [连接诊断](docs/connection-diagnostics.md)。

## 许可证

沿用 [MIT License](LICENSE)。第三方组件遵循各自许可证，见 [第三方说明](THIRD_PARTY_NOTICES.md)。品牌图由维护者提供，不代表 OpenAI 官方产品。
