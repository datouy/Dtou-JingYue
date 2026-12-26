# Dtou 静阅 - iPhone（iOS）系统级域名过滤版

这是给**未越狱 iPhone** 使用的版本，走第 1 条路线：系统级 DNS / 域名过滤。

它和 Android 版不是同一种东西：Android 版通过 LSPosed 注入宿主进程直接改广告判定；
iOS 普通 App 不允许这种注入，所以这个版本只能在网络层拦截广告/跟踪域名。

## 包里有什么

- `DtouJingYue-AdGuard-DNS.mobileconfig`：iPhone 可直接安装的加密 DNS（DoH）配置描述文件，
  把系统 DNS 指向 AdGuard DNS，由 AdGuard DNS 过滤广告/跟踪域名（包含本目录清单里的字节跳动/穿山甲广告域名）。
- `rules/domains.txt`：纯域名清单，适合 NextDNS Denylist / AdGuard Home 手动导入。
- `rules/adguard.txt`：AdGuard 语法规则，适合 AdGuard Home / AdGuard Pro / AdGuard DNS 用户规则。
- `rules/surge-loon-stash.conf`：Surge / Loon / Stash 域名规则。
- `rules/quantumultx.conf`：Quantumult X `[filter_local]` 规则。
- `rules/NOTICE.md`：规则来源与 GPL-3.0 许可说明。

## 最简单的用法：直接安装 DNS 配置

1. 把 `DtouJingYue-AdGuard-DNS.mobileconfig` 发到 iPhone（隔空投送、文件 App、iCloud、聊天工具或任意 HTTPS 链接均可）。
2. 在 iPhone 上点开它，系统提示“已下载描述文件”。
3. 打开 **设置 → 通用 → VPN 与设备管理**（部分系统版本在“设置”顶部会直接出现“已下载描述文件”）。
4. 选择 **Dtou 静阅 - AdGuard 加密 DNS 过滤 → 安装**，输入锁屏密码并确认安装。
5. 打开番茄免费小说 / 番茄畅听 / 红果免费短剧 / 红果免费漫剧，彻底划掉后台再重新打开。

这个描述文件没有经过 Apple 开发者证书签名，iOS 可能显示“未签名”提示；个人设备本地安装可以继续。

卸载/关闭：**设置 → 通用 → VPN 与设备管理 → 选择该描述文件 → 移除描述文件**。

## 可以拦截什么，不能拦截什么

可以：

- 拦截广告 SDK / 穿山甲（Pangle）/ 广点通等**独立广告域名**的 DNS 解析；
- 对系统内所有 App 和 Safari 生效，Wi-Fi 与蜂窝网络都生效；
- 安装简单，不需要越狱、不需要每台设备重新打包。

不能：

- 不能像 Android LSPosed 模块那样改 App 内部的广告判定；
- 番茄/红果自己的服务端广告如果和正文共用 `fqnovel.com`、`zijieapi.com` 等主域名，
  只靠 DNS 很难只拦广告不伤正文；因此清单**刻意不拦截主站 API 域名**；
- 信息流里由主 App 自己渲染的广告、服务端下发的广告位可能仍然出现；
- 广告域名会变化，这是一份基础清单，不保证覆盖全部广告。

如果安装后出现无法登录、图片加载失败、播放失败等，请立即在“VPN 与设备管理”中移除描述文件。

## 高级用法：在你已有的 iOS 代理工具里用规则

- **Surge / Loon / Stash**：把 `rules/surge-loon-stash.conf` 的内容放进本地规则；
  Loon 旧版本如果不支持 `DOMAIN-WILDCARD`，删掉对应通配行即可。
- **Quantumult X**：把 `rules/quantumultx.conf` 里的规则复制进 `[filter_local]`。
- **NextDNS**：登录 NextDNS 控制台，把 `rules/domains.txt` 里的域名加入 Denylist。
- **AdGuard Home / AdGuard Pro**：把 `rules/adguard.txt` 作为自定义过滤规则导入。

注意：Surge/Loon/Stash/Quantumult X 的规则文件需要对应 App 已经安装并启用；
普通用户直接用上面的 `.mobileconfig` 更省事。

## 重新打包 iOS 过滤包

在项目根目录运行：

```powershell
.\ios\build-ios.ps1
```

会校验 `mobileconfig` XML，并生成：

- `dist/DtouJingYue-iOS-v1.0.0.zip`
- `dist/DtouJingYue-AdGuard-DNS.mobileconfig`
- `dist/SHA256SUMS-iOS.txt`

这个打包只依赖 PowerShell，Windows / macOS / Linux 上都能重新生成；真正上架 App Store 的原生 iOS App
需要 macOS + Xcode + Apple Developer 签名，不在这个 DNS 过滤包范围内。
