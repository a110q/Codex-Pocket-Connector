---
name: Codex Pocket
description: 冷银白与蓝黑底上的液态玻璃工作界面，按浏览器和 Android 系统能力分级呈现。
colors:
  bg: '#f0f3f8'
  bg-dark: '#10141c'
  paper: '#fff'
  paper-dark: '#303946'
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
  line: '#8b9bb332'
  line-dark: '#a0b1cb30'
  hover: '#ffffff9c'
  hover-dark: '#ffffff12'
  input: '#ffffff73'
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
  glass: '#ffffff66'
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
typography:
  body:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 14px
    lineHeight: 1.65
  display:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 56px
    fontWeight: 750
    lineHeight: 1.05
    letterSpacing: -2px
  page-title:
    fontFamily: -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif
    fontSize: 28px
    fontWeight: 650
    lineHeight: 1.4
    letterSpacing: -.6px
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
  field: 16px
  text-button: 18px
  navigation: 20px
  control: 24px
  panel: 28px
  sidebar: 30px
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
    padding: 10px 22px
  button-primary-hover:
    backgroundColor: '{colors.blue-hover}'
  button-secondary:
    backgroundColor: '{colors.glass-solid}'
    textColor: '{colors.ink}'
    typography: '{typography.button}'
    rounded: '{rounded.control}'
    padding: 10px 22px
  button-secondary-hover:
    backgroundColor: '{colors.paper}'
  button-text:
    backgroundColor: transparent
    textColor: '{colors.muted}'
    typography: '{typography.caption}'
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
    typography: '{typography.compact}'
    rounded: '{rounded.navigation}'
    padding: 12px
  navigation-selected:
    backgroundColor: '{colors.glass-solid}'
    textColor: '{colors.blue}'
  status:
    backgroundColor: '{colors.glass}'
    textColor: '{colors.muted}'
    typography: '{typography.caption}'
    rounded: '{rounded.control}'
    padding: 7px 13px
  status-online:
    backgroundColor: '{colors.success-bg}'
    textColor: '{colors.green}'
  card:
    backgroundColor: '{colors.glass}'
    textColor: '{colors.ink}'
    rounded: '{rounded.panel}'
    padding: 28px
  connection-modes:
    backgroundColor: '{colors.glass}'
    textColor: '{colors.ink}'
    rounded: '{rounded.panel}'
---

# Design System: Codex Pocket

## Overview

**Creative North Star: "随内容浮起的玻璃工作台"**

Codex Pocket 以“随内容浮起的玻璃工作台”为北极星：冷银白与蓝黑背景托起半透明的导航、胶囊控件和输入区，蓝色指向可以执行的操作。柔和磨砂、连续亮边和短促的状态变化形成轻盈的层次，让项目、对话和审批保持清楚。

延续 Codex Pocket 名称、品牌图标、中文界面与系统字体。连接首页当前使用系统字体排出的 Pocket 字样；项目和对话继续使用紧凑的分组与连续内容行。长篇助手回复平铺，用户记录用浅色容器区分，玻璃主要服务于操作区域。

平台共享颜色角色与操作秩序，光学效果按实际能力分级：Web 小控件在 Chromium 上可加 SVG 折射，WKWebView / Safari 保留磨砂；Android 采样共享绘制背景，并按系统版本选择边缘变形、模糊或半透明材质。

**Key Characteristics:**

- 亮暗主题按语义角色配对，文字、操作和状态保持可辨认。
- 玻璃导航、胶囊筛选和较实的输入区形成有职责的层次。
- 正文与控件文字不随自身玻璃背景一起模糊。
- Web 使用 px，Android 使用 dp / sp，光学能力按平台记录。

记录对象为（0.9.22 / build 69）。用户已选择更新原文件；旧版保留在 `docs/design-history/0.9.21/DESIGN.md` 与同目录的 `impeccable-design.json`。本轮视觉方向以用户指定的 Glisse 苹果液态玻璃和 `.impeccable/surfaces/liquid-glass.md` 为准；`PRODUCT.md` 的名称、中文与功能约束继续适用，旧视觉参考保留为历史。

