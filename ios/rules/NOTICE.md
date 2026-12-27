# 规则来源与许可证

本目录中的域名规则为 Android / iOS 无 root 域名过滤而整理，基础清单针对番茄与红果常见广告网络，
并筛选自以下公开过滤列表：

- AdGuard Mobile Ads filter: https://github.com/AdguardTeam/AdGuardFilters
- AdGuard Chinese filter: https://github.com/AdguardTeam/AdGuardFilters
- AdGuard DNS Filter: https://github.com/AdguardTeam/AdGuardSDNSFilter

当前生成时上游提交：

- AdGuardFilters: 78964f94e685e11fd82bcd9686e195f7672b5d16
- AdGuardSDNSFilter: 2ccc54f7c5676cba7d892072cc721cd0bd3574c3

AdGuard Filters 采用 GNU General Public License v3.0 发布：

https://github.com/AdguardTeam/AdGuardFilters/blob/master/LICENSE

adguard.txt、domains.txt、surge-loon-stash.conf、quantumultx.conf 中的规则数据沿用 GPL-3.0；
仅作为域名过滤清单使用，不修改目标 App。第一方服务域名（snssdk.com、fqnovel.com 等主域）
刻意不加入扩展规则，避免影响登录、图片和播放。
