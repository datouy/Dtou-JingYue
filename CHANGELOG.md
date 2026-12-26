# Changelog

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
