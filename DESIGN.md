---
name: Codex Pocket
description: 面向电脑连接和手机远程操作的工作界面。连续列表承载内容，局部玻璃标记导航、筛选与输入。
colors:
  bg: '#f4f5f8'
  bg-dark: '#10141c'
  paper: '#fff'
  paper-dark: '#1d2430'
  ink: '#1d1d1f'
  ink-dark: '#edf2f8'
  muted: '#505968'
  muted-dark: '#b3c0d2'
  blue: '#005cbf'
  blue-dark: '#82b9ff'
  focus: '#0874da'
  focus-dark: '#82b9ff'
  on-blue: '#fff'
  on-blue-dark: '#0d2442'
  line: '#263e601c'
  line-dark: '#a0b1cb30'
  hover: '#ffffff85'
  hover-dark: '#ffffff12'
  input: '#ffffff9c'
  input-dark: '#10182480'
  pale: '#458de415'
  pale-dark: '#699de022'
  green: '#166648'
  green-dark: '#95d6b3'
  error: '#a93245'
  error-dark: '#ffb5c3'
  error-bg: '#fff0f1'
  error-bg-dark: '#472932'
  error-line: '#e4b4be'
  error-line-dark: '#915365'
  success-bg: '#e6f2ed'
  success-bg-dark: '#223e32'
  glass: '#f9fafc66'
  glass-dark: '#20273285'
  glass-solid: '#ffffffce'
  glass-solid-dark: '#2b3443e6'
  rim: '#ffffffef'
  rim-dark: '#ffffff38'
  rim-low: '#ffffff5c'
  rim-low-dark: '#ffffff0a'
  drop: '#22365314'
  drop-dark: '#0000002e'
  blue-hover: '#0065ce'
  blue-hover-dark: '#a6cfff'
  selected: '#ffffffd6'
  selected-dark: '#495669ce'
  on-selected: '#02458f'
  on-selected-dark: '#f5f5f7'
  well: '#18233d0c'
  well-dark: '#00000032'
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
  text-button: 24px
  navigation: 24px
  control: 24px
  panel: 0px
  mode-list: 28px
  mode-highlight: 22px
  mode-icon: 34%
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
    padding: 10px 20px
  button-primary-hover:
    backgroundColor: '{colors.blue-hover}'
  button-secondary:
    backgroundColor: '{colors.glass}'
    textColor: '{colors.ink}'
    typography: '{typography.button}'
    rounded: '{rounded.control}'
    padding: 10px 20px
  button-secondary-hover:
    backgroundColor: '{colors.glass-solid}'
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
    backgroundColor: '{colors.glass}'
    textColor: '{colors.muted}'
    typography: '{typography.compact}'
    rounded: 22px
    padding: 6px 13px
  status-online:
    backgroundColor: '{colors.glass}'
    textColor: '{colors.green}'
  card:
    backgroundColor: transparent
    textColor: '{colors.ink}'
    rounded: '{rounded.panel}'
    padding: 24px 0
  connection-modes:
    backgroundColor: '{colors.glass}'
    textColor: '{colors.ink}'
    rounded: '{rounded.mode-list}'
---

# Design System: Codex Pocket

## Overview

**先看清正在操作哪台电脑，再决定下一步。**

电脑连接器与 Android 0.9.29 / build 88。电脑端首先选择连接方式，再连接 Codex、配对手机。手机端先找到电脑、项目和对话，再阅读、发送或处理待确认事项。页面标题用任务名称，品牌标识只占一行。连接方式按使用条件解释，不做营销式大标题、重复版本号或同等醒目的多张按钮卡。

- 保留中文、品牌图标、系统字体和已有的原生组件。用段落间距和细分隔线划分内容，不把每组文字都装进玻璃卡片。
- 蓝色用于主要动作、焦点和选中项。连接、等待、出错等状态同时提供文字。状态未知不能写成已连接、零条任务或操作成功。
- 采用 Liquid Glass 的边缘折射、滑动选中和按压回弹。变化只落在用户正在操作的控件上，文字、聊天记录、代码、表格和二维码保持清晰。平台能力不同，不要求呈现相同的折射。
- Web 使用 px，Android 使用 dp / sp。本文与当前实现为准；`.impeccable/design.json` 的外观样例、原生数值与截图摘要记录的是旧版，不能用于验收新版。更早历史见 `docs/design-history/0.9.21/`。

