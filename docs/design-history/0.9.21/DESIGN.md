---
name: Codex Pocket
description: 雾蓝与深蓝灰的紧凑工作界面，自绘像素 POCKET 字标保留品牌。
colors:
  blue: '#3f6cc4'
  blue-dark: '#abc2ec'
  on-blue: '#fff'
  on-blue-dark: '#172c50'
  pale: '#edf3ff'
  pale-dark: '#2b3d58'
  bg: '#f7f9fc'
  bg-dark: '#151c26'
  paper: '#fff'
  paper-dark: '#1c2330'
  ink: '#343945'
  ink-dark: '#e8e6e0'
  muted: '#586274'
  muted-dark: '#aab2c2'
  line: '#dfe5ee'
  line-dark: '#39465a'
  hover: '#e4ecf9'
  hover-dark: '#2a3b54'
typography:
  body:
    fontFamily: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif
    fontSize: 14px
    lineHeight: 1.65
  page-title:
    fontFamily: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif
    fontSize: 26px
    fontWeight: 650
    lineHeight: 1.4
    letterSpacing: -0.4px
  section-title:
    fontFamily: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif
    fontSize: 17px
  compact:
    fontFamily: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif
    fontSize: 13px
    lineHeight: 1.65
  caption:
    fontFamily: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif
    fontSize: 12px
    lineHeight: 1.65
  button:
    fontFamily: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif
    fontSize: 14px
    fontWeight: 550
    lineHeight: 1.65
rounded:
  small: 6px
  navigation: 8px
  control: 12px
  container: 16px
spacing:
  gap-6: 6px
  gap-8: 8px
  gap-10: 10px
  gap-12: 12px
  gap-16: 16px
  gap-20: 20px
  gap-24: 24px
  gap-32: 32px
components:
  button-primary:
    backgroundColor: '{colors.blue}'
    textColor: '{colors.on-blue}'
    typography: '{typography.button}'
    rounded: '{rounded.control}'
    padding: 10px 20px
  button-secondary:
    backgroundColor: '{colors.paper}'
    textColor: '{colors.ink}'
    typography: '{typography.button}'
    rounded: '{rounded.control}'
    padding: 10px 20px
  button-text:
    backgroundColor: transparent
    textColor: '{colors.muted}'
    typography: '{typography.caption}'
    rounded: '{rounded.navigation}'
    padding: 8px 10px
  field:
    backgroundColor: '{colors.bg}'
    textColor: '{colors.ink}'
    typography: '{typography.compact}'
    rounded: '{rounded.control}'
    padding: 10px 13px
  navigation:
    backgroundColor: transparent
    textColor: '{colors.muted}'
    typography: '{typography.compact}'
    rounded: '{rounded.navigation}'
    padding: 12px
  navigation-selected:
    backgroundColor: '{colors.hover}'
    textColor: '{colors.blue}'
  card:
    backgroundColor: '{colors.paper}'
    textColor: '{colors.ink}'
    rounded: '{rounded.container}'
    padding: 24px
---

# Design System: Codex Pocket

## Overview

**Creative North Star: "雾蓝工作台"**

Codex Pocket 以雾蓝强调操作，以浅色工作面和深蓝灰夜间底色承载紧凑内容。保留既有品牌图标；连接首页使用代码绘制的像素 POCKET 字标。

**Key Characteristics:**

- 亮暗色按角色配对。
- 内容以细边框、分隔线和色面分层。
- Web px 与 Android dp/sp 分开记录。

依据：`connector.html`、Android 的 `DesignSystem.kt`、`ConnectionScreens.kt`、`ChatComponents.kt`、`MainActivity.kt`、`WorkspaceScreen.kt`，以及已查看的 `design/review/0.9.21/` 六张桌面/Android 亮暗截图。产品与方向依据为 `PRODUCT.md` 和 `.impeccable/surfaces/connector-html.md`，已核对本轮差异。

参考 `ccch1mneyyy/dsh-TUI` 固定提交 `bf8a23c717c7b066190ceb39420cb80614fbc184`；既有许可见 `THIRD_PARTY_NOTICES.md`。本轮通过代码实现，无新增位图或运行依赖。

## Colors

YAML 保存 Web 实际颜色：无后缀为亮色，`-dark` 为暗色。`blue` / `on-blue` 用于主操作及其文字，`pale` 用于强调面；`bg` / `paper` 分别为页面和工作面，`ink` / `muted` 为正文和说明，`line` 为细线，`hover` 为导航悬停与选中面。Web 焦点复用 `blue`，输入底色复用 `bg`。

原生颜色映射放在 sidecar 的 `extensions.native.android`，保留 Android 容器色差异。不生成源码中不存在的色阶，也不把局部中继图标颜色提升为通用 token。

## Typography

Web 字体栈、字号、显式字重与行高见 YAML；正文、功能页标题、二级标题、表单/导航、辅助文字及按钮分别记录。Android 六个显式主题文字角色在 sidecar 中使用 sp，字体为 `FontFamily.SansSerif`；未配置的属性不推测填入。

POCKET 是图形，不是字体。代码输出按现有实现使用等宽字体；路径和版本仍有系统字体实现，不记录为“已经全部等宽”。

## Layout

Web 的 YAML 间距均为 CSS px；Android 间距独立使用 dp。连接选项合并为单列面板，工作空间使用分组标题与连续内容行。Web 在（720px）及以下将侧栏移到顶部，并把连接行动作移至说明下方。

已实现的常用原生触控区域为（48dp）。系统字体缩放大于（1.2）时，聊天配置行改为两行。截图像素不作为 px、dp、sp 的换算依据。

## Elevation & Depth

普通连接面板和 Web 卡片通过底色、描边和分隔线分层，不设置阴影。弹窗保留既有遮罩与阴影，不推广为普通卡片规则。Android 的 `surfaceTint` 为透明；不推测 Material 弹窗或菜单的默认效果。

## Shapes

Web 圆角角色见 YAML：小标记、导航、控件、容器分别记录。合并连接面板的内部行不设圆角，通用卡片保留容器圆角。Web 常用描边为（1px），键盘焦点外框为（2px）、外移（3px）。

Android 主题圆角独立记录：连接面板、用户记录和输入框使用（12dp），项目标题使用（10dp）。输入描边默认（1dp），聚焦（2dp）。

## Components

- **主次按钮：** 主按钮填充 `blue`，次按钮使用 `paper` 和细描边；最小高度（46px）。侧栏文字按钮透明底、最小高度（48px）。悬停、焦点、按下和禁用样式见 sidecar 的源码提取样例。
- **输入框：** Web 聚焦时切换工作面底色与蓝边；Android 聊天输入框使用独立原生尺寸，配置行保持可点击。
- **导航与卡片：** 当前步骤以编号、底色和文字强调；卡片使用工作面底色与细边框。连接方式共用一个外框，以分隔线区分整行入口。
- **聊天与字标：** Android 用户记录左对齐、占满内容宽度，助手正文平铺；POCKET 仅用于连接首页，由 SVG / Canvas 绘制。

YAML 组件默认描述亮色。sidecar 的六个 HTML/CSS 样例仅展示外观，不连接业务接口；原生数据留在 extensions 中。

## Do's and Don'ts

### Do:

- **Do** 使用对应平台、主题与组件的实际值。
- **Do** 保留中文界面、品牌图标和原创 POCKET 字标。

### Don't:

- **Don't** 将 CSS px、Compose dp/sp 和截图像素混为同一单位。
- **Don't** 将局部颜色、字号或首页布局扩展为全局规则。
