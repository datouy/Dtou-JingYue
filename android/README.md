# Android 免 root 过滤规则（高级手动版）

普通用户优先安装项目生成的独立 APK：`DtouJingYue-NoRoot-v1.0.5.apk`。
APK 已经内置本目录规则、统计页面、增强规则开关和可选的红果广告页自动上滑，不需要再安装 AdGuard 或 RethinkDNS。

本目录保留给已经在使用 AdGuard / RethinkDNS / NextDNS 的用户。

## v1.0.5 文件

- `rethinkdns-domains.txt`：27 条基础域名，针对番茄/红果常见广告网络与红果 7.5.1.32 观察到的广告域。
- `domains-extended.txt`：2,051 条扩展域名，来源于 AdGuard Mobile、AdGuard Chinese 与 AdGuard DNS Filter。
- `rethinkdns-domains-full.txt`：基础 + 扩展合并去重后的 2,078 条完整域名。
- `adguard-dtou.txt`：完整 AdGuard DNS 语法规则，附字节跳动广告通配兜底。
- `NOTICE.md`：规则来源与 GPL-3.0 许可说明。

## AdGuard for Android

1. 打开 AdGuard for Android，启用本地 VPN、DNS 过滤与广告拦截。
2. 进入「过滤器 → 自定义过滤器」。
3. 添加 `adguard-dtou.txt` 内容；若界面只接受 URL，可把该文本放到 HTTPS 地址后填入。
4. 应用规则，然后强制停止并重新打开目标 App。

## RethinkDNS

1. 打开 RethinkDNS 并启动本地 VPN。
2. 在自定义黑名单/域名规则中导入 `rethinkdns-domains-full.txt`。
3. 应用配置并重启目标 App。

## 能做到与做不到

- 能拦截独立广告 SDK、穿山甲/Pangle、巨量引擎、广点通以及 AdGuard 列表中的大量广告和跟踪域名。
- 扩展规则默认可能更激进；如果登录、图片或播放异常，只导入基础清单或关闭增强规则。
- **不能移除「红果优选 / 剧同款好物」商品卡。**
- **不能保证移除红果主业务接口下发的「上滑继续观看短剧」广告。**这类广告和正片共用主域，域名层无法区分。
- 不整域封禁 `snssdk.com`、`fqnovel.com`、`zijieapi.com` 等主站服务域。

## 重新打包

```powershell
.\android\build-android-nonroot.ps1
```

生成 `dist/DtouJingYue-Android-NoRoot-v1.0.5.zip` 与校验文件。
