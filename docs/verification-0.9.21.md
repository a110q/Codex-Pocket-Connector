# 0.9.21 / build 67 验证记录

日期：2026-12-01。范围是电脑连接器 HTML、Android Compose 界面与既有功能回归。使用本地隔离服务和测试数据库，没有操作线上账号或设备。

## 构建与测试

| 项目 | 结果 | 入口 |
| --- | --- | --- |
| Node 测试 | 270 通过，0 失败 | `npm test` |
| Android JVM 单元测试 | 33 通过，0 失败 | `:app:testDebugUnitTest` |
| Android 调试应用、测试 APK | 编译成功并安装到模拟器 | `:app:assembleDebug :app:assembleDebugAndroidTest` |
| Android 界面、布局、连接操作 | 35 通过 | `UiRedesignTest`、`PocketLayoutTest`、`ConnectionFlowTest` |
| 账号恢复、设备管理及连接入口 | 4 通过 | `AccountRecoveryTest`、`AccountFlowTest#connectionChoicesAndWorkspaceSettingsKeepSelfHostingReachable` |
| 320dp 窄屏、大字体 | 3 通过 | 两项大字体操作和一项连接入口测试 |
| 电脑内嵌 JavaScript | 语法检查通过 | 提取 `connector.html` 内脚本后执行 `node --check` |
| 本轮修改文件 | 差异格式检查通过 | `git diff --check`，只指定本轮修改文件 |

Android 原生操作共执行 42 次测试；其中 3 次是在窄屏条件下重复关键操作，不将它们描述为 42 个不同用例。

构建前在同一 shell 设置项目 JDK 17 与 Maven 路径，实际运行 `java -version`、`mvn -version` 核实工具链。构建命令：

```sh
./android/gradlew -p android :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
```

常规原生测试命令：

```sh
adb -s emulator-5554 shell am instrument -w -r \
  -e class dev.codexpocket.app.UiRedesignTest,dev.codexpocket.app.PocketLayoutTest,dev.codexpocket.app.ConnectionFlowTest \
  dev.codexpocket.app.test/androidx.test.runner.AndroidJUnitRunner
```

账号操作通过隔离中继的 TLS 接口进行。测试配置位于私有目录，不在文档中列出连接令牌或测试登录资料。界面排版测试使用本地场景数据，不能据此推断生产 Codex 任务执行或真实客户网络状态。

## 实际界面与数据检查

电脑使用真实 ego 浏览器检查 1280×900 的浅色、深色，以及 360×800 的账号列表、解绑确认和无效中继地址。窄屏没有页面级横向溢出，确认框可操作，Esc 取消保留绑定。

通过界面确认解除当前电脑绑定后，再点击刷新，列表仍为空且提示旧绑定失效。随后只读查询隔离 SQLite，确认当前电脑已解绑、另一台电脑仍绑定、账号仍存在，并记录了解绑事件。结果保存在私有目录的 `binding-readback.json`。

Android 使用 `re34` 模拟器，常规尺寸 1080×2400 / density 420；窄屏使用 960×2000 / density 480，即 320dp 宽。大字体用例通过 Compose 测试环境调整字体比例。检查了项目搜索、过滤、分组、长文本、浅深色、发送、审批、文件预览、配置保存后重读、连接入口、错误和空状态。输入框测试验证了多行输入及发送按钮可达；部分截图中的系统输入法未完整绘制，因此截图本身不作为完整软键盘视觉验收证据。

原生首页截图来自 Compose 测试 Activity；系统栏颜色不作为正式 MainActivity 窗口的最终验收结果。所有截图均为真实运行捕获，没有用设计稿替代运行效果。

## 视觉检查

HTML 静态检测执行一次，报告一个 `broken-image` 候选项，指向初始无 `src` 的二维码图片。独立复核确认图片初始隐藏，取得真实配对结果后先设置 `src` 再显示，失败时保持隐藏并给出文字提示，因此不判定为缺陷。原生 Compose 不使用 HTML 检测器。

独立视觉复核结论为 `ship`：查看了参考图和 16 张指定运行截图，未提出必须修复项。当前工具没有命名的专用复核角色，由不继承主任务历史的通用代理执行同等检查。结论仅适用于这些浏览器与 Android 截图和本轮源码；不代表 Windows 实机或正式安装包验收。详见 `design/review/0.9.21/finish-review.md`。

设计文档已由独立文档代理按实际代码和截图保存为当时的根目录 `DESIGN.md`（现为[设计规范](../design/DESIGN.md)） 及 `.impeccable/design.json`，记录亮暗色与 Web / Android 的单位差异。YAML、JSON、章节顺序和 token 引用检查通过；主任务再次核对了文档和 JSON 解析。

解除绑定截图仍保留前一次中继地址错误，因此只用它证明解除后刷新读回的结果，不宣称页面上所有错误都已消除。原有 87 个电脑界面元素 ID 均保留，内嵌脚本只修改了无效地址的中文说明。

## 运行资源与证据

最终截图位于 `design/review/0.9.21/`。修改前副本、本轮差异、构建和测试日志位于 `.private/dsh-ui-0.9.21/`，不随安装包分发。

窄屏验证后已将模拟器恢复到原始尺寸和密度；再次确认系统字体比例原值为 `null`、语言为 `zh-CN`、夜间模式为关闭，未猜测写入这些设置。核对本轮测试服务的精确进程、工作目录和端口后关闭服务，隔离数据库目录已由测试夹具清理，两个测试监听端口均已关闭，ADB 没有残留端口转发。浏览器测试空间已结束；核对模拟器为本轮启动的 `re34` 后关闭。清理结果保存在私有目录 `cleanup.json`。

## 未执行或未验证

- 未制作正式签名发行包，未发布 GitHub、未部署线上服务。
- 未验收 Windows 实机、macOS 最终安装包或用户 Android 实机；浏览器和模拟器结果不能替代这些验收。
- 未进行平板、横屏或全套系统键盘视觉验收。
- 未开展 Rust 迁移、生产数据库迁移或客户数据清理。

全仓差异检查曾发现既有 `desktop/windows/webview2/LICENSE.txt` 的尾随空白；不属于本轮改动，未顺手修改。
