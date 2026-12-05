# Codex Pocket 0.9.22 本地验收

日期：2026 年 12 月 5 日（北京时间）。版本 0.9.22，build 69。本轮范围为液态玻璃 UI、本地构建和真实操作验证，未发布、未部署。

后续正式发行包、GitHub 和线上更新已完成，结果见 [0.9.22 发布记录](release-0.9.22.md)。本文件保留此前开发验收的时间范围与限制。

## 已完成

- Node：`npm test`，283/283 通过。最终收尾后的日志：`.private/liquid-glass-20261205/node-test-final.log`。
- Android JVM：33/33 通过；debug 和 androidTest 构建成功。最终构建日志：`.private/liquid-glass-20261205/android-final-build.log`。
- 浏览器：真实连接器服务，核对桌面亮暗主题、390px / 320px 窄屏、设备空态、自建中继错误、键盘焦点、长地址、减少动态和透明度；本轮截图无横向溢出。截图保存在 `design/review/0.9.22/desktop-*.png`。
- 设置保存：使用本地 TLS 中继验证地址和证书，真实写入隔离连接器状态；重启同一状态目录后重新读取，`customRelayPersisted` 为 true。截图为 `desktop-relay-saved.png`、`desktop-relay-reloaded.png`。测试状态和证书只在项目 `.private/liquid-glass-20261205/` 内。
- macOS：本轮隔离 universal 应用实际启动，检查首页、账号与设备、更新、自建中继设置；严格签名检查通过。包位于 `.private/liquid-glass-20261205/mac/Codex-Pocket-Connector-0.9.22.app`，使用测试配置和 ad-hoc 签名，未公证。截图为 `macos-native-*.png`。
- 设计说明：更新原文件，保留旧版副本，Glisse 版权与 MIT 许可已记录。

## 键盘回归记录

在 API 34 中文模拟器、1080×2400 屏幕、1.5 倍字号和完整拼音键盘下，新增标题与状态栏几何断言发现测试窗口向上平移。`MainActivity` 原已在 manifest 设置 `adjustResize`，Compose 测试的 `ComponentActivity` 缺少该创建时配置；运行后再改窗口模式仍会失败。

在 `src/debug/AndroidManifest.xml` 为测试 Activity 对齐创建时配置后，首次输入和关闭设置再输入均通过。该配置仅进入 debug 包；未通过增加标题留白或缩小键盘绕过失败。保留标题位置、键盘可见及输入区位于键盘上方的回归断言。最终结果以下一节为准，旧的 35/35 日志不替代本次新增断言。

## 最终回归与视觉复核

- Android `UiRedesignTest`、`ConnectionFlowTest`：32/32 通过，含新增键盘几何断言；日志 `.private/liquid-glass-20261205/android-final-ui-tests.log`。
- Android `PocketLayoutTest`：3/3 通过，包含网页地址键盘布局、图片分块读取与缓存、打开原图及缺图状态；日志 `.private/liquid-glass-20261205/android-final-layout-tests.log`。
- 完整键盘截图：`android-large-text-keyboard.png` 与 `android-compact-keyboard.png` 均已从本次测试补拍并实际打开，1080×2400；桌面 `desktop-320-light.png` 已重拍为实际 320×850。
- 独立视觉复核：Einstein 首轮查看 32 张有效复核图并返回 `fix`，要求修正中继错误范围、Mac 中文文件入口及错误的首屏批准记录。修后逐项复核，用户解锁后补齐三张 Mac 原生截图与真实操作证据；最后一项已关闭，最终结论为 **`disposition: ship`，可以本地交付**。该结论结合此前完整复核及修后待补项复核，不包含未测平台或发布部署。完整报告为 `design/review/0.9.22/finish-review.md`。

## 桌面收尾复验

