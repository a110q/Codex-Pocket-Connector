# 0.9.26（84）界面验收

本文记录发版前的本地验收。上游实现与各平台降级方式见 [设计规范](../design/DESIGN.md) 和 [第三方许可](../THIRD_PARTY_NOTICES.md)。本次不改变连接协议、消息发送或权限范围。

## Android

- 中文 Android 14 隔离模拟器：安装并启动 `0.9.25.6`，以 `adb install -r` 升级到 `0.9.26` 后启动成功。复查包管理器的首次安装时间未变，版本号为 `0.9.26`、版本代码为 `84`。在正式包中点进局域网直连，再点返回，回到首页。[首页](../design/review/0.9.26/android-release-home.png) · [直连](../design/review/0.9.26/android-release-lan.png)
- `:app:testDebugUnitTest` 通过。最终调试包以 `AndroidJUnitRunner` 运行 `ConnectionFlowTest`、`UiRedesignTest`、`PocketLayoutTest`，共 46 项通过。包含工作空间筛选和搜索、会话记录、模型及权限保存再读、审批、预览、主题和键盘布局。聊天测试点击发送并检查隔离测试端收到的请求正文，不代表生产账号或真实手机与电脑的端到端验收。
- 另在 320 × 640dp、1.5 倍字号、夜间模式检查连接页、长项目名、滑动筛选及多行输入，不重复计入 46 项。输入框单行提示已与发送按钮居中对齐。[双主题及聊天](../design/review/0.9.26/android-overview.png) · [键盘](../design/review/0.9.26/10-multiline-keyboard-final.png) · [重新打开设置](../design/review/0.9.26/09-settings-reopen-final.png)

## 电脑连接器

- `npm test`：359 项通过，0 失败、0 跳过。含本地注入脚本与内容安全策略摘要匹配、弹簧反向回弹、折射方向及无法创建画布时的降级。
- Chromium 使用隔离的本地连接器，检查 1100、720 和 320 像素宽度，包含暗色、减少动态、账号未绑定、自建中继长地址错误。最终构建对应源码复查横向和纵向步骤切换：底片位置与活动项相符，减少动态时退回静态选中底色，页面没有横向溢出。[窄屏深色](../design/review/0.9.26/desktop-320-dark.png)
- macOS 中文界面启动最终 `.app`，在真实窗口从[第一步](../design/review/0.9.26/mac-final.png)点到[第二步](../design/review/0.9.26/mac-step-2.png)。选中底片首帧和切换后均可见。没有点击连接或重启正在运行的 Codex。`codesign --verify --deep --strict` 通过，使用本地临时签名，未做 Apple 公证。
- 核对 Mac、Windows ZIP、EXE 内嵌包的连接页、配对页、光学脚本和许可说明与源码摘要相同。ZIP、APK 压缩完整性通过，APK 内的许可与源文件一致。Windows 未签名，未在 Windows 上运行。

## 范围

本轮只使用本地隔离环境。Android 10 至 12 的降级渲染、用户实体手机、Windows WebView2、在线中继和真实配对未验证。页面截图用于检查视觉与交互，不代表生产连接结果。验收包独立存放，原有发布目录未清理。