参数依据 `connector.html`、`glass-optics.js` 及 Android 的 `DesignSystem.kt`、`LiquidGlass.kt`、`ConnectionScreens.kt`、`WorkspaceScreen.kt`、`ChatComponents.kt`、`MainActivity.kt`。Glisse 固定提交为 `91ea5e93786588b57c952ba28add1a4192caecc0`，MIT 版权及许可保留在 `glass-optics.js` 与 `THIRD_PARTY_NOTICES.md`；Android 为独立原生实现。玻璃实现无新增运行依赖。

视觉证据位于 `design/review/0.9.22/`，来自真实浏览器、Android API 34 中文模拟器及本轮隔离 macOS 应用；主任务已实际打开检查，包含亮暗、窄屏、连接、搜索、聊天、设置、长文本、错误与完整键盘状态。动态和业务验收记录见 `docs/verification-0.9.22.md`；独立视觉首轮返回 fix，修后原生文件选择、读取与取消复验通过，最终独立结论为 disposition: ship，可本地交付，范围见同截图目录的 `finish-review.md`。Windows、Android 旧系统与用户真机未实测；来源与源码校验摘要见 sidecar 的 `extensions.provenance`。

## Colors

颜色以冷银白、蓝黑与操作蓝组成；透明色保留源码中的八位十六进制写法。YAML 是 Web 颜色的规范来源：无后缀为亮色，`-dark` 为暗色，`blue-hover` 为主按钮悬停色。Android 实际颜色独立保存在 sidecar 的 `extensions.native.android`，不强行与 Web 数值合并。

### Primary

- **深蓝操作色 / 冰蓝操作色：** `blue` 用于主按钮、当前步骤与入口动作，`on-blue` 为其前景。`focus` 单独描述键盘焦点，亮色不与按钮蓝混为一个值。
- **浅蓝强调面：** `pale` 用于提示与步骤标记，不替代玻璃底层材质。

### Neutral

- **冷银底 / 蓝黑底：** `bg` 承载页面，`paper` 用于较实工作面及降级。
- **墨色正文 / 冰白正文：** `ink` 承载主要信息，`muted` 承载说明，不降低整块文字透明度来制造玻璃感。
- **清透玻璃 / 实感玻璃：** `glass` 为导航和面板底色，`glass-solid` 为选中项、次按钮与聚焦输入底色。
- **连续亮边 / 弱下沿：** `rim` 与 `rim-low` 形成边缘，`drop` 为阴影颜色；`line` 为分隔及描边，`input` 与 `hover` 保留独立角色。

### 状态色

成功使用 `green` 与 `success-bg`；错误使用 `error`、`error-bg` 与 `error-line`。Android 等待处理使用 `tertiary`。这些是状态语义，不作为额外品牌色；未使用的变量不提升为 token，不合成源码中没有的色阶。

**The Contrast Rule.** 玻璃先保证文字、状态和焦点可辨认，再呈现透明与折射；二维码保留白底。

## Typography

**正文字体：** Web 使用 YAML 中的系统字体栈，Android 使用 `FontFamily.SansSerif`，不增加字体依赖。**等宽字体：** Web 证书文本域为 `ui-monospace, monospace`，Android 执行输出为 `FontFamily.Monospace`；不据此宣称全部路径和版本均为等宽。

- **品牌字样：** Web `display` 对应当前 Pocket 文本，窄屏为（46px）、字距（-1.7px）。Android 连接首页引用 Material `displayMedium`，显式使用 Bold 与字距（-1.5sp）；项目未重定义该角色，不编造其字号。源码保留的像素字标函数不代表当前连接选择页正在使用它。
- **标题：** Web `page-title`、`section-title` 用于功能页与分组。Android `titleLarge` / `titleMedium` 为（22sp / 30sp）、（16sp / 24sp），均为 SemiBold。
- **正文：** Web `body` 与 `compact` 区分正文及表单导航。Android `bodyLarge`、`bodyMedium`、`bodySmall` 为（15sp / 24sp）、（14sp / 22sp）、（12sp / 18sp）。
- **按钮与说明：** Web `button`、`caption` 对应动作与辅助说明。Android `labelLarge` 为（14sp、Medium），未显式设置行高，sidecar 同样省略。
- **聊天局部值：** 用户正文（15.5sp / 23.5sp），输入正文（15sp / 22sp），不提升为所有页面的字号。

