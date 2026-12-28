# Codex Pocket 0.9.34

**构建号 94** · [GitHub 正式版](https://github.com/a110q/Codex-Pocket-Connector/releases/tag/v0.9.34) · [对应源码](https://github.com/a110q/Codex-Pocket-Connector/commit/c1f00a87f2a3ed385d2f9ce7c3df6629667b1ae6) · [自动检查](https://github.com/a110q/Codex-Pocket-Connector/actions/runs/52219509804)

北京时间 2026-12-28 12:02 发布 GitHub 正式版，2026-12-28 12:04 切换应用内稳定更新。上一个线上版本为 [0.9.33](release-0.9.33.md)。建议同时升级 Android 手机和电脑连接器，原有配对可保留。

## 查看办公文件

在聊天中点 Codex 交付的文件名，也可以点右上角「更多 → 查看交付文件」。电脑须保持在线，且文件须在当前项目或对话的访问范围内。

| 文件类型 | 在手机上可以做什么 |
| --- | --- |
| Word（DOCX） | 阅读正文和表格 |
| Excel（XLSX） | 切换工作表、横向滑动看更多列。公式显示保存时的结果 |
| PowerPoint（PPTX） | 按页阅读标题、文字和表格 |
| PDF | 翻页、双指缩放、双击放大或还原 |
| DOC、XLS、PPT、WPS、ET、DPS、ODT、ODS、ODP 等 | 选择已安装的兼容应用打开原件 |

点「保存到手机」将原件存入「下载 / CodexPocket」，点「保存并选择应用」可以继续选择打开方式。内置 Office 预览适合快速阅读。查看图表、复杂排版或加密文档时，请用兼容的办公应用打开原件。应用内预览和项目文件读取上限 50 MB，交付原件保存上限 100 MB。

![聊天、Word、Excel 和 PowerPoint](../design/review/0.9.34/office.png)

[PDF 和外部阅读器](../design/review/0.9.34/pdf.png) · [操作手册](USER_GUIDE.md#在手机上打开交付文件)

## 设置上传上限

管理员在已绑定的手机上打开「设置 → 账号与管理 → 文件上传上限」，输入正整数后点「保存」。默认单个 50 MB，50、100、200 是快捷选项。例如输入 1024，即可允许上传单个 1 GB 的普通文件。设置适用于当前账号服务下的所有账号。每条消息最多 4 个普通文件。大文件仍需两端有足够的存储空间。

已有草稿超限时，手机会标出对应附件，保留文字。单独添加的图片、文件预览和原件下载均有各自的大小限制。免账号连接使用默认值。自建账号服务需要升级中继。

[查看自定义设置、附件菜单和超限提示](../design/review/0.9.34/limits.png) · [管理员操作](USER_GUIDE.md#管理员)

## 发布与验证

升级前备份数据库和配置。公网中继新增一张上传设置表，原账号、手机和电脑绑定、会话均保留。新表初始为空，按默认 50 MB 处理。中继健康检查通过，未登录读取管理配置返回 401。没有使用生产账号改动上传上限。

稳定更新清单切换前，已从公网下载并核对三个安装包。切换后验签通过。使用 0.9.33 更新模块按三端分别检测并下载，再与 GitHub 附件逐字节比较，全部一致。

![旧版检测到更新、安装包校验通过、新版检测结果](../design/review/0.9.34/update.png)

| 验证对象 | 结果 |
| --- | --- |
| Android 升级 | 中文 Android 14 模拟器从 0.9.33 检测并下载新版，校验通过。系统提示安装来源授权，保持权限原样，使用从 GitHub 下载的同一 APK 经 ADB 覆盖升级。首次安装时间不变，原测试电脑自动重连。新版显示已是最新 |
| 文件交付 | 升级后的正式 APK 连接 Mac 正式包中的连接器，读取隔离测试对话。Word 正文和表格、Excel 多工作表、PPT 翻页和 16 页 PDF 验证通过。四份保存原件逐字节一致，三种 Office 文件经独立接收应用验证只读授权，PDF 在系统阅读器打开。未在 WPS 或 Microsoft 365 实机验收 |
| 上传限额 | 本机隔离中继和测试账号实传 51 MB、201 MB、1024 MB。电脑按原件校验，每次只收一份。核对保存回读、管理员权限、并发保存冲突、降额拦截与草稿保留。更大文件未实传 |
| Mac | GitHub ZIP 解压后逐文件核对一致，通用版签名验证通过。实际启动 0.9.33 下载新版，再启动 0.9.34 检测为最新。未经 Apple 公证 |
| Windows | 核对构建清单、EXE 和 ZIP，GitHub Windows 启动目录与连接器测试通过。EXE 未做 Authenticode 签名，Windows 实机启动和连接仍待验证 |
| 回归 | Node 测试 437 项、Android 单元测试 44 项通过。390 dp 组合测试 210 项和独立搜索测试 11 项通过，320 dp 另测 42 项。Android 静态检查 0 个错误，39 个警告 |

## 安装包校验值

[下载 SHA256SUMS.txt](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.34/SHA256SUMS.txt)

| 文件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| [Android APK](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.34/Codex-Pocket-0.9.34.apk) | 5,189,510 | `f02c20c8e42138bfbe7d88b1b8b9127e954e09e7a908e6f3166ec360f05c3b4a` |
| [Mac ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.34/Codex-Pocket-Connector-0.9.34-macOS.zip) | 5,310,775 | `99f7aa9e08cd22b7102fbef919f1e279317b913b5b3980e7606017a212cc669c` |
| [Windows EXE](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.34/Codex-Pocket-Connector-0.9.34-Windows.exe) | 2,946,048 | `6912153735cff1e48d3996aaa21345f26fc77879e22eddf685ea196df5238228` |
| [Windows 免安装 ZIP](https://github.com/a110q/Codex-Pocket-Connector/releases/download/v0.9.34/Codex-Pocket-Connector-0.9.34-Windows.zip) | 2,993,967 | `a81cc0aad7670e477fc4754dcaf2c04bb529f64f64f1f0b7e53e2afd9715ab93` |
