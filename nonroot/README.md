# Dtou 静阅 · Android 免 root 深度过滤版

当前版本 **v1.0.5**，包名 `com.dtou.nonroot`。它通过 Android 自带 `VpnService` 在本机完成广告域名、TLS SNI 和 HTTP Host 过滤，不需要 root、LSPosed、AdGuard 或 RethinkDNS，也不会连接外部 VPN 代理服务器。

## v1.0.5 特性

- **只接管目标 App**：`addAllowedApplication` 仅包含番茄免费小说、番茄畅听、红果免费短剧、红果免费漫剧；其他 App 的流量不进入本 VPN。
- **本地 TUN + SOCKS5 网关**：目标 App 的 TCP 由本地网关决定拒绝或直连；正常连接直接访问原目标，不经过第三方转发。
- **多层规则**：内置 27 条基础规则与 2,051 条增强规则，支持运行中切换增强规则；自动豁免正片视频 CDN、基础服务和主业务域名。
- **直连 IP 识别**：无法在 DNS 层识别的连接会检查首个 TLS ClientHello 的 SNI 或 HTTP `Host`；检查异步进行，命中时不向广告服务器发送任何有效载荷。
- **DNS 与并发保护**：命中规则的 DNS 在本地返回 NXDOMAIN；其他查询优先使用当前物理网络 DNS，再回退阿里 `223.5.5.5` 和腾讯 `119.29.29.29`，并隔离并发事务 ID。
- **实时统计与热刷新**：首页显示放行数、拦截数、最近拦截域名和规则数量；切换增强规则后自动重载，不需要重新授权 VPN。
- **可选的零感广告看护**：在系统无障碍设置中手动开启后，只处理红果短剧/漫剧的开屏、广告容器、流内广告和倒计时；用户主动激励流程会保留。

## 工作方式

- VPN 虚拟接口地址为 `198.18.0.1/30`，MapDNS 地址为 `198.18.0.2`，TUN 流量由项目内的 hev-socks5-tunnel 送入本地 SOCKS5 网关。
- 域名连接在建立上游连接前检查规则；IP 直连连接建立后最多读取首包，识别 TLS SNI、HTTP Host 和受控广告路径，未命中时把已读字节按原顺序全部转发。
- SNI/Host 检查覆盖全部 TCP 端口，并兼容域名末尾根点。为促使 App 回退到可检查的 TCP，目标端口 443 的 QUIC 报文会被丢弃。
- 当前 UDP 只转发目标端口 53 的 DNS；目标 App 的其他 UDP 会被丢弃。
- 规则来自 `android/rethinkdns-domains.txt` 与 `android/domains-extended.txt`，构建脚本会同步到 APK 的 `assets/`。

## 明确边界

- 免 root 方案不修改目标 App，不能像 LSPosed 版一样从渲染前删除所有广告位或宿主自营商品卡片。
- 主业务接口直接下发、且与正常功能共用白名单域名的广告仍可能显示，由可选无障碍看护在出现后处理。
- 非 DNS UDP 会被主动丢弃，少数依赖 UDP 的直播、语音、游戏或 QUIC 功能可能异常；遇到时可停止过滤并提供日志。
- 浏览器 DoH、系统私人 DNS 或 App 内硬编码的其他 DNS 机制可能绕过 MapDNS，但不会影响其他 App。
- Android 同一时间只允许一个活动 VPN。安装本应用不会自动启用无障碍权限，需要用户主动授权。

## 权限与隐私

- 普通权限：网络访问、网络状态、前台服务与通知；无障碍权限完全可选。
- VPN 只处理目标 App，本机解析规则和 SNI/Host，不上传浏览记录或拦截日志；最近拦截仅保存在当前进程内存。
- 未命中规则的 DNS 查询会发送到当前网络 DNS 或回退公共 DNS，这与系统正常 DNS 查询相同。

## 构建与验证

```powershell
.\scripts\verify.ps1
.\scripts\build-nonroot.ps1
```

产物：`dist/DtouJingYue-NoRoot-v1.0.5.apk` 与 `dist/SHA256SUMS-NoRoot.txt`。

日志标签：`DtouNoRoot`。

```bash
adb logcat -s DtouNoRoot JingYueBlock JingYueNet
```
