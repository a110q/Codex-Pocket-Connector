---
name: Codex Pocket
description: 面向电脑连接和手机远程操作的工作界面。连续列表承载内容，局部玻璃标记导航、筛选与输入。
colors:
  bg: '#f6f8fc'
  bg-dark: '#10141c'
  paper: '#fff'
  paper-dark: '#1d2430'
  ink: '#1d2530'
  ink-dark: '#edf2f8'
  muted: '#535f70'
  muted-dark: '#b3c0d2'
  blue: '#005bbd'
  blue-dark: '#82b9ff'
  focus: '#0071e3'
  focus-dark: '#82b9ff'
  on-blue: '#fff'
  on-blue-dark: '#0d2442'
  line: '#d9e1ec'
  line-dark: '#a0b1cb30'
  hover: '#eaf1f9'
  hover-dark: '#ffffff12'
  input: '#fff'
  input-dark: '#10182480'
  pale: '#dfeeff8c'
  pale-dark: '#699de022'
  green: '#246c4f'
  green-dark: '#95d6b3'
  error: '#a93245'
  error-dark: '#ffb5c3'
  error-bg: '#fff0f1'
  error-bg-dark: '#472932'
  error-line: '#e4b4be'
  error-line-dark: '#915365'
  success-bg: '#e6f2ed'
  success-bg-dark: '#223e32'
  glass: '#e2edfbad'
  glass-dark: '#20273285'
  glass-solid: '#ffffffe0'
  glass-solid-dark: '#2b3443e6'
  rim: '#ffffffd6'
  rim-dark: '#ffffff38'
  rim-low: '#ffffff2e'
  rim-low-dark: '#ffffff0a'
  drop: '#33456214'
  drop-dark: '#0000002e'
  blue-hover: '#0065ce'
  blue-hover-dark: '#a6cfff'
  selected: '#085dd9ed'
  selected-dark: '#2167d6f2'
  on-selected: '#fff'
  cloud-tile-top: '#2887fa'
  cloud-tile: '#115edb'
  cloud-mode-ink: '#0c5bc5'
  cloud-mode-ink-dark: '#93c5ff'
  cloud-tint: '#eaf3ff'
  cloud-tint-dark: '#203955'
  lan-tile-top: '#00a78c'
  lan-tile: '#007e72'
  lan-mode-ink: '#007367'
  lan-mode-ink-dark: '#6ee3c5'
  lan-tint: '#e4f7f2'
  lan-tint-dark: '#153e3c'
  selfhost-tile-top: '#e67215'
  selfhost-tile: '#d44e12'
  selfhost-mode-ink: '#aa450e'
  selfhost-mode-ink-dark: '#ffb275'
  selfhost-tint: '#fff1e5'
  selfhost-tint-dark: '#493326'
typography:
  body:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 14px
    lineHeight: 1.65
  display:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 16px
    fontWeight: 650
    lineHeight: 1.65
    letterSpacing: 0px
  page-title:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 26px
    fontWeight: 650
    lineHeight: 1.4
    letterSpacing: 0px
  section-title:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 17px
    fontWeight: 650
  compact:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 13px
    lineHeight: 1.65
  caption:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 12px
    lineHeight: 1.65
  button:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 14px
    fontWeight: 600
rounded:
  field: 10px
  text-button: 10px
  navigation: 10px
  control: 10px
  panel: 0px
  mode-list: 8px
  mode-highlight: 6px
  mode-icon: 12px
  sidebar: 0px
spacing:
  gap-4: 4px
  gap-6: 6px
  gap-8: 8px
  gap-10: 10px
  gap-12: 12px
  gap-16: 16px
  gap-20: 20px
  gap-24: 24px
  gap-28: 28px
  gap-32: 32px
