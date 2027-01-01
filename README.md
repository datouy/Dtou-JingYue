# Dtou 静阅（JingYue）

番茄免费小说 / 番茄畅听 / 红果免费短剧 / 红果免费漫剧 去广告项目。

- **Android root 最强版**：LSPosed 模块（Modern libxposed API 102），在宿主进程内前置拦截广告判定、短剧免广权益、电商推荐与界面推广；覆盖四个宿主 App，功能最完整。
- **Android 免 root 最强版**：独立本地 VPN + SOCKS5 网关 APK，只接管番茄/红果系 App 的流量；支持 DNS 拦截、IP 直连 SNI/Host 识别、命中统计、增强规则热刷新和可选广告页自动看护。
- **iPhone 最强免越狱版**：2,000+ 域名系统级 DNS / 代理过滤包，附一键安装的加密 DNS 描述文件和中文指南；只需安装一个 `.mobileconfig`。

## v1.0.6 新版特性

- **修复开启过滤后视频一直转圈**：DNS/53 继续受控拦截，QUIC 与其他非 DNS UDP 改为双向透传；正常 UDP 往返、广告 UDP 域丢弃和 TCP 半关闭响应都有端到端回归测试。
- **修复长连接与资源边界**：SOCKS 握手失败、异常请求和写回包失败统一关闭 Socket；客户端半关闭时只传播写侧 FIN，不再提前掐断服务端最后一段响应。
- **规则与并发加固**：主业务根域下的基础清单广告端点不再被白名单短路；修正 MapDNS `100.64.0.0/10` 范围判断，避免误伤其他 `100.*` 公网地址；DNS 源端口与超时查询清理补齐。
- **零感无障碍看护**：短广告确认与倒计时扫描全部移入单后台线程，补齐取消/重建开屏看护的竞态保护；精确广告端点优先命中。
- **root 模块稳定性**：不再为缺失的嵌套 Gson 配置凭空构造对象，混淆 Tab View 补反射访问权限，DexKit 缓存按 CRC 校验，Hook 审计计数改为原子累加。
- **界面与发布质量**：Android 15 两套界面补齐系统栏 Insets；规则源与 APK assets 哈希纳入质量门，发布前执行全部单测、双模块 lint、Java 与三 ABI 原生库编译。

## 下载

