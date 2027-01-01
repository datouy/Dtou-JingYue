# Changelog

## v1.0.5 (6)

- **Android 免 root 深度过滤升级**：本地 VPN 只接管番茄/红果四个宿主，使用本地 TUN + SOCKS5 网关处理目标 App 的 TCP/DNS；
  域名规则直接拒绝，IP 直连连接检查 TLS SNI 与 HTTP Host，未命中流量原样直连，不经过外部代理服务器。
- **拦截更完整**：SNI/Host 检查覆盖所有 TCP 端口，兼容末尾根点域名；丢弃 UDP/443 QUIC 促使连接回退到可审计 TCP；
  非命中 DNS 按当前网络 DNS → 阿里 `223.5.5.5` → 腾讯 `119.29.29.29` 回退，并隔离并发查询事务 ID。
- **规则引擎提速**：域名匹配改为扁平哈希表 + Bloom 预筛，正片视频 CDN、基础设施域名和主业务域拥有高优先级白名单；
  基础 27 条与增强 2,051 条规则保持可热刷新。
- **零感无障碍看护增强**：识别红果开屏、广告容器、流内广告和倒计时提示，低干扰窗口层级与纯 Java 节点扫描降低主线程 Binder 压力；
  修复倒计时标签先消失时对正片/详情页误上滑、节点引用泄漏和扫描预算时钟混用。
- **Android root 性能与稳定性**：热路径直接读取 Hook 参数并缓存反射计划，减少 Gson 非广告模型与广告位查询的分配；
  正常目标方法保持 JIT 编译，宿主升级时每条 hook 独立降级。
- **网络与发布加固**：修复 SOCKS UDP 控制连接残留、启动失败监听资源回滚、UTF-8 日志裁剪和 root 管理器超时失效；
  合集校验清单可直接校验顶层产物，iOS 打包自动清理临时目录，调试构建不覆盖正式校验文件。
- **质量门禁**：新增代理 TCP/UDP、TLS SNI、规则哈希、文本识别等价性和无障碍决策测试；`scripts/verify.ps1` 统一执行 39 项单测、
  双模块 lint、Java 编译与三 ABI 原生库构建。

## v1.0.4 (5)

- **三端统一发布**：Android root/LSPosed 完整版、Android 免 root 本地 VPN 过滤版、iPhone 无越狱 DNS 过滤版统一到 v1.0.4。
- **网络与兼容性加固**：修复 Android 8/9 无障碍服务的 API 29 调用；正常 TCP 长连接不再被握手超时误断；
  DNS 上游按“当前网络 DNS → 阿里 → 腾讯”自动回退，并补齐数据备份禁用、静态检查门禁、版本一致性校验和报文/代理集成测试。
- **Android 免 root 大幅增强**：基础规则 27 条 + 增强规则 2,000+ 条（来源于 AdGuard Mobile / Chinese / DNS 过滤列表），
  默认开启增强规则；增加 DNS 查询数、拦截数和最近拦截域名展示，增加增强规则开关，可在运行中热刷新。
- **免 root 增加可选辅助能力**：可手动启用无障碍权限，仅针对红果短剧识别「上滑继续观看短剧 / 倒计时」文案并自动上滑。
  该能力只能在广告出现后尝试跳过，不是渲染前拦截，默认关闭。
- **iOS 规则增强**：域名清单扩充到 2,000+ 条，同步生成 AdGuard、Surge/Loon/Stash、Quantumult X 规则；
  提供单个系统加密 DNS 描述文件和完整中文安装指南。
- **Android root/LSPosed 完整版**：保留 v1.0.3 新增的红果短剧专用免广权益前置拦截
  （`shortseries.privilege.b#i/j/h`），继续覆盖番茄小说、番茄畅听、红果短剧、红果漫剧。
## v1.0.3 (4)

- **拦截红果短剧「上滑继续观看短剧」广告**：适配红果 7.5.1.32 新的短剧专用免广权益
  `com.dragon.read.ad.shortseries.privilege.b`，让 `i(String)`、`j(String)`、`h()` 返回 true。
  该判定位于 OneStop 广告请求回包、缓存消费、横屏中插、短剧完播贴片和广告 View 创建之前；
  命中后宿主会主动丢弃广告结果和缓存，不创建广告播放器，因此不会先闪现广告再等待上滑。
- 仍然保留用户主动点击的激励 / 金币广告流程；本次只放行红果短剧的免广告资格判定。

## v1.0.2 (3)

- **修复红果短剧详情页「红果优选 / 剧同款好物」残留卡片**：该卡片是电商推荐业务模块，
  不走广告 SDK，也不一定查询 `checkAdAvailable`，因此此前的广告位总闸拦不到。
  新增两条后置规则，把红果 7.5.1.32 AB 配置
  `playlet_same_product_stragegy_v679` 返回对象中的 `toolEnable` 强制改为 `false`；
  旧版 View 详情页和 KMP 详情页都会在宿主代码里直接跳过该模块注册，不会留下空白占位。