components:
  button-primary:
    backgroundColor: '{colors.blue}'
    textColor: '{colors.on-blue}'
    typography: '{typography.button}'
    rounded: '{rounded.control}'
    padding: 10px 18px
  button-primary-hover:
    backgroundColor: '{colors.blue-hover}'
  button-secondary:
    backgroundColor: '{colors.paper}'
    textColor: '{colors.ink}'
    typography: '{typography.button}'
    rounded: '{rounded.control}'
    padding: 10px 18px
  button-secondary-hover:
    backgroundColor: '{colors.hover}'
  button-text:
    backgroundColor: transparent
    textColor: '{colors.muted}'
    typography: '{typography.compact}'
    rounded: '{rounded.text-button}'
    padding: 8px 12px
  field:
    backgroundColor: '{colors.input}'
    textColor: '{colors.ink}'
    typography: '{typography.compact}'
    rounded: '{rounded.field}'
    padding: 11px 15px
  field-focus:
    backgroundColor: '{colors.glass-solid}'
  navigation:
    backgroundColor: transparent
    textColor: '{colors.muted}'
    typography: '{typography.body}'
    rounded: '{rounded.navigation}'
    padding: 8px 12px
  navigation-selected:
    backgroundColor: '{colors.selected}'
    textColor: '{colors.on-selected}'
  status:
    backgroundColor: transparent
    textColor: '{colors.muted}'
    typography: '{typography.compact}'
    rounded: 0px
    padding: 0px
  status-online:
    backgroundColor: transparent
    textColor: '{colors.green}'
  card:
    backgroundColor: transparent
    textColor: '{colors.ink}'
    rounded: '{rounded.panel}'
    padding: 24px 0
  connection-modes:
    backgroundColor: '{colors.paper}'
    textColor: '{colors.ink}'
    rounded: '{rounded.mode-list}'
---

# Design System: Codex Pocket

## Overview

**先看清正在操作哪台电脑，再决定下一步。**

电脑连接器 0.9.25.2 / build 79，安卓界面沿用 0.9.25。电脑端首先选择连接方式，再连接 Codex、配对手机。手机端先找到电脑、项目和对话，再阅读、发送或处理待确认事项。页面标题用任务名称，品牌标识只占一行。连接方式按使用条件解释，不做营销式大标题、重复版本号或同等醒目的多张按钮卡。

- 保留中文、品牌图标、系统字体和已有的原生组件。用段落间距和细分隔线划分内容，不把每组文字都装进玻璃卡片。
- 蓝色用于主要动作、焦点和选中项。连接、等待、出错等状态同时提供文字。状态未知不能写成已连接、零条任务或操作成功。
- 保留 Glisse 作为操作层的局部材质，不模糊文字、聊天记录或表格。平台能力不同，不要求呈现相同的折射。
- Web 使用 px，Android 使用 dp / sp。本文与当前实现为准；`.impeccable/design.json` 的外观样例、原生数值与截图摘要记录的是旧版，不能用于验收新版。更早历史见 `docs/design-history/0.9.21/`。

参数依据 `connector.html`、`glass-optics.js` 及 Android 的 `DesignSystem.kt`、`LiquidGlass.kt`、`ConnectionScreens.kt`、`WorkspaceScreen.kt`、`ChatComponents.kt`、`MainActivity.kt`。Glisse 固定提交为 `91ea5e93786588b57c952ba28add1a4192caecc0`，MIT 版权及许可保留在 `glass-optics.js` 与 `THIRD_PARTY_NOTICES.md`；Android 为独立原生实现。玻璃实现无新增运行依赖。

本版见 [电脑连接器截图](design/review/0.9.25.2/) 和 [验收记录](docs/verification-0.9.25.2.md)。手机界面见 [0.9.25](docs/verification-0.9.25.md)。历史截图、来源和评审结论只对应当时构建。

## Colors

颜色以冷银白、蓝黑与操作蓝组成；透明色保留源码中的八位十六进制写法。YAML 是 Web 颜色的规范来源：无后缀为亮色，`-dark` 为暗色，`blue-hover` 为主按钮悬停色。Android 的亮暗主题与语义颜色以 `DesignSystem.kt` 为准。

