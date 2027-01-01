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

## AdGuard Filters / AdGuardSDNSFilter（GPL-3.0，规则数据）

- 仓库：https://github.com/AdguardTeam/AdGuardFilters
- 仓库：https://github.com/AdguardTeam/AdGuardSDNSFilter
- 使用内容：`ios/rules/`、`android/` 和 Android 免 root APK 的扩展域名规则，筛选自
  AdGuard Mobile Ads、AdGuard Chinese filter 与 AdGuard DNS Filter。
- 许可证：GNU General Public License v3.0，https://github.com/AdguardTeam/AdGuardFilters/blob/master/LICENSE
- 说明：仅作为域名过滤规则数据使用；相关规则文件与内置规则数据库沿用 GPL-3.0，过滤程序代码不受影响。


## heiher/hev-socks5-tunnel（MIT）及其内嵌子模块

- 仓库：https://github.com/heiher/hev-socks5-tunnel
- 使用内容：免 Root 版本的本地 VPN TUN -> SOCKS5 透明转发原生库（nonroot/src/main/cpp/），包含其源码树内嵌组件：
  - src/core（核心网络适配，MIT）
  - third-part/lwip（lwIP TCP/IP 协议栈，BSD-3-Clause）
  - third-part/yaml（libyaml 配置解析，MIT）
  - third-part/hev-task-system（协程任务调度，MIT）
- 本项目仅裁剪非 Android 平台编译入口（不打包 Windows wintun 驱动），保留各组件 LICENSE 文件于源码目录。

```text
Copyright (c) 2022 hev

Permission is hereby granted, free of charge, to any person obtaining a copy of
this software and associated documentation files (the "Software"), to deal in
the Software without restriction, including without limitation the rights to
use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
of the Software, and to permit persons to whom the Software is furnished to do
so, subject to the following conditions:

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

lwIP BSD 3-Clause License（nonroot/src/main/cpp/third-part/lwip/LICENSE 同步保留）：

```text
Copyright (c) 2001, 2002 Swedish Institute of Computer Science.
All rights reserved.

Redistribution and use in source and binary forms, with or without modification,
are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice,
   this list of conditions and the following disclaimer.
2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.
3. The name of the author may not be used to endorse or promote products
   derived from this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE AUTHOR ``AS IS'' AND ANY EXPRESS OR IMPLIED
WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT
SHALL THE AUTHOR BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT
OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING
IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY
OF SUCH DAMAGE.
```

## 其他

- libxposed API 102（`io.github.libxposed:api:102.0.0`）：compileOnly，运行时由 LSPosed 框架提供。