- 真实浏览器提交错误中继地址后，中文地址错误仅出现在表单中；转到“账号与设备”后，无无关中继错误。`desktop-relay-error.png` 和 `desktop-devices-empty.png` 已在原路径重拍。
- 模拟浏览器网络断开，实际请求失败时仍显示全局中文连接错误；从中继表单提交时，本机服务不可达也不会被误记为地址字段错误。网络恢复后继续正常测试。证据：`desktop-global-connection-error.png`、`.private/liquid-glass-20261205/browser-final-results.json`。
- 通过真实文件选择入口读取项目内公开测试证书，正文与原文件逐字相同；取消选择保留原文件名和正文。选择真实的 20,001 字节测试文件后显示大小错误，仍可重新选择正常证书。320px 下长中文文件名换行，无横向溢出；亮暗截图为 `desktop-relay-file-320.png`、`desktop-relay-file-dark.png`。
- 通过原保存 API 对隔离 TLS 中继完成实际地址/证书校验并写入测试状态，再重启同一连接器、重新读取，`persistedAfterRestart:true`。该操作只验证保存，未启动用户真实 Codex 任务。证据：`.private/liquid-glass-20261205/relay-final-write.json`、`relay-final-reloaded.json`；原截图路径已重拍。
- Mac 测试包已重新构建、严格签名验证，包内 `connector.html`、`connector-server.mjs`、`glass-optics.js` 与当前源码逐字相同。此前锁屏中断后，用户已手动解锁。通过中文“选择证书文件”按钮打开真实原生文件选择器，选择本项目公开测试证书；原生界面显示实际文件名，辅助功能读取的完整证书正文与原文件一致。再次打开选择器并点击取消，文件名和完整正文均保留。`macos-native-relay.png` 已在原路径重拍，不再是旧的英文入口截图；另有 `macos-native-relay-loaded.png`、`macos-native-relay-cancel.png`。操作结果与证书 SHA 记录于 `.private/liquid-glass-20261205/native-final-verification.json`，未提交保存或启动真实 Codex 连接。
- 深色证书入口复核：第一张收尾截图捕获在主题背景的过渡中，形成浅字浅底。等待 CSS 动画结束并确认双帧绘制后重拍，按钮文字为 `rgb(237,242,248)`，底色为 `rgba(43,52,67,0.9)`，活动动画数为 0；实际打开确认清楚。只补拍证据，没有为过渡帧盲改 UI。证据：`desktop-relay-file-dark.png`、`.private/liquid-glass-20261205/desktop-stable-dark.json`。
- FORM 已删去不实的 `none (pinned)`，明确用户只固定材质，布局由实现者保留既有业务结构；真实 seed 为代码完成后补跑，非前置选择，也不代表用户批准。记录见 `design/review/0.9.22/direction-record.md`，本机 `--check-seed seed:df8e6b0f3ed9e7bd` 成功。
- 收尾没有改变 Android 源码，因此保留本轮已完成的 35 项手机交互与布局回归，不为桌面改动重复运行。
- 第一轮测试资源已恢复与关闭（后续收尾曾重新启动隔离服务与应用，最终清理状态另见 cleanup.json）：模拟器完整软键盘设置恢复为原值 0，剪贴板 flag 删除后读回 null；本轮隔离 macOS 应用与 Ego 空间 24 已关闭。精确停止隔离 UI 服务 PID 26957 后，4 个测试端口均无监听，测试状态目录已移除。证据：`.private/liquid-glass-20261205/cleanup.json`。
- 解锁后的最终 Mac 测试也已收尾：通过应用正常退出关闭隔离实例，再查询确认 PID 94824 与后台 PID 94887 不存在、端口 65300 无监听。仅保留项目内测试状态和验收资料，未停止其他应用或模拟器。最终清理结果记录在同一 `cleanup.json`。

## 复验方式与限制

同一 shell 使用项目要求的 JDK 17.0.19、Maven 3.9.12 与 Android SDK，并实际运行 `java -version`、`mvn -version`。构建命令为：

```sh
./android/gradlew -p android :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest --console=plain
```

模拟器运行 `dev.codexpocket.app.test/androidx.test.runner.AndroidJUnitRunner` 中的相关测试。`UiRedesignTest` 使用独立 TLS 凭据与本地 MockWebServer，经真实 PocketModel 验证操作；测试前备份、测试后恢复 SecureStore。`ConnectionFlowTest` 实际打开 MainActivity。

本轮没有操作用户真实 Codex 对话、生产数据库或线上服务。Windows 原生最终程序、API 29–32 玻璃降级及用户真机未实测。macOS 测试包和 Android debug APK 不等于正式发行包；没有公开发布或升级用户安装的软件。
