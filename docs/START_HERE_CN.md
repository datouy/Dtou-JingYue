# Dtou 静阅 v1.0.5 安装指南

先按设备选择正确版本。三个版本不是同一个安装包，能力也不同。

## 一、Android 已 root 且有 LSPosed / Vector

安装：`Android-Root-LSPosed-DtouJingYue-v1.0.5.apk`

1. 覆盖安装 APK。
2. 打开 LSPosed / Vector 管理器，启用「Dtou 静阅」。
3. 作用域勾选：
   - 番茄免费小说 `com.dragon.read`
   - 番茄畅听 `com.xs.fm`
   - 红果免费短剧 `com.phoenix.read`
   - 红果免费漫剧 `com.kylin.read`
4. 应用更改后，强制停止目标 App，再重新打开。
5. App 内可按需关闭功能；修改后重新强制停止目标 App。

这是功能最完整的版本。v1.0.5 包含红果短剧专用免广权益前置拦截，可在创建广告播放器前丢弃广告结果和缓存。

## 二、Android 没有 root

安装：`Android-NoRoot-DtouJingYue-v1.0.5.apk`

1. 安装并打开「Dtou 静阅 · 免 Root」。
2. 点「开启过滤」，允许系统 VPN 授权。
3. 它只接管番茄/红果系目标 App 的流量，用本地 TUN + SOCKS5 检查广告域名、TLS SNI 和 HTTP Host；其他 App 不受影响，也不会连接外部 VPN 服务器。
4. 默认开启增强规则，共加载 2,000+ 条广告/跟踪域名；首页可看放行数、拦截数、最近拦截域名。如遇异常，先关闭「增强规则」。
5. 可选零感看护：在系统无障碍设置中开启「Dtou 广告页自动上滑」。它会识别红果的开屏、广告容器、流内广告和倒计时，并保护用户主动激励流程。

免 root 版无法可靠移除主业务接口下发且共用白名单域名的站内广告、自营商品推荐或已缓存内容；为促使连接回退 TCP，非 DNS UDP（包括 QUIC）会被丢弃，少数直播、语音或游戏功能可能受影响。若目标是广告位在渲染前全部消失，需要 root + LSPosed 完整版。

## 三、iPhone 未越狱

最简安装：`iPhone-AdGuard-DNS.mobileconfig`

1. 把描述文件发到 iPhone 并点击。
2. 打开「设置 → 通用 → VPN 与设备管理」。
3. 选择 Dtou 静阅描述文件，输入锁屏密码并安装。
4. 彻底关闭 Red Fruit / 番茄 App 后重开。

完整包 `iPhone-DtouJingYue-v1.0.5.zip` 还包含 2,078 域名清单和 AdGuard、Surge、Loon、Stash、Quantumult X 规则。

iPhone 未越狱不能修改 App 内部广告逻辑；该系统级 DNS 方案能过滤大量第三方广告/跟踪域名，但不能保证移除红果站内主业务广告。

## 四、已有 AdGuard / RethinkDNS 的 Android 用户

可选 `Android-ManualRules-DtouJingYue-v1.0.5.zip`：包含基础清单、扩展清单、合并清单和 AdGuard 语法规则。普通用户直接安装免 root APK 更简单。

## 常见问题

- **安装 root 版后无效？** 确认手机已 root，LSPosed/Vector 支持 Modern API 102，模块已启用且作用域已勾选；最后强制停止目标 App。
- **没有 root 可以安装 root APK 吗？** 可以安装，但不会注入，也不会生效。
- **免 root 版为什么还有站内广告？** 它只能按域名过滤，无法区分同一主域里的正片与广告。
- **iPhone 描述文件显示未签名？** 这是个人设备使用的自签名描述文件，可按提示继续；可在 VPN 与设备管理里随时移除。
- **如何核对文件完整性？** 对照 `SHA256SUMS-All.txt`。

## 隐私说明

- Android root 版不联网上报使用记录。
- Android 免 root 版的未命中 DNS 查询优先发送到当前网络 DNS，超时后依次回退阿里 `223.5.5.5` 和腾讯 `119.29.29.29`；不在云端保存查询日志。
- iPhone 描述文件使用 AdGuard DNS 公共加密 DNS。
