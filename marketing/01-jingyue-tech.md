# 技术贴｜470KB 的 LSPosed 模块，如何应付四款 App 的广告链路？

> **发布信息**
> - 首选标题：470KB 的 LSPosed 模块，如何应付四款 App 的广告链路？——Dtou 静阅的拦截分层与抗升级设计
> - 备选标题：从广告位总闸到 Gson 配置归零：一款开源去广告模块的工程拆解
> - 备选标题：Android 进程内拦截 + iPhone 域名过滤：双端去广告的架构取舍
> - 适合平台：掘金、CSDN、知乎专栏、GitHub Discussions
> - 关键词：LSPosed、libxposed、Xposed、Android Hook、Gson、DexKit、DNS 过滤
> - 摘要：去广告最难的部分是宿主升级后的类名混淆和方法漂移。本文拆解 Dtou 静阅如何用分层拦截、行为识别、独立降级和边界控制，让一个小体积模块在四个宿主上保持可维护。

去广告模块看起来只需要「把一个开关改成 `false`」，真正做起来却完全不是这么回事。宿主的广告链路分布在广告位判定、SDK 配置解析、视图渲染、Activity 展示等多个层次；每一次版本更新，类名、方法名、资源 ID 和配置模型都可能变化。只盯住一个方法，换个版本就会失效，甚至因为错误拦截导致白屏或崩溃。

**Dtou 静阅（JingYue）** 是一个开源项目：Android 端是支持四款宿主的 LSPosed 模块，基于 Modern libxposed API 102；iPhone 端则走无需越狱的系统级 DNS / 域名过滤。本文从工程角度拆解它的设计思路，重点看三件事：怎么分层拦截、怎么对抗混淆和升级、怎么把失败关进笼子里。

## 一、先看清广告链路：单点拦截为什么不够

在番茄、红果这类内容型 App 里，广告并不是一个统一入口。它至少经过四层：

1. **广告位判定**：某条内容或某个位置「能不能出广告」，通常由 `checkAdAvailable(position, source)` 之类的判定方法决定。
2. **SDK 配置**：服务端下发的广告设置会被 Gson 解析成配置模型，里面有短剧中插、横屏插入、听书贴片、开屏 TopView 等开关。
3. **视图渲染**：信息流里的广告 item、短剧 banner、听书页贴片、底部福利或商城 tab，会进入 RecyclerView 或原生 View 的挂载与测量流程。
4. **Activity 与全屏展示**：开屏 Activity、全屏福利、广告解锁页等，走的是独立页面或弹窗生命周期。

只要有一层没被覆盖，广告就可能从另一条路径重新出现。Dtou 静阅的做法是把规则拆成四组：`DragonAdHooks` 负责番茄小说、红果短剧和红果漫剧共用的 Dragon 基线；`HongguoViewHooks` 处理红果系的 RecyclerView 广告 item 与底栏 tab；`XsFmHooks` 专门处理番茄畅听；`GsonAdConfigHooks` 则对所有宿主统一做 SDK 配置字段归零。

这种拆法的好处是**每层只解决自己那类问题**：判定层管「能不能出」，配置层管「SDK 还想不想请求」，视图层管「就算来了也不显示」，Activity 层管「页面根本不打开展示」。

## 二、Hook 的入口隔离：只注入值得处理的进程

Android 端基于 libxposed API 102 的生命周期。模块只在 `onPackageReady` 阶段挂 hook，因为这时宿主的 `AppComponentFactory` 已经创建完成，ClassLoader 可用，类解析更可靠。

入口做了三道过滤：

- **包名白名单**：只处理 `com.dragon.read`（番茄免费小说）、`com.xs.fm`（番茄畅听）、`com.phoenix.read`（红果免费短剧）、`com.kylin.read`（红果免费漫剧）四个包；
- **主进程限定**：只处理主进程，跳过 `:push`、`:widgetProvider` 等子进程；
- **首包限定**：只处理 `isFirstPackage()`，避免重复安装；
- **非目标主动解绑**：不在作用域内或不是主进程时调用 `detach()`，不占着回调不放。

这套过滤直接减少了无关进程的 hook 面和耗电，也让日志更干净。

真正决定稳定性的，是 `HookManager` 的安装策略：每一条 hook 都有唯一 ID，独立 `try/catch`，统一使用 `ExceptionMode.PROTECTIVE`，一条失败不会拖垮其他规则。安装完成后会输出一行摘要：

```text
install summary: hooks installed=N skipped=M lost=[...] known-missing=[...]
```

`lost` 表示本来应该存在却没有找到或安装失败的目标；`known-missing` 表示这个宿主本来就没有的目标，例如红果专属类出现在番茄侧。宿主升级后，用户和开发者第一眼就能分清「规则不适用」和「规则丢了」。模块还实现了 `onHotReloading` 时整体 `unhookAll()`，热重载不会留下悬挂的旧 hook。

## 三、对抗混淆：按行为识别目标

宿主一旦开启 R8 / 混淆，类名和方法名会随版本变化。Dtou 静阅在三个层面降低了对名字的依赖。