### Primary

- **操作蓝：** `blue` 用于主按钮和文字操作，`on-blue` 为其前景。当前步骤和辅助页用 `selected` 与 `on-selected` 反白显示。`focus` 标记键盘焦点，输入错误时焦点框改用 `error`。
- **浅蓝强调面：** `pale` 用于提示与步骤标记，不替代玻璃底层材质。

### 连接方式

公网用蓝色地球，局域网用青绿色 Wi-Fi，自建中继用橙色服务器。三行的排列和按钮相同，颜色便于快速定位；始终保留不同的图形、中文名称和使用条件。第二步根据本机返回的方式显示同色终端和名称；状态读取失败时恢复中性图标，清空旧名称。是否在线只看状态提示，不从图标颜色推断。

YAML 的 `cloud-`、`lan-`、`selfhost-` 对应 HTML 中各 `data-mode`。`tile-top` 到 `tile` 的同色渐变仅用于小图标底，延续 Mac 应用图标的上亮下深质感，白色线条在两端的对比度均不低于 3:1。`mode-ink` 用于箭头和第二步名称，`tint` 用于悬停、键盘焦点和中继展开。强制颜色模式使用系统色。内嵌 Lucide 图标来源见 [第三方说明](THIRD_PARTY_NOTICES.md)。

### Neutral

- **冷银底 / 蓝黑底：** `bg` 承载页面，`paper` 用于较实工作面及降级。
- **墨色正文 / 冰白正文：** `ink` 承载主要信息，`muted` 承载说明，不降低整块文字透明度来制造玻璃感。
- **清透玻璃 / 实感玻璃：** `glass` 为侧栏底色，`glass-solid` 用于未选中导航悬停、浮层和聚焦输入。次按钮使用工作面底色与细边。
- **连续亮边 / 弱下沿：** `rim` 与 `rim-low` 形成边缘，`drop` 为阴影颜色；`line` 为分隔及描边，`input` 与 `hover` 保留独立角色。

### 状态色

成功使用 `green` 与 `success-bg`；错误使用 `error`、`error-bg` 与 `error-line`。Android 等待处理使用 `tertiary`。这些是状态语义，不作为额外品牌色；未使用的变量不提升为 token，不合成源码中没有的色阶。

**The Contrast Rule.** 玻璃先保证文字、状态和焦点可辨认，再呈现透明与折射；二维码保留白底。

## Typography

**正文字体：** Web 使用 YAML 中的系统字体栈，Android 使用 `FontFamily.SansSerif`，不增加字体依赖。**等宽字体：** Web 证书文本域为 `ui-monospace, monospace`，Android 执行输出为 `FontFamily.Monospace`；不据此宣称全部路径和版本均为等宽。

- **品牌字样：** Web 侧栏品牌使用 16px / 650，最窄布局为 15px，页面标题在窄屏为 22px。Android 连接页用 `titleMedium` 展示 Codex Pocket，`titleLarge` 展示当前任务。
- **标题：** Web `page-title`、`section-title` 用于功能页与分组。Android `titleLarge` / `titleMedium` 为（22sp / 30sp）、（16sp / 24sp），均为 SemiBold。
- **正文：** Web `body` 与 `compact` 区分正文及表单导航。Android `bodyLarge`、`bodyMedium`、`bodySmall` 为（15sp / 24sp）、（14sp / 22sp）、（12sp / 18sp）。
- **按钮与说明：** Web `button`、`caption` 对应动作与辅助说明。Android `labelLarge` 为（14sp、Medium），未显式设置行高。
- **聊天局部值：** 用户正文（15sp / 23.5sp），输入正文（15sp / 22sp），不提升为所有页面的字号。

**The Units Rule.** Web px、Android dp / sp 和截图像素分别记录，不用截图尺寸推算跨平台 token。

## Layout