- 安装或覆盖升级后需在 LSPosed 中应用模块，并**强制停止红果短剧**再重新打开。
  日志可见 `disabled Hongguo same-product commerce: toolEnable=false`。
- **新增 Android 免 root 域名过滤包**：提供 AdGuard 自定义规则与 RethinkDNS 域名清单，
  不需要 root、不修改目标 App；补充红果 7.5.1.32 中实际出现的 `ads.zijieapi.com`、
  `ads*-normal*.zijieapi.com` 以及巨量引擎广告落地域。该包只减少独立广告域名，
  不能移除宿主自营商品推荐，也不保证拦截所有主业务接口下发的全屏广告。
- **新增免 root 独立 APK**：`DtouJingYue-NoRoot-v1.0.0.apk` 使用 Android `VpnService`
  建立只处理 DNS 的本地分流，内置 27 条广告域名规则；安装后点「开启过滤」并允许系统 VPN
  授权即可，不需要 root、LSPosed、AdGuard 或 RethinkDNS。普通流量不经过该 VPN，
  未命中规则的 DNS 查询转发到阿里/腾讯公共 DNS。

## v1.0.1 (2)

- **自动打开 LSPosed / Vector 管理器**：首次安装或升级后进入「Dtou 静阅」会自动尝试打开管理器；
  兼容官方 LSPosed（`org.lsposed.manager` 等）、独立安装的管理器，以及 Vector / JingMatrix 分支的
  寄生式管理器（注入在 `com.android.shell`，通过 `*.LAUNCH_MANAGER` 分类唤起）。普通方式无法启动时
  自动通过 root 拉起；仍失败时提示从通知栏进入。
- **红果漫剧「下一集广告」修复**：新增短剧完播贴片广告规则 `play-end-patch-enable`，
  hook `com.dragon.read.ad.onestop.playendpatch.PlayEndPatchAdServiceImpl#enableBackPatchAd()` 返回 false；
  `GsonAdConfigHooks` 同步归零 `ShortVideoBackPatchAdConfig.enableBackPatchAd`，并将
  `play_end_patch_ad` 登记为被动广告位。
- **红果漫剧 7.5.1.32 适配**：`SplashActivity.showAd` 改为按 void 返回定位；
  `BrandTopViewDisplayStrategy` 按 `AbsActivity -> boolean` 结构查找；
  `AudioAdManager.checkInfoFlowAdAvailable` 纳入音频广告拦截。

## v1.0.0 (1)

首个正式版本，名称「Dtou 静阅」。

- 支持 4 个宿主：番茄免费小说 `com.dragon.read`、番茄畅听 `com.xs.fm`、
  红果免费短剧 `com.phoenix.read`、红果免费漫剧 `com.kylin.read`。
- Dragon 基线：广告位总闸（激励位白名单）、阅读器 / TopView / 短剧暂停 / 短剧 banner /
  开屏 / 全屏 / 听书音频 / 广告权益放行 / 界面净化。
- 红果 View 层净化：推荐流广告 item（RecyclerView 钩子 + onMeasure 归零）、底部福利 / 商城 tab。
- 番茄畅听：AdConfigManager 广告位总闸、Lynx 场景闸门、看广告免时长弹窗、解锁时长弹窗、
  歌页贴片容器、广告 Activity 拦截、听书语音广告让路、剩余畅听时长 / 全天畅听特权放行。
- 全宿主 Gson 广告配置归零（按字段存在性识别，不依赖混淆类名）。
- 模块界面：作用域应用安装情况、功能开关、日志排查说明；远程偏好 `jingyue_settings`。
- 修复 Android 11+（targetSdk 35）缺少 `<queries>` 导致的包可见性问题：
  目标应用误报「未安装」、点击「打开 LSPosed 管理器」始终提示找不到管理器。
- 签名密钥不随公开仓库提交：构建时从本地未跟踪的 `keystore.properties` 或环境变量读取；
  只要构建者持有同一私钥，在任何电脑 / Android Studio / CI 上重新打包的 APK 即可互相覆盖安装。
- 新增 iOS 系统级 DNS / 域名过滤包（`ios/` 与 `dist/DtouJingYue-iOS-v1.0.0.zip`）：
  未越狱 iPhone 可安装 AdGuard 加密 DNS 描述文件，或使用 NextDNS / AdGuard Home / Surge / Loon /
  Stash / Quantumult X 规则；仅做域名层过滤，不等同于 Android LSPosed 进程内拦截。
- 日志 tag 为 `JingYue`，状态文件为 `cache/jingyue.log`，调试开关为 `cache/jingyue.flags`。
- LSPosed Modern API 102（`staticScope`、热重载支持）；R8 压缩后约 0.47 MB。
- 验证边界：番茄小说 / 红果免费短剧核心规则对照 FanqieHook 0.9.3；
  番茄畅听 / 红果漫剧扩展规则尚未逐版本真机复核。
