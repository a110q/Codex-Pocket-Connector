# 第三方说明

本项目是独立社区项目，使用用户已经安装、登录的 Codex，不分发 Codex 程序或账号。OpenAI、Codex 等商标属于各自权利人。

- Windows WebView2 头文件保留在 `desktop/windows/webview2/`，遵循其中 Microsoft 原始许可证。
- Node 依赖由 `package-lock.json` 锁定，包括 ws、qrcode 及传递依赖，遵循各自软件包许可证。
- 安卓使用 AndroidX / Compose、Kotlin Coroutines、OkHttp、ZXing Android Embedded、Markwon 等组件，遵循各自许可证，版本见 Gradle 配置。
- 安卓更新清单使用 Bouncy Castle 轻量密码 API 验证 Ed25519 签名，遵循 Bouncy Castle License，版本见 Gradle 配置。
- 品牌图由维护者提供；文档示意图使用虚构项目、对话和设备名称。

再分发时请保留相关组件版权和许可证声明。


## dsh-TUI — Gentle Mist Blue 主题参考

界面主题色参考 https://github.com/ccch1mneyyy/dsh-TUI 的 `src/theme.ts`，提交 `bf8a23c717c7b066190ceb39420cb80614fbc184`。布局及 POCKET 像素字标为本项目实现，未引入运行依赖或 DeepSeek 标识。

MIT License

Copyright (c) 2026, chimney (ccch1mneyyy)

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Lucide

电脑连接器内嵌的连接方式、方向、提示、终端及辅助导航图标取自 `lucide-static` 0.468.0，按本项目的尺寸和颜色显示，不加载外部脚本。

```text
ISC License

Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part of Feather (MIT). All other copyright (c) for Lucide are held by Lucide Contributors 2022.

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
```

## Liquid Glass UI

来源：https://github.com/bilalgursen/liquid-glass/tree/eb79ea775ff7f099145a2731c4468dc756337fbf/src/components/liquid-glass 。桌面 `liquid-glass.js` 来自 `controls/glass/physics.ts` 与 `refractionMap.ts`，去除类型、封装为本地脚本。`GlassTabs`、`GlassLens`、`GlassButton` 的交互适配为原生 DOM 与 Compose 控件；Android 着色器移植圆角折射公式，颜色参考 `tokens.ts`。未引入 React、UI SDK 或远程脚本。

```text
MIT License

Copyright (c) 2026 Bilal Abdullah Gürşen

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Glisse optical glass （历史版本）

桌面玻璃折射使用 Glisse 的 `lens.ts`、`spring.ts`、`svg.ts`，移除 TypeScript 类型并封装为 `glass-optics.js`。来源：0kzh/glisse，固定提交 `91ea5e93786588b57c952ba28add1a4192caecc0`。Android 绘制为本项目独立实现；不依赖 React。

```text
MIT License

Copyright (c) 2026 Kelvin Zhang

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