最新版本见 [GitHub Releases](https://github.com/datouy/Dtou-JingYue/releases/latest)，仓库里也保留了当前版本文件：

| 平台 | 文件 | 说明 |
| --- | --- | --- |
| 三端合集 | [DtouJingYue-Release-v1.0.6.zip](dist/DtouJingYue-Release-v1.0.6.zip) | 一次下载全部版本：中文先看指南 + root APK + 免 root APK + iPhone 包 + 校验值 |
| Android（免 root 最强版） | [DtouJingYue-NoRoot-v1.0.6.apk](dist/DtouJingYue-NoRoot-v1.0.6.apk) | 本地 VPN + SOCKS5：2,000+ 规则、SNI/Host 拦截、统计、增强开关、可选自动看护 |
| Android（root 最强版） | [DtouJingYue-v1.0.6.apk](dist/DtouJingYue-v1.0.6.apk) | LSPosed 完整版（arm64-v8a，Android 8.0+）：四宿主、红果短剧免广权益前置拦截 |
| Android（免 root 手动规则） | [DtouJingYue-Android-NoRoot-v1.0.6.zip](dist/DtouJingYue-Android-NoRoot-v1.0.6.zip) | 给已有 AdGuard / RethinkDNS / NextDNS 用户的完整规则包 |
| iPhone | [DtouJingYue-iOS-v1.0.6.zip](dist/DtouJingYue-iOS-v1.0.6.zip) | 2,000+ 域名：加密 DNS 描述文件 + AdGuard / Surge / Loon / Stash / Quantumult X / NextDNS 规则 |
| iPhone（单文件） | [DtouJingYue-AdGuard-DNS.mobileconfig](dist/DtouJingYue-AdGuard-DNS.mobileconfig) | 可直接发到 iPhone 安装的加密 DNS 描述文件 |

- Android 校验值：[SHA256SUMS.txt](dist/SHA256SUMS.txt)
- 三端合集校验值：[SHA256SUMS-All.txt](dist/SHA256SUMS-All.txt)
- Android 免 root APK 校验值：[SHA256SUMS-NoRoot.txt](dist/SHA256SUMS-NoRoot.txt)
- Android 免 root 手动规则校验值：[SHA256SUMS-Android-NoRoot.txt](dist/SHA256SUMS-Android-NoRoot.txt)
- iPhone 校验值：[SHA256SUMS-iOS.txt](dist/SHA256SUMS-iOS.txt)

## Android 手机怎么用

### 适用条件

- Android 8.0（API 26）及以上，设备为 arm64；
- 设备已 root，并安装了支持 Modern libxposed API 102 的 LSPosed；
- 手机能安装 APK，并允许 LSPosed 模块作用域生效。

### 安装步骤

1. 安装 [DtouJingYue-v1.0.6.apk](dist/DtouJingYue-v1.0.6.apk)。
2. 打开桌面上的 **Dtou 静阅**，首次启动会自动尝试打开 LSPosed / Vector 管理器；若系统弹出 root 授权，请允许。之后也可随时点 **打开 LSPosed 管理器** 再次进入。
3. 在 LSPosed 管理器中启用 **Dtou 静阅**，确认作用域包含：
   - 番茄免费小说 <code>com.dragon.read</code>
   - 番茄畅听 <code>com.xs.fm</code>
   - 红果免费短剧 <code>com.phoenix.read</code>
   - 红果免费漫剧 <code>com.kylin.read</code>
4. 在 LSPosed 中把该模块的更新/作用域应用后，**强制停止**目标 App，再重新打开。
5. 后续可在 **Dtou 静阅** 主界面开关各项功能（默认全部开启）。开关在 hook 安装阶段读取，修改后需要再次强制停止目标 App 再打开。

> 1.0.6（root versionCode 7、免 Root 4）可直接覆盖安装 1.0.5、1.0.3、1.0.2、1.0.1、1.0.0 及今后使用同一签名密钥的重打包版本。手机之前安装过的临时测试版若签名不同，卸载一次再安装即可。

### Android 功能

- **广告位总闸**：<code>AdConfigManager.checkAdAvailable(position, source)</code> 统一拦截被动广告位；激励 / 金币等用户主动入口保留原流程。
- **阅读器 / 短剧广告**：阅读流广告行、视频广告、TopView、短剧暂停、短剧中插 / 横屏插入、短剧 banner、引导推广、ReaderAdManager 广告请求。
- **短剧完播贴片**：一集播完、切下一集前出现的全屏 / 互动广告（`PlayEndPatchAdServiceImpl.enableBackPatchAd` + `ShortVideoBackPatchAdConfig` 双保险）。
- **短剧免广权益前置拦截**：让红果 7.5.1.32 的短剧专用免广判定 `shortseries.privilege.b.i/j/h` 返回 true；OneStop 会在回包处理和缓存消费阶段主动丢弃短剧中插，避免创建「上滑继续观看短剧」广告播放器。
- **开屏 / 全屏广告**：开屏入口、开屏 Activity 视图挂载、品牌 TopView 策略、全屏福利广告管理器。
- **听书 / 音频广告**：听书信息流 / 贴片开关、音频广告管理器、歌页贴片容器、语音广告让路。
- **SDK 配置归零**：hook <code>Gson.fromJson</code>，解析出广告配置模型后把广告开关字段置 false。
- **界面净化**：隐藏 VIP 营销入口、搜索页 AI 入口、红果底部「福利 / 商城」tab、推荐流广告 item，以及详情页「剧同款好物 / 红果优选」电商推荐。
- **番茄畅听专属**：畅听广告位总闸、Lynx 广告场景闸门、免时长弹窗、解锁时长弹窗、广告 Activity 拦截、剩余听书时长 / 全天畅听特权放行。
- **自动打开管理器**：兼容官方 LSPosed（`org.lsposed.manager` 等）、独立安装的管理器，以及 Vector / JingMatrix 分支的寄生式管理器（注入在 `com.android.shell`，通过 `*.LAUNCH_MANAGER` 分类唤起）；普通方式打不开时自动用 root 拉起。
- **抗升级**：每条 hook 独立解析、独立 try/catch，目标缺失只跳过该条并写日志。

完整 hook 目标见 [docs/HOOKS.md](docs/HOOKS.md)。

## Android 免 root 怎么用

最简单的方式是直接安装 [DtouJingYue-NoRoot-v1.0.6.apk](dist/DtouJingYue-NoRoot-v1.0.6.apk)：

1. 把 APK 发到 Android 手机并安装，按系统提示允许安装未知来源应用。
2. 打开「Dtou 静阅 · 免 Root」，点击 **开启过滤**。
3. 第一次会弹出 Android 的 VPN 连接授权，点允许。状态栏出现 VPN / 钥匙图标后即开始过滤。
4. 要关闭时，点 App 或通知里的 **停止过滤**。

v1.0.6 默认启用增强规则，首页会显示实际放行/拦截连接数、最近拦截域名和已加载规则数；遇到极少数 App 异常时，可以只关闭「增强规则」，不需要卸载。

「零感广告看护」是可选辅助功能：需要在系统无障碍设置中手动开启。它只在红果短剧/漫剧识别开屏、广告容器、流内提示和倒计时，优先点击跳过，必要时才执行返回或上滑；用户主动点击的激励流程会被保护。

它使用本地 TUN + SOCKS5 网关，只接管 `com.dragon.read`、`com.xs.fm`、`com.phoenix.read`、`com.kylin.read` 四个 App 的网络流量；微信、支付宝、浏览器和其他 App 不进入该 VPN，也不会把流量转发到外部 VPN 服务器。未命中规则的连接直接访问目标，正常 DNS 优先使用当前网络下发的服务器，超时后依次回退阿里 `223.5.5.5` 和腾讯 `119.29.29.29`。

这条路线不修改目标 App，但只能减少独立广告域名请求：

- 「红果优选 / 剧同款好物」这类宿主自营推荐卡片通常仍会显示；
- 走独立广告域名或可识别 SNI/Host 的请求会被拦截；由主业务接口直接下发且共用白名单域名的站内广告仍可能保留；
- 非 DNS UDP/QUIC 会正常透传以保证视频、直播和语音可用；纯 IP 直连的加密 QUIC 载荷无法检查 SNI，仍需靠 DNS 前置拦截与可选无障碍看护兜底；
- 同一时间只能启用一个 VPN；使用前请关闭其他 VPN。遇到登录、图片、选集或播放异常时，请停止过滤。

已有 AdGuard / RethinkDNS 的用户仍可使用手动规则包，压缩包内附使用说明。

## 三端怎么选

| 你的手机 | 首选版本 | 能达到的效果 |
| --- | --- | --- |
| Android 已 root + LSPosed | Android root 最强版 APK | 最完整：可渲染前拦截红果短剧站内广告和电商推荐 |
| Android 未 root | Android 免 root 最强版 APK | 拦截大量独立广告/跟踪域名，可选广告页自动上滑；不能可靠去站内主业务广告 |
| iPhone 未越狱 | iOS v1.0.6 包或单文件 `.mobileconfig` | 系统级域名过滤；安装最简单，但无法修改 App 内部广告逻辑 |

三端能力不能互相等价：root + LSPosed 是完整方案，另外两版是把“不 root / 不越狱”条件下能做到的能力做到尽量强，并如实标明边界。

## iPhone 手机怎么用

### 适用条件

- **未越狱 iPhone**，iOS 14 及以上（使用系统加密 DNS 描述文件）；
- 不需要安装 <code>.ipa</code>，不需要 Apple 开发者账号，不需要 root / 越狱。

### 最简单：安装加密 DNS 描述文件

1. 把 [DtouJingYue-AdGuard-DNS.mobileconfig](dist/DtouJingYue-AdGuard-DNS.mobileconfig) 发到 iPhone（隔空投送、文件 App、iCloud、聊天工具或 HTTPS 链接均可）。
2. 在 iPhone 上点开文件，系统提示“已下载描述文件”。
3. 打开 **设置 → 通用 → VPN 与设备管理**（部分系统版本在“设置”顶部会直接出现“已下载描述文件”）。
4. 选择 **Dtou 静阅 - AdGuard 加密 DNS 过滤 → 安装**，输入锁屏密码并确认。
5. 彻底划掉番茄免费小说 / 番茄畅听 / 红果免费短剧 / 红果免费漫剧后台，再重新打开。

描述文件没有 Apple 开发者证书签名，iOS 可能显示“未签名”提示；个人设备可以继续安装。卸载方式：**设置 → 通用 → VPN 与设备管理 → 选择该描述文件 → 移除描述文件**。

### 高级：已有代理 App / NextDNS

<code>DtouJingYue-iOS-v1.0.6.zip</code> 内还包含：

- <code>rules/domains.txt</code>：适合 NextDNS Denylist / AdGuard Home；
- <code>rules/adguard.txt</code>：AdGuard 语法规则，适合 AdGuard Home / AdGuard Pro / AdGuard DNS 用户规则；
- <code>rules/surge-loon-stash.conf</code>：Surge / Loon / Stash 域名规则；
- <code>rules/quantumultx.conf</code>：Quantumult X <code>[filter_local]</code> 规则；
- <code>README.md</code> / <code>rules/NOTICE.md</code>：安装说明、规则来源与许可证。

v1.0.6 共包含 2,078 个域名：基础清单针对番茄 / 红果常见广告网络，扩展清单筛选自 AdGuard Mobile、AdGuard Chinese 与 AdGuard DNS Filter。详细说明和限制见 [ios/README.md](ios/README.md)。

### iPhone 版的限制

- 只做系统级 **DNS / 域名过滤**，不能像 Android LSPosed 那样注入宿主进程修改广告判定；
- 能拦截独立广告 SDK / 广告域名请求，**不能保证去掉所有信息流广告或服务端下发广告**；
- 番茄 / 红果主站域名（如 <code>fqnovel.com</code>、<code>zijieapi.com</code> 等）刻意不拦截，否则可能影响登录、正文、图片和播放；
- 如果安装后出现无法登录、加载失败、播放失败等，直接在“VPN 与设备管理”中移除描述文件即可恢复。

### Android 与 iPhone 对比

| 项目 | Android 版 | iPhone 版 |
| --- | --- | --- |
| 形态 | LSPosed 模块 APK | 系统 DNS 描述文件 + 代理规则包 |
| 是否需要 root / 越狱 | 需要 root + LSPosed | 不需要 |
| 作用层 | 宿主进程内 hook | 系统 DNS / 域名层过滤 |
| 开屏 / 阅读器 / 短剧 / 听书广告 | 完整规则覆盖 | 仅能拦独立广告域名，效果有限 |
| 是否可改界面元素 / 广告位判定 | 可以 | 不可以 |

## 设置项（Android，SharedPreferences <code>jingyue_settings</code>）

| key | 默认 | 说明 |
| --- | --- | --- |
| <code>enable_ad_gate</code> | true | 广告位总闸（checkAdAvailable） |
| <code>enable_reader_ad</code> | true | 阅读器 / 短剧内广告 |
| <code>enable_splash_ad</code> | true | 开屏 / 全屏广告 |
| <code>enable_audio_ad</code> | true | 听书 / 音频广告 |
| <code>enable_sdk_config</code> | true | Gson 广告配置字段归零 |
| <code>enable_ui_purify</code> | true | 营销 / 推广入口净化 |
| <code>enable_view_purify</code> | true | 红果 View 层净化（推荐流广告 item、底栏 tab） |
| <code>enable_ad_entitlement</code> | true | 免广告资格判定放行 |
| <code>enable_xsfm</code> | true | 番茄畅听专属规则 |
| <code>enable_listen_time</code> | true | 番茄畅听时长 / 全天畅听特权放行 |

## 日志与排查（Android）

~~~text
LSPosed 模块日志
adb logcat -s JingYue
/data/data/<宿主包名>/cache/jingyue.log
~~~

每次启动的安装摘要：

~~~text
install summary: hooks installed=N skipped=M lost=[...] known-missing=[...]
~~~

- <code>lost</code>：本应存在却没找到 / 装失败的目标；
- <code>known-missing</code>：该宿主本来就没有的目标（例如红果专属类在番茄侧）。

可选调试开关（写入 <code>&lt;宿主 dataDir&gt;/cache/jingyue.flags</code>，<code>key=1</code> 开启）：

~~~bash
adb shell su -c 'echo audit.hits=1 > /data/data/com.dragon.read/cache/jingyue.flags'
adb shell su -c 'echo trace.positions=1 >> /data/data/com.dragon.read/cache/jingyue.flags'
~~~

## 构建

改动后先运行一条命令的本地质量门禁：

~~~powershell
.\scripts\verify.ps1
~~~

它会核对各模块版本是否一致，并运行免 Root 单元测试、两个模块的 lint，以及 Java 与免 Root 原生库编译。`module.prop` 是版本号的唯一来源；构建脚本会拒绝把旧版本 APK 贴上另一个版本号。

### 一键生成三端发布包

~~~powershell
.\scripts\build-release.ps1
~~~

会分别构建 Android root APK、Android 免 root APK、iOS 过滤包和手动规则包，最后生成 `dist/DtouJingYue-Release-v1.0.6.zip` 与 `dist/SHA256SUMS-All.txt`。合集内包含中文 `先看我-安装指南.md`。

### Android APK

需要 JDK 17、Android SDK（platform 35、build-tools 35.0.0）。Gradle Wrapper 版本 8.10.2，AGP 8.7.3。项目不依赖某台电脑的路径：<code>local.properties</code> 已从仓库移除（Android Studio 首次打开会自动生成，命令行通过 <code>ANDROID_HOME</code> 找 SDK）。

Windows 一键构建（有 <code>F:/environment</code> 时脚本自动使用，否则先设置 <code>JAVA_HOME</code> 与 <code>ANDROID_HOME</code>）：

~~~powershell
./scripts/build.ps1
~~~

或者直接使用 Gradle Wrapper（Windows / macOS / Linux 均可）：

~~~powershell
$env:JAVA_HOME    = '<你的 JDK 17 目录>'
$env:ANDROID_HOME = '<你的 Android SDK 目录>'
./gradlew.bat :app:assembleRelease
~~~

macOS / Linux 使用 <code>./gradlew :app:assembleRelease</code>，也可以在 Android Studio 打开项目执行 <code>assembleRelease</code>。产物：<code>app/build/outputs/apk/release/app-release.apk</code>；脚本会复制为 <code>dist/DtouJingYue-v1.0.6.apk</code> 并更新 <code>dist/SHA256SUMS.txt</code>。

### 签名与跨电脑打包

签名密钥不随公开仓库分发（仓库内没有任何 keystore / jks 文件）。要构建可覆盖安装的正式包，构建者需要在本地或 CI 私密保存同一把 keystore（已发布 APK 的证书 SHA-256：<code>BC:E1:6C:79:BC:B7:BF:BC:E4:09:9E:D9:9F:EF:E3:DF:37:3A:8F:43:24:C9:54:EE:F5:92:4D:8F:94:72:20:B5</code>）。

在项目根目录创建 <code>keystore.properties</code>（已被 gitignore，不会提交）：

~~~properties
storeFile=/absolute/path/to/dtou-jingyue.keystore
storePassword=你的密码
keyAlias=androiddebugkey
keyPassword=你的密码
~~~

也可以用环境变量 <code>DTOU_KEYSTORE_PATH</code>、<code>DTOU_STORE_PASSWORD</code>、<code>DTOU_KEY_ALIAS</code>、<code>DTOU_KEY_PASSWORD</code>。没有提供密钥时 <code>assembleRelease</code> 会产出未签名 APK，<code>scripts/build.ps1</code> 会报错提示配置。

- 当前版本为 <code>1.0.6</code>（root versionCode <code>7</code>、免 Root <code>4</code>），applicationId 分别为 <code>com.dtou.hook</code> 与 <code>com.dtou.nonroot</code>；只要沿用同一私钥与包名，在任何电脑 / Android Studio / CI 上重新打包的 APK 签名一致，可互相覆盖安装；
- 不要把 <code>keystore.properties</code>、keystore 或密码提交到仓库；
- 该签名密钥曾经随公开仓库暴露过，应视为已泄露。如果发布场景需要防伪造，请生成新的专用密钥；旧用户需要卸载一次再安装新签名包。

### Android 免 root 过滤包

独立 APK 使用以下命令构建：

~~~powershell
.\scripts\build-nonroot.ps1
~~~

会生成 <code>dist/DtouJingYue-NoRoot-v1.0.6.apk</code> 与 <code>dist/SHA256SUMS-NoRoot.txt</code>。

手动 AdGuard / RethinkDNS 规则包：

在项目根目录运行（只依赖 PowerShell）：

~~~powershell
.\android\build-android-nonroot.ps1
~~~

会检查规则语法、重复项和关键广告域，并生成 <code>dist/DtouJingYue-Android-NoRoot-v1.0.6.zip</code> 与 <code>dist/SHA256SUMS-Android-NoRoot.txt</code>。

### iPhone 过滤包

在项目根目录运行（只依赖 PowerShell，跨平台）：

~~~powershell
./ios/build-ios.ps1
~~~

会校验 <code>mobileconfig</code> XML 和规则数量，并生成 <code>dist/DtouJingYue-iOS-v1.0.6.zip</code>、<code>dist/DtouJingYue-AdGuard-DNS.mobileconfig</code>、<code>dist/SHA256SUMS-iOS.txt</code>。

## 目录结构

~~~text
Dtou-JingYue/
├─ app/                              Android LSPosed 模块源码
├─ nonroot/                          Android 免 root 本地 VPN/SOCKS5 深度过滤 APK
│  ├─ src/main/java/                 VpnService、DNS 包处理与域名过滤
│  ├─ src/main/assets/               基础规则 + 扩展规则 + 可选无障碍辅助
│  └─ build.gradle.kts               独立 APK 构建配置
├─ android/                          Android 免 root 的 AdGuard / RethinkDNS 规则
│  ├─ adguard-dtou.txt               AdGuard 自定义过滤规则
│  ├─ rethinkdns-domains.txt         RethinkDNS 域名黑名单
│  ├─ build-android-nonroot.ps1      免 root 规则包打包脚本
│  └─ README.md                      使用步骤与能力边界
├─ ios/
│  ├─ profiles/                      iOS 加密 DNS 描述文件
│  ├─ rules/                         iOS 域名 / 代理规则
│  ├─ build-ios.ps1                  iOS 过滤包打包脚本
│  └─ README.md                      iPhone 使用与限制说明
├─ keystore.properties              本地签名配置（自行创建、已忽略，不提交）
├─ dist/                             已打包的 APK / iOS 过滤包 / 校验值
├─ scripts/build.ps1                 Android 一键构建脚本
├─ scripts/build-nonroot.ps1         免 root APK 构建脚本
├─ scripts/build-release.ps1          三端统一构建并生成中文发布合集
├─ docs/START_HERE_CN.md             发布合集内的中文安装指南
├─ docs/HOOKS.md                     Android hook 目标清单
├─ THIRD_PARTY_NOTICES.md            参考项目与许可证
├─ CHANGELOG.md / LICENSE / README.md
└─ gradlew / gradlew.bat / gradle/wrapper/
~~~

## 已知边界

- Android 所有 hook 都工作在**客户端**：广告位判定、配置解析、Activity 展示被拦截；服务端下发的权益状态、正文内容、风控校验仍以服务端为准。
- 用户主动点击的激励视频 / 金币位保留原流程（不伪造发奖）。
- 番茄畅听的「内容流可用性开关」位置（<code>audio_patch_pre_ad</code> 等）刻意不拦，否则会出现整页空白。
- 番茄免费小说 / 红果免费短剧的核心 dragon 规则与已审计的 FanqieHook 0.9.3 目标一致；番茄畅听、红果漫剧的扩展规则来自公开项目与结构推断，尚未逐版本真机 / DEX 复核。
- iPhone 版只能做 DNS / 域名层过滤，无法与 Android LSPosed 的进程内 hook 等价。
- 本仓库当前环境未连接真机；如 Android 版无效，请先看 <code>install summary</code> 与 <code>logcat -s JingYue</code>，确认模块是否被 LSPosed 注入以及有没有 <code>lost=[...]</code>。

## 许可证与致谢

本项目采用 MIT License。参考并致谢以下开源项目（详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)）：

- [afwfv/FanqieHook](https://github.com/afwfv/FanqieHook)（dragon 基线 hook 目标与位置表）
- [miskey0319-droid/hongguo-noad-lsposed](https://github.com/miskey0319-droid/hongguo-noad-lsposed)（红果短剧 / 漫剧规则表）
- [guoxpeng/fanqie-purify](https://github.com/guoxpeng/fanqie-purify)（番茄畅听广告位、Lynx 场景、时长放行）
- [lnzx/Peeler](https://github.com/lnzx/Peeler)（Gson 广告配置归零思路）
- [LuckyPray/DexKit](https://github.com/LuckyPray/DexKit)（LGPL-3.0 运行期 DEX 查询，作为独立依赖打包）
- [AdguardTeam/AdGuardFilters](https://github.com/AdguardTeam/AdGuardFilters)（iOS 规则数据筛选来源，GPL-3.0）

仅供学习研究；绕过广告可能违反宿主用户协议，账号风险请自行评估。

