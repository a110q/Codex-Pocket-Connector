# 0.9.23 · 手机端优化第二批

日期：2026-12-11，上海时区。版本：`0.9.23`，Android build `74`。

本批完成独立代码块阅读优化；本地源码与 debug 测试构建已验证，未发布 GitHub、未更新线上服务。原有未提交改动保留，本批修改前副本在 `.private/mobile-batch2-20261211/baseline/`，差异与证据在 `design/review/2026-12-11-mobile-batch2/`。

## 用户操作后的变化

- 聊天回复和下载的 Markdown 文件中，独立代码块显示语言、行数、换行按钮及复制按钮。
- 默认自动换行；关闭换行后可左右滑动，不影响继续上下阅读。
- 长代码默认展示最多 12 个视觉行，可展开和收起。单条很长的源代码同样可展开。
- 复制的是该块全部已收到的代码，包含收起的部分、缩进、空行和末尾换行。复制回复仍取得整条原始 Markdown。
- 展开、换行选择不会因流式追加或代码滚出屏幕后重新显示而重置；切换另一条对话不串用状态。代码操作暂停自动追底。
- 保留现有液态玻璃导航；代码使用主题的实色阅读区域，亮暗模式均可用。

代码位置：新增 `MarkdownCodeBlock.kt`；在 `MarkdownTable.kt` 的 CommonMark 顶层节点拆分中增加代码类型；`MainActivity.kt`、`ChatComponents.kt` 连接阅读操作与聊天滚动；`PreviewPane.kt` 按文件隔离阅读选择。`package.json`、`package-lock.json` 的 npm 版本同步为 0.9.23，`pocketVersion=0.9.23`、`pocketBuild=74`；修改原 `DESIGN.md` 和 `.impeccable/design.json`，保留本批修改前副本。

参考前一轮 GitHub 评估中的 RikkaHub 代码阅读交互，采用本项目独立实现。未复制其组件源码，未增加运行依赖或替换现有 Markdown 引擎。

## 实际验证结果

工具链为 JDK 17.0.19，已运行 `java -version`、`mvn -version` 确认环境；实际编译使用项目 Gradle。中文 Android API 34 隔离模拟器，160dpi；通过真实 Compose 界面、系统剪贴板、加密测试连接和下载文件验证，不使用客户账号或线上会话。

| 检查 | 结果 | 证据 |
|---|---|---|
| debug APK 与 androidTest 构建 | 成功；安装后读取版本 0.9.23 / 74 | `build-final.log`、`evidence.json` |
| JVM 单测 | 33 项通过 | Gradle XML 摘要见 `evidence.json` |
| 版本排序与包布局 | 6 项通过，临时目录已清理并重新核对 | `version-tests.log` |
| 320×640dp 完整相关回归 | 22 项通过 | `final-320dp.log` |
| 360×800dp 代码阅读最终复验 | 3 项通过 | `final-360dp.log` |
| 393×852dp 代码、文件预览、搜索 | 5 项通过 | `final-393dp.log` |
| 640×360dp 代码组件 | 2 项通过 | `final-640x360.log` |
| 800×1280dp 代码组件与聊天流式更新 | 3 项通过 | `final-800x1280.log` |

320dp 的 22 项包含：7 项新代码解析和阅读测试、2 项真实界面/连接集成、3 项中文正文渲染、3 项 Markdown 图片、4 项历史与表格、3 项上一批搜索/交付/输入回归。其他尺寸是其中相关项目的复验，不重复计为新增用例。

关键证据：

1. 单块复制后重新读取系统剪贴板，逐字比较多个代码块、空块及整条回复；收起的 32 行代码也完整复制。
2. CommonMark 解析保留空行、缩进、引用链接、表格顺序和嵌套引用；反引号、波浪线、空代码、未闭合围栏均已验证。
3. 对真实代码区域执行横滑，读取实际 X 偏移；再执行纵滑，读取页面 Y 偏移，均确实移动。
4. 展开和换行选择经过流式追加、Compose 保存/恢复、Lazy 列表离屏重建后仍保持；另一个代码块和另一条对话不串用选择。
5. 隔离加密连接发送更新后，比较代码块屏幕位置，偏移小于 2px；新增文本确实到达模型。文件预览使用真实下载文件，并重新读取内容逐字比较。
6. 320/360/393dp 与横向/宽屏尺寸中检查长语言名、空块、亮暗及 1.5 倍 Compose 字体。复制、换行按钮尺寸至少 48dp，并比较完整坐标和可视边界。截图由 Android 原生窗口采集。

## 初轮失败与处理

- `regression-320dp.log` 中旧搜索测试过早读取系统键盘边界，13 项有 1 项失败。系统键盘动画不受 Compose 空闲状态控制；增加等待真实 IME 边界出现，原文字完整可见与按钮尺寸断言全部保留。最终同组及完整 22 项通过。
- `acceptance-393dp.log` 中长单行手势测试的后续正文在高屏下恰好放得下，不能要求它仍发生纵向滚动。将隔离测试正文从 12 段补足至 30 段，并先断言内容确实长于视口；保留真实横纵滑动断言。393dp、横向尺寸和宽屏原路径复验通过。
- 早期截图带有上一项复制测试留下的系统剪贴板浮层。只在实际修改过剪贴板的测试结束时恢复它，并单独采集无浮层截图；原截图保留但不作为最终视觉证据。正式截图清单见 `accepted-screenshots.json`。

以上测试调整没有放宽产品验收条件、增加故障重试或延迟真实业务操作。

## 复验方式

```sh
./android/gradlew -p android :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest --console=plain
node --test test/release-layout.test.mjs
```

安装 debug 与 androidTest APK 后，在隔离设备运行 `am instrument -w -r -e class '<scenarios-320dp.txt 中的类名与方法，以逗号连接>' dev.codexpocket.app.test/androidx.test.runner.AndroidJUnitRunner`。场景清单位于本批证据目录。测试会暂存并还原本地配置，不应在含真实客户账号的手机直接运行这些测试夹具。

## 边界与剩余工作

- 本次没有正式 release 打包、公开发布、生产数据库或线上服务操作。debug APK 位于 `android/app/build/outputs/apk/debug/app-debug.apk`。
- 独立顶层围栏/缩进代码块获得操作栏；列表和引用内部的代码保留原渲染，不包含独立操作栏；未增加语法高亮。
- 1.5 倍字体是 Compose 测试字体缩放。640×360dp 仅验代码组件；800×1280dp 是同一模拟器调整视口，不能等同于所有平板真机验收。
- 未验证客户 Android 真机、旧 Android 系统、TalkBack、Windows 或真实桌面 Codex。未做启动、内存、帧耗时或包体积的前后基准，不宣称性能提升。
- 后续批次尚未开始：聊天正文全文搜索、多电脑浏览状态、显示选项。完整历史搜索仍需电脑连接器支持，不能把只搜索已加载内容称为全文搜索。

本轮测试服务已按测试清理逻辑关闭并还原原配置。专用只读模拟器的关闭核对记录见 `emulator-lifecycle.log`；仅处理本轮 `emulator-5564`，未使用 PD。