**The Units Rule.** Web px、Android dp / sp 和截图像素分别记录，不用截图尺寸推算跨平台 token。

## Layout

桌面为有外边距的双列工作台：基础侧栏（244px），外边距与列间距（16px），主区域最大宽度（1000px）、基础内边距（16px 32px 36px）。侧栏吸附于顶部（16px），保留与视口边缘的空气。连接方式使用单列面板，三行共用外框，以内部细分隔线区分。

Web 实际响应条件见 sidecar 的 `extensions.breakpoints`：达到（1600px）增加主内容上下留白；不超过（1100px）侧栏缩到（220px）；（721–950px）调整连接行并上下排列配对区；不超过（720px）侧栏移至顶部、步骤横排、行内动作移至说明下方；（480px）处理设备行换行，（380px）进一步收紧布局。YAML 间距均为 CSS px，不把这些阈值套到 Android。

Android 连接页外边距为横向（20dp）、纵向（16dp），连接面板内部保持整行入口。工作空间顶栏外边距为横向（12dp）、纵向（8dp），最小高度（76dp）；筛选条横向外边距（16dp）、内部留白（4dp），项目列表保持分组标题与连续行。主要图标动作、筛选和发送区域使用（48dp）尺寸或最小高度。

聊天顶栏可用宽度小于（480dp），或字体缩放大于（1.2）时，将电脑信息另起一行；聊天配置行在字体缩放大于（1.2）时改为两行。保留系统状态栏、导航栏及键盘留白。空态和错误态使用真实状态文案。

## Elevation & Depth

深度由透明底色、背景采样、连续亮边与柔和投影共同形成。普通玻璃面板已有静态磨砂和投影；正文与控件文字绘制在玻璃背景处理之后，保持自身清楚。

### Web 玻璃

侧栏使用（28px）模糊与（1.2）饱和度，连接面板与卡片使用（28px）模糊与（1.15）饱和度。小控件基础为（16px）模糊与（1.12）饱和度；弹窗为（32px）模糊，遮罩为（6px）。

SVG 折射仅尝试用于 `.nav`、`.text-button`、`.mode-icon`、`.icon-box`、`.status`、`.secondary`，其中导航与侧栏文字按钮仅选中项启用。还须满足 Chromium 用户代理、模块存在、控件可见以及无减少动态 / 透明度、强对比或强制颜色偏好。大面积侧栏、卡片与连接列表保留静态磨砂。WKWebView / Safari 使用 `-webkit-backdrop-filter` 的磨砂路径，不承诺 SVG backdrop 折射。

镜片采用源码参数：强度（1.35）、色散（0.3）、相对深度（0.25）、深度上限（28）、初始更新量（0.65）；其余选项见 sidecar。尺寸、状态、主题、字体就绪等事件合并安排适配，页面隐藏时不安排新帧；没有持续运行的光学动画循环。

Web 减少动态时取消 CSS 动画、过渡与位移并停用镜片；减少透明度或提高对比时使用较实底色、移除滤镜与背景色晕；不支持 backdrop-filter 时使用较实底色；强制颜色模式使用系统色与可见边框。光学初始化失败时释放镜片，保留 CSS 材质。

### Android 玻璃

`PocketBackdrop` 只将绘制的渐变背景记录到共享 `GraphicsLayer`，`pocketGlass` 按窗口坐标采样。列表、正文和控件没有进入这份采样，因此不是任意页面内容的完整 backdrop。绘制顺序为裁切、背景采样、色层、内容和亮边，不模糊自身文字。

- **API 33+：** 模糊与 `RuntimeShader` 串联，产生圆角边缘的采样偏移。
- **API 31 / 32：** 使用 `BlurEffect`，保留磨砂与亮边。
- **API 29 / 30：** 无上述 RenderEffect，保留共享背景、半透明色层与亮边。

