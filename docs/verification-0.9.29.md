# Codex Pocket 0.9.29（88）验证记录

- 公开源码副本 `npm test`：387 项通过，无跳过。重点回归命令：`node --test test/large-history.test.mjs test/mobile-queue-and-images.test.mjs`。覆盖超长历史、图片分段读取、排队编辑与移出、过期操作拒绝、引导不重复发送和侧边聊天保留原队列。这里使用测试数据，不代表已在用户电脑复现全部现场问题。
- Android：JVM 测试 36 项通过。中文模拟器已跑工作空间、图片和排队交互等测试，包含 320 / 360 / 390dp 界面复测。正式包已验证中继配置、版本和签名，签名证书与 0.9.28 一致。APK SHA-256：`3d21dbc094285c3165994ea80a827fbac646da81c597f63a840bf3ab2c505193`。
- macOS：已校验本地签名及 Apple Silicon / Intel 双架构；隔离启动正式应用，核对版本、本机接口鉴权、检测更新后正常退出。未获 Apple 公证。
- Windows x64：已核对包内文件清单和关键模块，提供未签名 EXE 和免安装 ZIP。未进行 Windows 实机启动与连接验收。

本轮未在实体手机、用户真实 Codex 会话上完成端到端收发或三端升级安装。实际发布状态见 [GitHub Releases](https://github.com/a110q/Codex-Pocket-Connector/releases/latest) 和客户端「检测更新」。