**第一，用 DexKit 反查实现类。** 例如广告配置管理器的实现类、实验开关的 getter，往往是混淆后的 `a`、`b`、`p`、`q0`。项目通过 DexKit 读取宿主 APK 的 DEX，按「实现了哪个接口」「读取了哪个字段」去找目标；DexKit 不可用时再回退到旧方法名。资源 ID 也一样：`hap`、`fzp`、`aqp`、`aqr` 在运行时通过 `Resources.getIdentifier` 解析并缓存，解析不到只 WARN 一次，不影响其他规则。

**第二，Gson 配置归零按字段名判断。** `GsonAdConfigHooks` hook 了 `Gson.fromJson(String, Type)` 和 `Gson.fromJson(String, Class)` 两个常用重载。解析完成后，先看模型里是否存在 `adSdkConfig`、`shortVideoAdEnable`、`enableMultiSeriesFlowAd` 等广告字段线索；如果像广告配置，再按已知字段路径把开关置 `false`。它不依赖配置模型的混淆类名，因此宿主升级后的生存率更高。

**第三，模型遍历有严格预算。** Gson 用 Unsafe 分配对象，嵌套配置可能是 `null`，所以代码逐级 `getOrCreate`；兜底扫描只遍历 public 字段、深度最多 3 层、最多 256 个对象，并且只修改白名单里的 boolean 开关。这样既覆盖了模型图里的其他广告字段，又不会在复杂对象上无限递归。

## 四、闸门有白名单：哪些拦、哪些放行

安全边界同样体现在规则里。`checkAdAvailable` 被做成带过滤条件的拦截器：被动广告位拦截，用户主动点击的激励视频、金币位保留原流程；番茄畅听只拦 `XSFM_BLOCKED` 里的位置，Lynx 场景命中后返回 `ad_available_check_rit_disenable`。

番茄畅听还有一组「刻意不拦」的开关，例如 `audio_patch_pre_ad`、`book_mall_feed_ad`、`music_feed_ad`、`music_immersive_ad`。它们关系到内容流可用性，拦掉反而会出现整页空白。这类「知道哪里不能动」的判断，比多写十条规则更难。

视图层的处理也很克制。红果推荐流的广告 item 通过 `RecyclerView#dispatchChildAttached` 检查资源 ID，命中后把可见性设为 `GONE`、高度压成 0，并在 `onMeasure` 里把测量高度归零；底部福利 / 商城 tab 则直接在 `BottomTabBarLayout` 的绘制入口跳过。

## 五、iOS 端的现实取舍：把拦截放到域名层

iPhone 不越狱就没有进程内 hook 的土壤。静阅的 iOS 方案是系统级 DNS / 域名过滤：一个可以直接安装的 AdGuard 加密 DNS 描述文件，加上适配 NextDNS、AdGuard Home、Surge、Loon、Stash、Quantumult X 的规则包。

规则主要针对字节跳动 / 穿山甲和广点通的独立广告域名，例如 `pglstatp-toutiao.com`、`pangle.io`、`pangolin-sdk-toutiao.com`、`ad.zijieapi.com`、`qzs.gdtimg.com`。项目刻意不拦截 `fqnovel.com`、`zijieapi.com` 等主站域名，避免影响登录、正文、图片和播放。

这条路的代价要说清楚：**域名过滤只能拦独立广告请求，无法修改宿主进程里的广告判定，也不能保证去掉所有信息流广告或服务端下发广告**。它的优势是不需要越狱、不需要安装 IPA、不需要 Apple 开发者账号；适合对效果要求没那么极致、但希望零越狱成本的用户。Android 与 iPhone 的差异，本质上是「进程内拦截」和「域名层过滤」的差异。

## 六、可观测性与验证边界

模块的日志同时写到 logcat（tag：`JingYue`）和宿主私有目录的 `cache/jingyue.log`，即使 LSPosed 模块日志在个别设备不可用，也能看到安装摘要。调试时可以在宿主目录写入 `cache/jingyue.flags`，打开 `audit.hits=1` 或 `trace.positions=1` 观察命中情况。

项目也把验证边界写进了文档：番茄免费小说和红果免费短剧的核心 Dragon 规则与已审计的 FanqieHook 0.9.3 目标一致；番茄畅听、红果漫剧的扩展规则来自公开项目与结构推断，尚未逐版本真机 / DEX 复核。仓库当前环境没有连接真机，所以遇到无效时，第一步是看 install summary 和 `logcat -s JingYue`，先确认模块有没有被注入、规则有没有丢失。

## 写在最后

Dtou 静阅值得借鉴的是一套面向「会变化的目标」的工程方法：入口尽量小，每层职责拆开，每条规则独立失败，能按行为识别就不写死名字，并且把不能保证的部分明确写出来。R8 压缩后 APK 约 0.47 MB，支持 Android 8.0+、arm64-v8a，源码采用 MIT 许可。

项目地址：[github.com/datouy/Dtou-JingYue](https://github.com/datouy/Dtou-JingYue)。项目仅供学习研究；绕过广告可能违反宿主用户协议，请自行评估账号风险。