桌面侧栏宽 224px，贴左边并从顶部吸附；主区最大宽度 936px，内边距 48px 48px 36px。标题和状态共用一行，可换行。连接方式共用一个工作面，行高至少 100px，图标底 46px、图形 26px，行标题 16px、说明 14px。分隔线从文字列开始。自建中继表单在原处展开。

- 不超过 1000px：侧栏 204px，主区内边距 32px 24px。
- 不超过 820px：顶部三步横排，账号、更新和诊断收入“更多”。退出辅助页回到原步骤；Esc 收起菜单并恢复焦点。
- 不超过 600px：使用短步骤名，连接行至少 88px，图标底 38px、图形 22px、说明 13px；配对区改为上下排列，长路径、设备信息和动作允许换行。主区留白 16px。宽度不超过 360px 时隐藏步骤序号，保留当前步骤文字。

Android 连接页外边距 20dp / 16dp，连接方式整行点击。工作空间顶栏外边距 12dp / 4dp、最小高度 56dp，按顺序摆放标题、电脑切换、工具、设置。下一行放搜索、新建和更多；筛选条横向外边距 12dp、内边距 3dp。项目和对话连续排列，对话行最小高度 52dp。长标题允许两行后省略，保留时间、状态及管理入口。图标、筛选与发送保留至少 48dp 点击区域。

聊天顶栏横向外边距 8dp，可用宽度小于 370dp 或字体缩放大于 1.2 时，非输入状态将电脑信息另起一行。聊天配置行在字体缩放大于 1.2 时改为两行。模型与权限面板在字体缩放大于 1.25 时用单列，避免宽度不足时把选项截断。

0.9.22.4 起，键盘弹出时收起聊天中的独立电脑信息行，将模型与权限入口移到顶栏图标，发送和附件入口仍在输入区；电脑管理也可从会话菜单进入。同时存在连接异常和待确认操作时，用一条“连接未就绪 · 操作待确认”提示，点击查看完整原因及恢复动作，不抹去待确认结果。

工作空间在键盘弹出或大字模式下，电脑切换保留为图标。搜索输入期间收起新建和更多的操作行，并在搜索框左侧保留“收起搜索”按钮；收起后原操作行恢复。搜索空态不放装饰图标，纵向留白（12dp），保留原文字大小。字体缩放大于（1.2）时筛选最小高度为（72dp），按标签字数分配宽度，数量放在标签下方保持可见；不缩小字号，空间更窄时仍允许换行。搜索空结果用“换个关键词或筛选试试。”，避免说明过长挤入键盘区域。保留系统状态栏、导航栏及键盘留白。空态和错误态使用真实状态文案。

工作空间按 `Scaffold` 已分配的实际边距扣除系统留白，避免键盘和底部导航栏重复占位。对话内搜索在键盘展开时，将顶栏、标题区和搜索框的上下内边距收至 4dp。按 320 × 640dp、1.5 倍字号和中文键盘复核：两种搜索的空结果标题及下一步提示都应完整可见，多行输入时仍能点发送。

## Elevation & Depth

正文按连续平面排版；轻描边只区分层级，不给每个区块增加投影。选中和聚焦时提高对比度。

### Web 玻璃

侧栏模糊 24px。选中的步骤和当前辅助页按钮模糊 16px、饱和度 1.12；弹窗模糊 32px、遮罩 6px。连接列表、状态文字、图标和表单段落不叠加玻璃。

SVG 折射仅用于选中的 `.nav` 和 `.text-button`，要求 Chromium、模块存在、控件可见且未启用减少动态 / 透明度、强对比或强制颜色。WKWebView / Safari 保留 CSS 磨砂。

镜片采用源码参数：强度（1.35）、色散（0.3）、相对深度（0.25）、深度上限（28）、初始更新量（0.65）；其余选项见 `connector.html`。尺寸、状态、主题、字体就绪等事件合并安排适配，页面隐藏时不安排新帧；没有持续运行的光学动画循环。

Web 减少动态时取消 CSS 动画、过渡与位移并停用镜片；减少透明度或提高对比时使用较实底色、移除滤镜；不支持 backdrop-filter 时使用较实底色；强制颜色模式使用系统色与可见边框。光学初始化失败时释放镜片，保留 CSS 材质。

