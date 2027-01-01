# Dtou 静阅 iPhone 版（不越狱、系统级域名过滤）

这是 iPhone 在不越狱前提下能做到的较强过滤方式：通过系统级加密 DNS 和可导入的广告域名规则工作。
它不能修改红果、番茄 App 内部逻辑，因此无法像 Android root + LSPosed 那样在广告创建前拦截。

## v1.0.5 包含什么

- `DtouJingYue-AdGuard-DNS.mobileconfig`：可直接发到 iPhone 安装的加密 DNS 描述文件，默认使用 AdGuard DNS。
- `rules/domains.txt`：2,078 个域名，一行一个，适合 NextDNS Denylist、RethinkDNS、AdGuard Home。
- `rules/adguard.txt`：2,000+ 条 AdGuard DNS 语法规则，附带字节跳动广告通配兜底。
- `rules/surge-loon-stash.conf`：Surge、Loon、Stash 的完整 `DOMAIN-SUFFIX` 规则。
- `rules/quantumultx.conf`：Quantumult X 的完整 `[filter_local]` 规则。
- `rules/NOTICE.md`：规则来源、上游提交与 GPL-3.0 许可说明。

## 最简单：直接安装加密 DNS 描述文件

1. 把 `DtouJingYue-AdGuard-DNS.mobileconfig` 发到 iPhone。
2. 点击文件，按提示允许下载描述文件。
3. 打开 **设置 → 通用 → VPN 与设备管理**，选择刚下载的 Dtou 描述文件。
4. 点击 **安装**，输入锁屏密码并确认。
5. 彻底划掉红果短剧、番茄小说等 App 后台，再重新打开。

这个描述文件没有 Apple 开发者证书签名，iOS 可能显示“未签名”。个人设备可以选择继续安装。
卸载方式：**设置 → 通用 → VPN 与设备管理 → 选择该描述文件 → 移除描述文件**。

## 已有代理或 DNS 工具时

- **NextDNS / AdGuard Home / RethinkDNS**：导入 `rules/domains.txt`。
- **AdGuard Pro / AdGuard Home**：导入 `rules/adguard.txt`。
- **Surge / Loon / Stash**：使用 `rules/surge-loon-stash.conf`。旧版 Loon 如果不支持 `DOMAIN-WILDCARD`，删除文件末尾的通配规则即可。
- **Quantumult X**：把 `rules/quantumultx.conf` 内容加入 `[filter_local]`。

## 能做到什么

- 拦截独立广告 SDK、穿山甲 / Pangle、巨量引擎、广点通、AdGuard 移动/中文过滤列表中的大量广告与跟踪域名。
- 对 iPhone 上所有 App 和 Safari 生效，Wi-Fi 与蜂窝网络都可用。
- 不需要越狱，不需要重新签名 App。

## 做不到什么

- 不能去除由红果主业务接口下发、和正片共用主域名的站内广告。
- 不能可靠移除「红果优选 / 剧同款好物」商品卡，也不能让「上滑继续观看短剧」广告在渲染前消失。
- 不能拦截 App 内已经缓存的内容、使用固定 IP 或自有 HTTPDNS 的请求。
- 扩展域名库可能误伤少数小众服务；如登录、图片、播放异常，请先移除描述文件或关闭相关规则。

主站域名（例如 `snssdk.com`、`fqnovel.com`、`zijieapi.com` 的主域）不会被整域封禁，否则会影响登录、正文和视频播放。

## 重新打包

```powershell
.\ios\build-ios.ps1
```

产物：`dist/DtouJingYue-iOS-v1.0.5.zip`、`dist/DtouJingYue-AdGuard-DNS.mobileconfig`、`dist/SHA256SUMS-iOS.txt`。
