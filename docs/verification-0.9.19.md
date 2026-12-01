# 0.9.19 手机用户中心与联系方式验证

验证日期：2026-12-01。对外版本 0.9.19，Android 构建号 65。本轮在现有工作区修改代码，没有提交或公开发布，也没有更新线上服务或迁移真实数据库。

## 改动

- 用户中心新增账号、称呼、申请说明、手机名、电脑名搜索，状态筛选和结果数量；管理卡片收起时简化信息，展开后显示完整称呼及原有操作。
- 联系方式编辑按个人微信、用户群分区，保存入口固定底部，提示未保存修改、错误和保存结果。
- 修复选图处理的除零错误，以及打开系统选图时账号暂时重新验证导致编辑页关闭和草稿丢失的问题。
- 管理账号接口支持分批读取，手机每次读 100 条；兼容旧服务，旧服务只给出 500 个账号时说明搜索范围。操作记录仍只搜索服务返回的最近 200 条。

## 实际测试

发布准备阶段另在开发工作区和公开源码目录分别执行完整 `npm test`，均为 259 项通过，0 失败、0 跳过。

| 验证 | 结果 | 环境与范围 |
| --- | --- | --- |
| Node 账号与联系方式 | 23 项通过 | 独立真实 TLS 中继与 SQLite；507 账号翻页、无重复、权限拒绝、重启读取及联系方式保存 |
| Android JVM | 33 项通过，0 跳过 | JDK 17.0.19；现有 JVM 测试 |
| MobileManagementTest | 4 项通过 | 原生 Compose 页面、真实隔离中继；搜索筛选、选图取消/错误、960/3600 图片、保存后 GET 读回并重新识别、重新创建 model 读取缓存 |
| AccountFlowTest | 7 项通过 | 独立中继；审批、删除账号、移除指定电脑、角色菜单、公网配对与局域网连接 |
| AdminUsersTest、ContactsTest、ComputerPresenceTest | 11 项通过 | 原生 UI、TLS MockWebServer 及独立中继；分页503条、旧500条、503错误、重试、联系方式和电脑状态 |
| 最终长称呼补测 | 1 项通过 | 在最终构建上重跑已有搜索测试，320dp、1.4 倍字体、暗色；展开称呼实际排版无截断，删除入口可滚动抵达 |
| 正式 APK | 构建、签名、安装、离线冷启动通过 | Android 14 ARM64 模拟器 re34，中文；启动显示 0.9.19，进程存活，无 FATAL EXCEPTION |

Android 共 22 个不同用例，另对最后的长称呼调整重跑 1 个用例；不能将重复运行计作新增用例。正式包冷启动耗时记录为 297ms，仅用于本次启动检查，没有同条件前后基线，不据此宣称性能提升。

实际执行的主要命令：

```sh
node --test test/accounts.test.mjs test/contacts.test.mjs
./android/gradlew -p android :app:testDebugUnitTest
./android/gradlew -p android :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
adb -s emulator-5554 shell am instrument -w -r -e class <测试类> dev.codexpocket.app.test/androidx.test.runner.AndroidJUnitRunner
apksigner verify --verbose --print-certs android/app/build/outputs/apk/release/app-release.apk
adb -s emulator-5554 install -r android/app/build/outputs/apk/release/app-release.apk
adb -s emulator-5554 shell am start -W -n dev.codexpocket.app/.MainActivity
```

涉及真实独立服务的原生测试通过项目内临时 runner 注入中继参数和证书指纹，不连接生产。具体日志位于 `.private/ui-0919/`，包含测试配置，不应打包给普通用户。

## 先失败、后验证

- 新增回归在修前复现 `ArithmeticException: divide by zero`，缩放采样初值改为 1 后通过。
- 选图期间停止账号验证的回归先复现联系方式编辑页消失；修后通过“打开选图 → 账号暂时停止验证 → 返回新图 → 重新验证 → 保存 → GET 读回”。
- 最后一组曾因测试清理代码使用错误 MediaStore 列名 `display_name` 失败，并被未初始化对象的清理异常干扰。改用系统字段常量并保护初始化失败的清理，再次运行 11 项全部通过；没有放宽产品校验或跳过失败用例。
- 测试账号和测试图片完成清理并查询确认；每组独立服务退出后确认临时数据库目录已移除，对应 adb reverse 已移除。模拟器恢复飞行模式开启、Wi-Fi 关闭。

## 界面检查和限制

实际查看了亮色、暗色、空结果、刷新错误、长文本以及 320dp/1.4 倍字体的模拟器截图，见 `design/review/0.9.19/`。窄屏标签及状态筛选可横向滑动，长内容及管理操作可纵向滚动。

选图测试在 Android ActivityResultRegistry 的公开边界返回真实 Content URI，随后实际读取相册图片、处理并写服务；没有完整手动操作系统相册选择器，也没有用户 Android 真机验收。原生行为测试使用 Debug 包，Release 包另做签名、安装和离线启动检查，不能据此宣称 Release 包全部功能或所有平台均已实测。

正式包位于 `android/app/build/outputs/apk/release/app-release.apk`，未复制到 `releases/android`，未清理旧安装包。

- APK 大小：4893813 字节。
- SHA-256：`767d1ac014e4a5be758bc25668f49751590534afa2feadf1a548b7cbc85afc8d`。

尚未执行 GitHub 发布、线上服务更新及 Rust 迁移。