### Android 玻璃

`PocketBackdrop` 只将绘制的纯色背景记录到共享 `GraphicsLayer`，`pocketGlass` 按窗口坐标采样。列表、正文和控件没有进入这份采样，因此不是任意页面内容的完整 backdrop。绘制顺序为裁切、背景采样、色层、内容和亮边，不模糊自身文字。

- **API 33+：** 模糊与 `RuntimeShader` 串联，产生圆角边缘的采样偏移。
- **API 31 / 32：** 使用 `BlurEffect`，保留磨砂与亮边。
- **API 29 / 30：** 无上述 RenderEffect，保留共享背景、半透明色层与亮边。

基础模糊（22dp）；普通玻璃亮 / 暗色层透明度（0.55 / 0.64），`strong` 为（0.86 / 0.88）；亮边宽（0.8dp）、内缩（0.65dp）。Android `surfaceTint` 为透明，不推测 Material 默认阴影或弹窗效果。源码未显示与 Web 相同的减少透明度 / 强对比偏好分支，不作为原生已实现能力。

### 投影与动作

Web 投影主要用于选中的导航、主按钮、二维码与浮层。Web 状态过渡（0.2s）、按压缩放（0.98）；连接行不缩放，底色过渡 0.16s，按下增加内描边，箭头悬停右移 3px。自建中继展开后箭头向下。Android 筛选选中底色使用 `spring(stiffness=500f)`，不填写未显式设置的阻尼、时长或全局按压缩放。

**The Capability Rule.** 折射只描述源码实际启用的对象与运行条件；共享背景采样不能写成完整内容 backdrop，也不能承诺所有平台效果相同。

## Shapes

Web 输入、文字按钮、步骤导航、主次按钮统一使用 10px 圆角。侧栏和内容段落贴边，步骤编号为圆形，二维码白底容器圆角 12px，更新弹窗 18px。键盘焦点外框 2px、外移 3px，连接行焦点框内移以免被相邻行遮挡。

连接列表外框圆角 8px，图标底圆角 12px。高亮圆角 6px，四周内缩 6px，不贴外框、不盖分隔线，整行仍能点击。宽度不超过 600px 时，图标底圆角 10px，高亮内缩 4px。

Android 主题圆角依次为 6dp、10dp、12dp、18dp、22dp。连接面板、搜索和筛选选中项 12dp，工作空间和聊天顶栏 18dp，筛选外框 16dp，聊天输入容器 28dp。用户消息上方两角与左下角 16dp、右下角 6dp；宽度不超过可用宽度的 90% 和 560dp。聊天输入聚焦改用 2dp 主色描边。

## Components

### 按钮

Web 主按钮蓝底，次按钮使用工作面底色与细边，最小高度 46px。保留悬停、焦点、按压和禁用样式，禁用透明度 0.45，步骤导航禁用透明度 0.68，仍能读清下一步。主按钮悬停改变颜色与投影，次按钮用 hover 底色；侧栏文字按钮默认透明，当前页用蓝底白字。

Android `PocketAction` 是 48dp 原生图标按钮，保留中文操作名与禁用语义。0.9.25.6 起，聊天页将电脑连接状态与任务进度分开显示。正常轮询显示「定时更新」；有运行、等待、排队、停止等明确状态时优先显示任务状态。读取失败时才显示重试提示，离线时标明上次状态。

聊天输入框右侧保留 48dp 圆形按钮。电脑确认最后一轮已停止时，在回复后显示停止状态与已知用时，空输入框显示实心三角按钮。允许实时控制且没有排队消息时，点「继续任务」重新核对原对话，再发送一条「继续」。定时读取、已有排队消息或队列未确认时，三角按钮置灰，在停止信息下写明下一步。有文字或附件时仍显示发送；只有可实时控制且有任务编号时才显示停止。未确认的中断、等待审批和旧消息窗口不提供继续操作。项目列表的更新提示只在工作空间显示，不影响聊天页的消息回执。

