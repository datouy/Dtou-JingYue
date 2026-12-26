# Third-Party Notices

Dtou 静阅（JingYue）的 hook 目标清单与实现思路参考了以下开源项目。它们的许可证与版权声明保留如下。

## afwfv/FanqieHook（MIT）

- 仓库：https://github.com/afwfv/FanqieHook
- 使用内容：dragon 基线（番茄小说 / 红果短剧）的 hook 目标集合、广告位拦截 / 激励位放行策略、
  DexKit 字段反查与接口反查方案、HookManager / ClassResolver 的隔离与摘要设计、ModuleLog 三路日志。

```text
MIT License

Copyright (c) 2026 afwfv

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

## miskey0319-droid/hongguo-noad-lsposed（MIT）

- 仓库：https://github.com/miskey0319-droid/hongguo-noad-lsposed
- 使用内容：红果免费短剧 / 红果免费漫剧（同一套代码）的规则表：短剧中插、开屏、暂停、banner、
  听书贴片、激励入口与免广告权益判定方法清单。

```text
MIT License

Copyright (c) 2026 miskey0319 (小满 & miskey0319)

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

## guoxpeng/fanqie-purify（MIT）

- 仓库：https://github.com/guoxpeng/fanqie-purify
- 使用内容：番茄畅听（com.xs.fm）的广告位总闸类（com.dragon.read.base.ad.AdConfigManager）、
  被动广告位黑名单、AdLynxHelper 场景闸门与返回值常量、解锁时长弹窗 / 贴片容器 / 广告 Activity 前缀、
  AudioAdManager.interceptStartPlay、ListenTimeAdFreeInfo / ListenTimeManager / AdImpl 时长入口。

```text
MIT License

Copyright (c) 2026 guoxpeng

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

## lnzx/Peeler

- 仓库：https://github.com/lnzx/Peeler
- 使用内容：「hook Gson.fromJson，按字段存在性识别广告设置模型并把开关字段置 false」的思路与字段路径
  （本仓库用 Java 重新实现）。

## LuckyPray/DexKit（LGPL-3.0）

- 仓库：https://github.com/LuckyPray/DexKit
- Maven：`org.luckypray:dexkit:2.0.4`，作为独立依赖打包（`libdexkit.so` 原样随 APK 分发）。
- 本项目未修改 DexKit；若再分发修改版 DexKit，请遵循 LGPL-3.0。

## AdGuard Filters（GPL-3.0，仅 iOS 规则数据）

- 仓库：https://github.com/AdguardTeam/AdGuardFilters
- 使用内容：`ios/rules/` 中的字节跳动 / 穿山甲（Pangle）与广点通广告域名，筛选自
  AdGuard Mobile Ads filter 与 AdGuard DNS filter。
- 许可证：GNU General Public License v3.0，https://github.com/AdguardTeam/AdGuardFilters/blob/master/LICENSE
- 说明：仅作为 iOS 域名过滤规则数据使用；相关规则文件沿用 GPL-3.0，Android 模块代码不受影响。

## 其他

- libxposed API 102（`io.github.libxposed:api:102.0.0`）：compileOnly，运行时由 LSPosed 框架提供。