基础模糊（22dp）；普通玻璃亮 / 暗色层透明度（0.55 / 0.64），`strong` 为（0.86 / 0.88）；亮边宽（0.8dp）、内缩（0.65dp）。Android `surfaceTint` 为透明，不推测 Material 默认阴影或弹窗效果。源码未显示与 Web 相同的减少透明度 / 强对比偏好分支，不作为原生已实现能力。

### 投影与动作

sidecar 的 `extensions.shadows` 保存侧栏、面板、选中控件、主次按钮、二维码与弹窗的完整 CSS 投影。Web 状态过渡（0.2s）、按压缩放（0.98）；连接行按压只改变色面，箭头悬停位移（3px）。Android 筛选选中底色使用 `spring(stiffness=500f)`，不填写未显式设置的阻尼、时长或全局按压缩放。

**The Capability Rule.** 折射只描述源码实际启用的对象与运行条件；共享背景采样不能写成完整内容 backdrop，也不能承诺所有平台效果相同。

## Shapes

Web 圆角角色见 YAML：输入、文字按钮、步骤导航、胶囊动作、面板与侧栏分别保留实际值。连接列表内部行不另加圆角；编号为圆形，图标容器保持独立圆角。二维码白底容器圆角（22px）；窄屏面板与侧栏为（26px）。键盘焦点外框（2px）、外移（3px）。

Android 主题圆角依次为（6dp、10dp、18dp、28dp、32dp）。`pocketGlass` 默认（24dp），实际连接面板与工作空间顶栏（28dp）、筛选外框（26dp）及选中胶囊（22dp）、项目标题（18dp）、聊天顶栏（26dp）、输入容器（28dp）。用户记录上方两角与左下角（22dp）、右下角（8dp）。发送按钮（48dp）配（24dp）圆角；聊天输入描边默认（1dp、透明）、聚焦（2dp、主色）。

## Components

### 按钮

主按钮为蓝色胶囊，次按钮为较实玻璃。Web 形状、文字与留白见 YAML，最小高度（46px）；保留悬停、焦点、按压和禁用样式，禁用透明度（0.45）。主按钮悬停改变颜色与投影，次按钮变为工作面底色；侧栏文字按钮默认透明，当前页使用较实玻璃与蓝字。

Android `PocketAction` 为（48dp）图标动作，普通底色为 `surface` 的（0.48）透明度，禁用底色为（0.24）。发送按钮随真实草稿、运行及连接状态切换发送、停止和禁用，不描述为每个按钮都有独立折射。

### 标签与筛选

Web 连接状态为带圆点的玻璃胶囊，在线时使用成功色与文字。Android 为“全部 / 运行中 / 待我处理”三段筛选，选中底色为 `surface` 的（0.92）透明度，携带选中语义与数量，并与横向分页联动。

### 卡片与容器

Web 侧栏、单列连接面板、卡片和弹窗使用各自玻璃层。连接方式整行可点击，保留标题、说明与动作。Android `PocketGlassPanel` 封装共享背景材质；项目标题使用玻璃，普通对话行与工具记录保留各自容器，不推广为全部内容都有折射。

### 输入与字段

Web 输入框保留输入底色和细线，聚焦切换较实玻璃与蓝边，键盘焦点外框仍可见。Android 搜索圆角（26dp）、最小高度（52dp），普通 / 聚焦底色透明度（0.65 / 0.80）；聊天输入使用 `strong` 玻璃，保留附件、草稿、发送与停止的真实状态。错误通过实际文案与状态色呈现。中继地址和证书错误保留在该表单中；本机服务不可达和保存后的连接故障使用全局错误。证书文件由中文按钮打开真实原生选择器，文件名通过文本节点呈现；取消选择不改变已读入内容。

### 导航与聊天

桌面步骤以编号、文字与选中玻璃共同指示当前位置，未满足条件的步骤保持禁用；窄屏使用横向步骤。Android 顶栏、筛选与输入承担玻璃质感，用户记录和助手正文保留阅读层级；配置、更多操作、审批与电脑切换延续真实逻辑。

sidecar 含八个独立 HTML / CSS 外观样例，类名以 `ds-` 开头，明暗、焦点与响应规则从 Web 源码提取。样例不调用服务、不加载光学模块、不模拟连接成功；Android 记录结构化原生参数，不以 HTML 冒充原生绘制。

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