停在最新消息时，键盘开合和多行输入改变聊天区高度，仍应让最新进度留在输入框上方。向上翻看历史、定位搜索结果或查看审批时，保持原阅读位置；点「跳到最新」后恢复跟随。

### 标签与筛选

Web 连接状态使用圆点和文字，在线时用成功色，不再套胶囊。Android 为“全部 / 运行中 / 待我处理”三段筛选，选中底色为 `surface` 的（0.92）透明度，携带选中语义与数量，并与横向分页联动。工作空间与任务动态使用同一项目／对话名称匹配规则，去除搜索词首尾空格；筛选及项目数量按匹配结果计算。项目归属按电脑与项目 ID 判断，同名项目不跨电脑混合；不将名称搜索称为聊天正文全文搜索。

### 卡片与容器

Web 内容段落用上下分隔线和纵向 24px 留白，窄屏为 16px。Android 只在导航、筛选和输入等操作区保留局部材质。项目标题、工具和账号列表按连续行浏览，不给每一行再套容器。工具按“项目、扩展、任务与用量”分组；缺少额度或状态数据时不显示虚构数值。

### 输入与字段

Web 输入框保留输入底色和细线，聚焦切换较实玻璃与蓝边，键盘焦点外框仍可见。Android 工作空间搜索圆角（12dp）、最小高度（52dp），普通 / 聚焦底色透明度（0.65 / 0.80）；聊天输入使用 `strong` 玻璃，保留附件、草稿、发送与停止的真实状态。错误通过实际文案与状态色呈现。中继地址和证书错误保留在该表单中；本机服务不可达和保存后的连接故障使用全局错误。证书文件由中文按钮打开真实原生选择器，文件名通过文本节点呈现；取消选择不改变已读入内容。

### 操作结果与风险提示

- 读取中、没有记录、筛选无结果、读取失败分别呈现。连接状态读取失败时隐藏不可用的二维码，旧配对页禁用复制和撤销，恢复后重新按服务返回值渲染。二维码过期不能继续提供复制。版本信息与检测更新放在一起，未检查不显示已是最新版。
- 账号管理切换状态保留关键词。重置密码失败保持弹窗和错误说明，服务确认成功后退出并刷新。未授权、请求进行中和数据不全时不得仅靠改变前端样式假装成功。
- 审批保留真实决策范围。命令或目录显示不全、涉及文件或网络授权时，先查看详情再决定；短命令保留快捷操作。不把一次授权写成永久授权。
- Markdown 表格可局部横向滚动，仅实际溢出时提示横滑；长文本不能扩大聊天正文。交付文件无法获取时禁用保存，预览、另存和复制分别显示各自真实结果。

### 导航与聊天

0.9.24 起，对话更多菜单提供“搜索对话内容”。搜索页保留玻璃顶栏，正文结果用连续行和分隔线；输入、范围、结果数量依次排列，状态和结果在同一滚动区，避免小屏键盘挡住空态。只检索当前电脑、当前打开的对话，包括已打开的归档对话；按记录显示命中数量，正文和完整执行输出均可命中，每条记录只显示一个结果。结果包含角色、顺序、命中片段与关键词高亮，每页（40）条。

搜索范围必须如实标注：支持搜索的电脑端读取完整历史；离线或旧版电脑端只搜索手机已加载的文字。电脑历史尚未完整同步时说明结果可能不全。断开或恢复连接后，已有结果仍标注原来的搜索范围，重新搜索才更新范围。历史变化导致位置失效时显示重新搜索入口，不静默跳到另一条记录。

