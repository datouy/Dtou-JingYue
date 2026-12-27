# 规则来源与许可证

本目录规则来源于以下公开过滤项目：

- AdGuard Mobile Ads filter: https://github.com/AdguardTeam/AdGuardFilters
- AdGuard Chinese filter: https://github.com/AdguardTeam/AdGuardFilters
- AdGuard DNS Filter: https://github.com/AdguardTeam/AdGuardSDNSFilter

当前生成时上游提交：

- AdGuardFilters: 78964f94e685e11fd82bcd9686e195f7672b5d16
- AdGuardSDNSFilter: 2ccc54f7c5676cba7d892072cc721cd0bd3574c3

AdGuard Filters 采用 GNU General Public License v3.0 发布：

https://github.com/AdguardTeam/AdGuardFilters/blob/master/LICENSE

adguard-dtou.txt、domains-extended.txt、rethinkdns-domains-full.txt 中的规则数据沿用 GPL-3.0；
仅作为域名过滤清单使用，不修改目标 App。rethinkdns-domains.txt 基础清单另外加入了针对
红果 7.5.1.32 观察到的字节跳动/巨量/广点通广告域。第一方核心服务域名不会被整域拦截。