参考 [bilalgursen/liquid-glass](https://github.com/bilalgursen/liquid-glass/tree/eb79ea775ff7f099145a2731c4468dc756337fbf)。电脑连接器的 `liquid-glass.js` 复用 `physics.ts` 与 `refractionMap.ts`，由 `connector-server.mjs` 本地注入并校验脚本摘要；不加载远程资源。`connector.html` 和 `manager.html` 使用原生界面元素，Android 的 `LiquidGlass.kt` 与 `DesignSystem.kt` 适配 Compose，无需 React。MIT 许可保留在本地脚本、`THIRD_PARTY_NOTICES.md` 及 Android 资源 `assets/liquid-glass-LICENSE.txt`。

0.9.26 见 [双端截图](design/review/0.9.26/) 和 [验收记录](docs/verification-0.9.26.md)。历史截图、来源和评审结论只对应当时构建。

## Colors

颜色以冷银白、蓝黑与操作蓝组成；透明色保留源码中的八位十六进制写法。YAML 是 Web 颜色的规范来源：无后缀为亮色，`-dark` 为暗色，`blue-hover` 为主按钮悬停色。Android 的亮暗主题与语义颜色以 `DesignSystem.kt` 为准。

### Primary

- **操作蓝：** `blue` 用于主按钮、当前步骤编号和文字操作，`on-blue` 为其前景。当前步骤在 `well` 轨道上用 `selected` 与 `on-selected` 显示，亮色为白底深蓝字，暗色为灰蓝底白字。`focus` 标记键盘焦点，输入错误时焦点框改用 `error`。
- **浅蓝强调面：** `pale` 用于提示与步骤标记，不替代玻璃底层材质。

### 连接方式

公网用蓝色地球，局域网用青绿色 Wi-Fi，自建中继用橙色服务器。三行的排列和按钮相同，颜色便于快速定位；始终保留不同的图形、中文名称和使用条件。第二步根据本机返回的方式显示同色终端和名称；状态读取失败时恢复中性图标，清空旧名称。是否在线只看状态提示，不从图标颜色推断。

YAML 的 `cloud-`、`lan-`、`selfhost-` 对应 HTML 中各 `data-mode`。`tile-top` 到 `tile` 的同色渐变仅用于小图标底，延续 Mac 应用图标的上亮下深质感，白色线条在两端的对比度均不低于 3:1。`mode-ink` 用于箭头和第二步名称，`tint` 用于悬停、键盘焦点和中继展开。强制颜色模式使用系统色。内嵌 Lucide 图标来源见 [第三方说明](THIRD_PARTY_NOTICES.md)。

### Neutral

- **冷银底 / 蓝黑底：** `bg` 承载页面，`paper` 用于较实工作面及降级。
- **墨色正文 / 冰白正文：** `ink` 承载主要信息，`muted` 承载说明，不降低整块文字透明度来制造玻璃感。
- **清透玻璃 / 实感玻璃：** `glass` 用于侧栏、连接列表、状态和次按钮，`glass-solid` 用于悬停、浮层和聚焦输入。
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

桌面侧栏宽 248px，贴左边并从顶部吸附；主区最大宽度 936px，内边距 48px 48px 36px。标题和状态共用一行，可换行。连接方式共用一个工作面，行高至少 100px，图标底 46px、图形 26px，行标题 16px、说明 14px。分隔线从文字列开始。自建中继表单在原处展开。

- 不超过 1000px：侧栏 204px，主区内边距 32px 24px。
- 不超过 820px：顶部三步横排，账号、更新和诊断收入“更多”。退出辅助页回到原步骤；Esc 收起菜单并恢复焦点。
- 不超过 600px：使用短步骤名，连接行至少 88px，图标底 38px、图形 22px、说明 13px；配对区改为上下排列，长路径、设备信息和动作允许换行。主区留白 16px。宽度不超过 360px 时隐藏步骤序号，保留当前步骤文字。

Android 连接页外边距 20dp / 16dp，连接方式整行点击。工作空间顶栏外边距 12dp / 4dp、最小高度 56dp，按顺序摆放标题、电脑切换、工具、设置。下一行放搜索、新建和更多；筛选条横向外边距 12dp、内边距 4dp。项目和对话连续排列，对话行最小高度 52dp。长标题允许两行后省略，保留时间、状态及管理入口。图标、筛选与发送保留至少 48dp 点击区域。

聊天顶栏横向外边距 8dp，可用宽度小于 370dp 或字体缩放大于 1.2 时，非输入状态将电脑信息另起一行。聊天配置行在字体缩放大于 1.2 时改为两行。模型与权限面板在字体缩放大于 1.25 时用单列，避免宽度不足时把选项截断。

0.9.22.4 起，键盘弹出时收起聊天中的独立电脑信息行，将模型与权限入口移到顶栏图标，发送和附件入口仍在输入区；电脑管理也可从会话菜单进入。同时存在连接异常和待确认操作时，用一条“连接未就绪 · 操作待确认”提示，点击查看完整原因及恢复动作，不抹去待确认结果。

工作空间在键盘弹出或大字模式下，电脑切换保留为图标。搜索输入期间收起新建和更多的操作行，并在搜索框左侧保留“收起搜索”按钮；收起后原操作行恢复。搜索空态不放装饰图标，纵向留白（12dp），保留原文字大小。字体缩放大于 1.2 或屏宽小于 356dp 时，单项最小高度 64dp，加上轨道内边距共 72dp，按标签字数分配宽度，数量放在标签下方保持可见；不缩小字号，空间更窄时仍允许换行。搜索空结果用“换个关键词或筛选试试。”，避免说明过长挤入键盘区域。保留系统状态栏、导航栏及键盘留白。空态和错误态使用真实状态文案。

工作空间按 `Scaffold` 已分配的实际边距扣除系统留白，避免键盘和底部导航栏重复占位。对话内搜索在键盘展开时，将顶栏、标题区和搜索框的上下内边距收至 4dp。按 320 × 640dp、1.5 倍字号和中文键盘复核：两种搜索的空结果标题及下一步提示都应完整可见，多行输入时仍能点发送。

## Elevation & Depth

正文按连续平面排版；轻描边只区分层级，不给每个区块增加投影。选中和聚焦时提高对比度。

### Web 玻璃

桌面侧栏模糊 24px、连接方式列表 22px，状态与图标使用半透明色和内侧亮边。三步导航的选中底片单独模糊 7px，按钮文字和焦点框绘制在其上方。弹窗模糊 32px、遮罩 6px。

仅在 Chromium 的三步导航底片上使用 SVG 位移图，按选项尺寸生成并复用。圆角轮廓内的位移随边缘比例的八次方增强，强度为 0.053，中心接近无位移。WKWebView / Safari 保留 CSS 磨砂和滑动。辅助页使用静态选中样式。

首帧和尺寸变化时直接写入选中项的位置、宽高，再启用独立底片，防止原生窗口尚未可见时出现空白。切换步骤时，位置以弹簧参数 ω=25、ζ=0.82 跟随当前按钮；按压使用上游 PRESS（ω=16、ζ=0.6）。静止或隐藏时不持续绘制。

Web 减少动态时使用静态选中样式，取消过渡和按压动画；减少透明度或提高对比时使用实色、移除模糊；强制颜色模式使用系统色与可见边框。无脚本、组件不支持或位移图不可用时，仍通过样式和编号保留选中提示。

### Android 玻璃

`PocketBackdrop` 只将绘制的冷灰或石墨实色背景记录到共享 `GraphicsLayer`，`pocketGlass` 按窗口坐标采样。列表、正文和控件没有进入这份采样，因此不是任意页面内容的完整 backdrop。绘制顺序为裁切、背景采样、色层、内容和亮边，不模糊自身文字。

- **API 33+：** 模糊后串联 `RuntimeShader`，以与桌面相同的圆角距离、八次方衰减及 0.053 强度偏移背景采样。
- **API 31 / 32：** 使用 `BlurEffect`，保留磨砂与亮边。
- **API 29 / 30：** 无上述 RenderEffect，保留共享背景、半透明色层与亮边。

基础模糊（8dp）；普通玻璃亮 / 暗色层透明度（0.52 / 0.63），`strong` 为（0.86 / 0.90）；亮边宽（0.8dp）、内缩（0.65dp）。Android `surfaceTint` 为透明，不推测 Material 默认阴影或弹窗效果。源码未显示与 Web 相同的减少透明度 / 强对比偏好分支，不作为原生已实现能力。

### 投影与动作

Web 主次按钮、连接方式图标在按压时放大 2.5%，松开后按弹簧轨迹回到原位。连接行的点击区域不动，悬停箭头右移 3px，自建中继展开时箭头向下。Android 的 `liquidPress` 按下时用 110ms 缩至 0.98，松开时恢复，保持布局和点击范围，跟随系统动画设置。点击、拖动和回弹不延后业务操作。

**The Capability Rule.** 折射只描述源码实际启用的对象与运行条件；共享背景采样不能写成完整内容 backdrop，也不能承诺所有平台效果相同。

## Shapes

Web 输入与证书文本框使用 10px 圆角，文字按钮、步骤和主次按钮使用 24px。步骤编号为圆形，二维码保留白底，更新弹窗 18px。键盘焦点外框 2px、外移 3px，连接行焦点框内移以免被相邻行遮挡。

连接列表外框圆角 28px，图标底圆角为边长的 34%。高亮圆角 22px，四周内缩 6px，不贴外框、不盖分隔线，整行仍能点击。宽度不超过 600px 时，高亮内缩 4px。

Android 主题圆角依次为 8dp、14dp、16dp、24dp、28dp。工作空间和聊天顶栏平铺，主按钮和搜索入口 15dp，聊天输入容器 18dp。用户消息上方两角与左下角 16dp、右下角 8dp；宽度不超过可用宽度的 90% 和 560dp。

## Components

### 按钮

Web 主按钮蓝底，次按钮为玻璃底配内侧亮边，最小高度 46px。保留悬停、焦点、按压和禁用样式，禁用透明度 0.45，步骤导航禁用透明度 0.68。侧栏文字按钮默认透明，辅助页与步骤使用相同的选中配色。

Android `PocketAction` 是 48dp 原生图标按钮，保留中文操作名与禁用语义。0.9.25.6 起，聊天页将电脑连接状态与任务进度分开显示。正常轮询显示「定时更新」；有运行、等待、排队、停止等明确状态时优先显示任务状态。读取失败时才显示重试提示，离线时标明上次状态。

聊天输入框右侧保留 48dp 圆形按钮。电脑确认最后一轮已停止时，在回复后显示停止状态与已知用时，空输入框显示实心三角按钮。允许实时控制且没有排队消息时，点「继续任务」重新核对原对话，再发送一条「继续」。定时读取、已有排队消息或队列未确认时，三角按钮置灰，在停止信息下写明下一步。有文字或附件时仍显示发送；只有可实时控制且有任务编号时才显示停止。未确认的中断、等待审批和旧消息窗口不提供继续操作。项目列表的更新提示只在工作空间显示，不影响聊天页的消息回执。

停在最新消息时，键盘开合和多行输入改变聊天区高度，仍应让最新进度留在输入框上方。向上翻看历史、定位搜索结果或查看审批时，保持原阅读位置；点「跳到最新」后恢复跟随。

### 从工作空间接着做（Android 0.9.28）

- 连接入口先写使用场景：外出使用公网连接，同一 Wi-Fi 或局域网可直连。保留各自的账号和审批条件，不自动切换连接方式。
- 「回到上次对话」放在「全部」筛选下方，用一行显示项目、对话标题和进入箭头。只显示当前电脑上次成功打开、已在在线列表核对且未归档、未等待管理操作的对话。搜索、归档和其他筛选下隐藏。收起搜索时只在列表原本位于顶部时恢复到首行。
- 运行中只显示该对话当前轮次最近公开的动作，例如「正在修改文件」。步数来自实际记录，不推算进度百分比，不把命令参数、输出或推理带到列表。离线时优先显示连接与待核对操作，不重复显示运行进度。
- 运行中输入文字或添加附件后，有两种发送方式时在输入框上方显示「立即补充 / 排队发送」分段控件。选中态含图标、文字、底片及选中语义。只有一种时显示该方式；未声明时显示「由电脑决定补充或排队」。手动选择失效时禁用发送，保留草稿，要求重新选择。分段和发送触控区至少 48dp，窄屏大字、键盘弹出时仍需完整可点。
- 聊天正文只由对话记录显示，回执不再另画一条正文。最新一次发送按消息标识匹配，在原消息旁显示状态；队列行自带状态，不重复提示。未匹配时，成功回执单独显示至多 5 秒。不要按文字去重，用户可以主动连发相同内容。「已加入电脑队列」只代表排队，「电脑已接收」不代表执行完成。断线后保留「查看」和下一条草稿，待核对时不自动重发。
- 发送中区分等待电脑接收、电脑正在处理、送达待核对和明确拒绝。电脑确认仍在处理时显示进度，不提示用户重发或清除记录；只有结果不明时才提示核对。明确拒绝后恢复原对话的草稿，不替换用户正在编辑的下一条。
- 同一对话有多条待处理请求时只展开一条，显示「第几条，共几条」。点「全部请求」按摘要选择，选中不等于批准。必须回到当前请求确认具体操作；离线、查看旧历史、请求失效或操作结果未明时不可提交审批。

### Android 0.9.29：阅读优先

本节更新此前版本的 Android 外观约定。保留已经熟悉的筛选、发送和审批位置，减少连续玻璃容器，给对话内容和操作结果更多空间。Web 的材质规则不变。

- 页面使用冷灰 `#F4F5F8` / 石墨 `#17181C`，操作蓝 `#005CBF` / `#82B9FF` 用于主要动作、选中、链接及运行状态。时间和目录用中性辅助色；成功、等待、错误保留语义色和文字。正文、状态、辅助说明对实际底色的目标对比度不低于 4.5:1。
- 工作空间用两行显示标题和当前电脑，工具及外观保留独立点击区。搜索、新建和筛选不再共用高光外框。主按钮默认无阴影，按下 1dp；筛选点击切换 200ms。项目间留 14dp，项目内连续排列；对话标题 15sp、状态 13sp、时间 12sp。
- 「刚完成」按时间排列，点「全部来源」可按项目、目录、独立对话筛选。重名项目补上能区分的短路径，不靠颜色或猜测标题区分。长按可核对来源；切换电脑、离开筛选或来源消失时复位。
- 用户气泡右对齐，不重复标「你」；每轮首条助手回复标 Codex，后续仍可逐条复制。同轮间距 8dp、换轮 20dp。正常执行组折叠为一行，失败和图片保留提示；展开后命令输出用实色底、等宽字，不嵌套多层卡片。配置行合并模型、推理和权限，选择同时使用底色、描边和勾号。
- 点「查看图片」或排队消息的缩略图进入预览，缩放、重置在图下方，关闭后回到输入区。仅用电脑明确授权的图片；未公开的排队图片只显示数量，不能从文字路径猜测。超大历史仅载入部分时明确说明，不宣称已经同步完整。
- 排队菜单按当前记录和电脑能力呈现。纯文字可编辑，符合条件时可引导或另开侧边草稿；单段文字配可预览项目图时只改文字，保留原图和顺序。移出需确认，过期操作禁用，结果未明不自动重发。「关闭手机排队」只影响这台手机的当前对话，不改电脑设置和现有队列。
- 连接方式整行可点，先交代适用场景，再说明账号要求；工具页使用紧凑的分组列表。验证 320 / 360 / 390dp、明暗主题、1.0 / 1.3 / 1.5 倍字体、长电脑名与模型名，单独检查键盘展开、错误、空结果和返回后的草稿。

### 0.9.30：连接、发送与版本切换

- 工作空间和动态页用一条可点击的轻提示说明连接器较旧或未报告版本，不遮挡操作。连接诊断显示本次连接实际报告的版本和构建号；切换电脑、断开后不沿用旧信息。不用下载版本推断正在运行的版本。
- 「电脑已连接」只表达通信状态。聊天页优先显示任务、审批和回执；空闲并确认可写时才标「可发送」。读到历史但未确认写入能力时说明发送可能排队；只读时保留输入、禁用发送并提供「刷新对话」。电脑拒绝后，重复读取同一可写状态不算恢复，刷新与重连均不自动发草稿。
- 电脑端明确区分「已下载」「仍在运行」和「已切换」。校验成功后提供切换步骤，不自动执行安装包。检测到另一份连接器时由用户决定保留原窗口或退出原连接器后重试，不关闭 Codex。

### 标签与筛选

Web 连接状态在独立的玻璃底上同时显示圆点和文字。Android 的「全部 / 运行中 / 待我处理 / 刚完成」与外观选择共用 `liquidSelection`。选中底片按实际各项宽度和阅读方向插值，筛选直接读取分页位置；拖动、回弹和点击都不另存选中索引，保留数量和选中语义。窄屏、大字或三位数计数时将数量放到标签下方。工作空间与任务动态使用同一项目／对话名称匹配规则，去除搜索词首尾空格；筛选及项目数量按匹配结果计算。项目归属按电脑与项目 ID 判断，同名项目不跨电脑混合；不将名称搜索称为聊天正文全文搜索。

「刚完成」平铺当前电脑最近 24 小时完成的对话，按完成时间从新到旧显示标题、项目与时间，避免用户再去找原项目。蓝点只代表未查看；打开后返回仍保留原筛选和对话。新的运行开始时移出，完成后按新时间重新排列。出错、停止、仅有空闲状态或仅改名的对话不作为新完成。已归档视图不显示第四项，进出归档从「全部」开始。

### 卡片与容器

Web 内容段落用上下分隔线和纵向 24px 留白，窄屏为 16px。Android 在少量操作控件保留局部材质，正文、顶栏和工具行不加玻璃。项目标题、工具和账号列表按连续行浏览，不给每一行再套容器。工具按“项目、扩展、任务与用量”分组；缺少额度或状态数据时不显示虚构数值。

### 输入与字段

Web 输入框保留输入底色和细线，聚焦切换较实玻璃与蓝边，键盘焦点外框仍可见。Android 工作空间搜索入口最小高度 48dp，展开后输入框圆角 16dp；聊天输入使用实色 `surface`，单行提示与 48dp 发送按钮垂直居中，保留附件、草稿、发送与停止的真实状态。错误通过实际文案与状态色呈现。中继地址和证书错误保留在该表单中；本机服务不可达和保存后的连接故障使用全局错误。证书文件由中文按钮打开真实原生选择器，文件名通过文本节点呈现；取消选择不改变已读入内容。

### 操作结果与风险提示

- 读取中、没有记录、筛选无结果、读取失败分别呈现。连接状态读取失败时隐藏不可用的二维码，旧配对页禁用复制和撤销，恢复后重新按服务返回值渲染。二维码过期不能继续提供复制。版本信息与检测更新放在一起，未检查不显示已是最新版。
- 账号管理切换状态保留关键词。重置密码失败保持弹窗和错误说明，服务确认成功后退出并刷新。未授权、请求进行中和数据不全时不得仅靠改变前端样式假装成功。
- 公网登录遇到手机绑定冲突时，在原表单内解释重装、清除数据与换机的区别，只显示服务允许的恢复方式。等待期间给出核对码、有效期、撤回和确认后登录入口，不反复提交密码。审批端按行展示账号、申请手机、有效期和换绑影响，长机型允许换行；核对码不足 6 位时禁用确认，错码在弹窗内提示，修改后清除错误。恢复申请与注册审批分开处理，避免把批准注册误当成换绑授权。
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

桌面步骤以编号、文字与选中玻璃共同指示当前位置，未满足条件的步骤保持禁用；窄屏使用横向步骤。Android 顶栏与输入区以实色保证阅读，筛选用滑动底片，用户记录和助手正文保留阅读层级；配置、更多操作、审批与电脑切换延续真实逻辑。

旧版 sidecar 含八个独立 HTML / CSS 外观样例，类名以 `ds-` 开头，明暗、焦点与响应规则只反映旧版。样例不调用服务、不加载光学模块、不模拟连接成功；Android 记录结构化原生参数，不以 HTML 冒充原生绘制。

## Do's and Don'ts

### Do:

- **Do** 使用对应平台和明暗主题的颜色角色，并保留中文、Codex Pocket 名称与品牌图标。
- **Do** 让 Web 导航、搜索、筛选和输入承担玻璃质感，保持长篇正文清楚、二维码白底。
- **Do** 保留 Web 的键盘焦点、禁用状态以及减少动态、减少透明度和强对比处理。
- **Do** 按实际浏览器与 Android API 分级核对效果，并保留 bilalgursen/liquid-glass 的来源和 MIT 许可。

### Don't:

- **Don't** 把所有大面板、正文或控件都加上 SVG 折射。
- **Don't** 将 Android 共享绘制背景描述为对完整页面内容的实时 backdrop 采样。
- **Don't** 宣传 Chromium、WKWebView / Safari 与各 Android 版本拥有完全相同的折射。
- **Don't** 生成未实现的色阶、默认 Material 参数、动画或跨平台单位换算。
- **Don't** 把静态外观、截图存在或源码核对写成业务成功、运行验收或 Windows 实机通过。