点击结果后定位消息，执行记录所在分组自动展开，暂停聊天追底；新回复不打断旧消息阅读。“查看命中原文”和关闭定位动作放在定位卡顶部，按钮至少（48dp），避免长代码或长搜索词挤走操作。定位摘要只压缩空白、收短上下文，保留命中高亮；打开后的原文保留缩进、换行和字符，从命中前最多两行、约（160）字符处开始，让关键词立即可见。搜索及原文弹窗继承页面字号，搜索窗口按主题设置状态栏文字颜色。历史窗口支持向前、向后连续加载，也能直接回到最新消息。未加载到手机的原文不能显示为空并提示成功；离线详情注明“手机已加载内容”。

0.9.23 起，聊天回复和 Markdown 文件预览中的独立代码块共用阅读组件：顶部显示语言及源代码行数，提供“换行”和单块复制。未标明语言时使用“代码”；长语言名只在视觉上省略，保留完整无障碍文字。默认自动换行，关闭后允许左右滑动。代码为（13sp / 20sp）等宽文字，内容内边距（12dp）、圆角（12dp），使用 `PocketPalette.subtle` 与主题描边，正文不增加玻璃模糊。

默认最多展示（12）个视觉行，超出后显示“展开全部代码”，展开后可以“收起代码”；单条很长的源代码同样可以展开。折叠不截断复制内容，单块复制保留已收到代码的缩进、空行和末尾换行；原“复制回复”仍复制整条 Markdown。展开和换行选择按对话内代码块位置保存，流式追加及列表离屏重建不重置；切换另一条对话或预览文件时不串用选择。点击代码操作暂停聊天自动追底，避免新内容把阅读位置拉走。主要操作至少（48dp），复制成功才显示勾号，失败显示可重试说明。

本批增强针对顶层围栏代码块和独立缩进代码块。列表、引用内部的代码继续交给原 Markdown 渲染器，保留嵌套结构；不将本批描述为所有嵌套代码均有独立操作栏，也不宣称已加入语法高亮。

交付摘要展开后，将摘要起点移入可视区域；实时刷新保留用户展开状态，不反复拉回底部。

连接状态保留明确原因：设备撤销或授权失效进入电脑配对入口；公网权限异常进入账号设置并重新读取账号状态；局域网和自建中继的权限异常不要求公网登录；时间偏差打开系统日期设置；电脑接口变化提供连接器更新说明。说明只依据已收到的连接状态，不推断未知故障。诊断复制入口保留，恢复连接不自动重发未确认操作。新入口只负责打开真实操作路径，不宣称已远程更新电脑或自动修好连接。

桌面步骤以编号、文字与选中玻璃共同指示当前位置，未满足条件的步骤保持禁用；窄屏使用横向步骤。Android 顶栏、筛选与输入承担玻璃质感，用户记录和助手正文保留阅读层级；配置、更多操作、审批与电脑切换延续真实逻辑。

旧版 sidecar 含八个独立 HTML / CSS 外观样例，类名以 `ds-` 开头，明暗、焦点与响应规则只反映旧版。样例不调用服务、不加载光学模块、不模拟连接成功；Android 记录结构化原生参数，不以 HTML 冒充原生绘制。

## Do's and Don'ts

### Do:

- **Do** 使用对应平台和明暗主题的颜色角色，并保留中文、Codex Pocket 名称与品牌图标。
- **Do** 让导航、搜索、筛选和输入承担玻璃质感，保持长篇正文清楚、二维码白底。
- **Do** 保留 Web 的键盘焦点、禁用状态以及减少动态、减少透明度和强对比处理。
- **Do** 按实际浏览器与 Android API 分级核对效果，并保留 Glisse 的来源和 MIT 许可。

### Don't:

- **Don't** 把所有大面板、正文或控件都加上 SVG 折射。
- **Don't** 将 Android 共享绘制背景描述为对完整页面内容的实时 backdrop 采样。
- **Don't** 宣传 Chromium、WKWebView / Safari 与各 Android 版本拥有完全相同的折射。
- **Don't** 生成未实现的色阶、默认 Material 参数、动画或跨平台单位换算。
- **Don't** 把静态外观、截图存在或源码核对写成业务成功、运行验收或 Windows 实机通过。
