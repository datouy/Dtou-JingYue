# Dtou 静阅（JingYue）Hook 目标清单

> 所有目标均为 best-effort：类/方法不存在时只跳过该条并写日志（安装摘要里的 `lost` / `known-missing`）。

## 0. 宿主与基线

| 宿主 | 包名 | 使用规则集 |
| --- | --- | --- |
| 番茄免费小说 | `com.dragon.read` | DragonAdHooks + GsonAdConfigHooks |
| 红果免费短剧 | `com.phoenix.read` | DragonAdHooks + HongguoViewHooks + GsonAdConfigHooks |
| 红果免费漫剧 | `com.kylin.read` | DragonAdHooks + HongguoViewHooks + GsonAdConfigHooks |
| 番茄畅听 | `com.xs.fm` | XsFmHooks + GsonAdConfigHooks |

## 1. DragonAdHooks（`com.dragon.read` / `com.phoenix.read` / `com.kylin.read`）

### 1.1 阅读器 / TopView

| hook id | 类#方法 | 行为 |
| --- | --- | --- |
| `read-flow-ad-line` | `com.dragon.read.component.biz.impl.NsAdImpl#needReadFlowAdLine(ReaderClient)` | false |
| `reader-video-ad` | `NsAdImpl#canReaderVideoAdShow()` | false |
| `reader-ad-for-sati` | `com.dragon.read.reader.ad.ReaderAdManager#canLoadAd(String)` | false |
| `reader-fetch-intercept` | `ReaderAdManager#needInterceptFetchAd(String)` | true |
| `topview-main` | `NsAdImpl#checkCanShowTopViewInMainPage(AbsActivity)` | false |
| `topview-reader` | `NsAdImpl#checkCanShowTopViewInReader(AbsActivity, ReaderClient, String)` | false |

### 1.2 短剧暂停 / 短剧广告

| hook id | 类#方法 | 行为 |
| --- | --- | --- |
| `series-pause-enable` | `...seriespause.impl.SeriesPauseAdImpl#enablePauseAd()` | false |
| `series-pause-show` | `SeriesPauseAdImpl#canShowPauseAd(*)`（忽略混淆参数） | false |
| `series-pause-request` | `SeriesPauseAdImpl#requestAd(*)` | void no-op |
| `series-banner-enable` | `...seriesbanner.config.SeriesBannerAdConfig#enableBanner()` | false |
| `series-banner-sdk-settings` | `SeriesBannerAdConfig#enableSdkSettings()` | false |
| `hongguo-banner-join-revert` | `...banner.impl.HongguoBannerServiceImpl#enableShortSeriesAdJoinRevert()` | false（红果专属） |
| `short-series-ad-enable` | `...experiment.ExperimentUtil` 读取 `enableMultiSeriesFlowAd` 的无参 boolean getter | false |
| `short-series-landscape-insert-ad` | `ExperimentUtil` 读取 `landscapeInsertAdEnable` 的无参 boolean getter | false |
| `reader-short-series-banner-show` | `v93.d#r()`（R8 后为 `invoke(Object)`） | void no-op |
| `series-guide-promotion-enable` | `SeriesGuideFloatingView` 所属管理器上的静态 boolean 开关 | false |
| `play-end-patch-enable` | `com.dragon.read.ad.onestop.playendpatch.PlayEndPatchAdServiceImpl#enableBackPatchAd()` | false（短剧一集播完、切下一集前的完播贴片广告总开关；`GsonAdConfigHooks` 同时归零 `ShortVideoBackPatchAdConfig.enableBackPatchAd`） |

`ExperimentUtil` 的 getter 名是混淆名（曾出现 `p` / `q0` / `s0`），优先用 DexKit 按「读取的字段名」反查，
DexKit 不可用时回退旧方法名。

### 1.3 广告位总闸

| hook id | 目标 | 行为 |
| --- | --- | --- |
| `position-filter:NsAdImpl` | `NsAdImpl#checkAdAvailable(String position, String source)` | 过滤器 |
| `position-filter:<impl>` | 实现 `com.dragon.read.ad.manager.NsAdConfigManagerApi#checkAdAvailable` 的类（DexKit 反查） | 同一过滤器 |

过滤器规则：
- `AdPositions.DRAGON_PRESERVED` 中的用户主动激励 / 金币位 → `proceed()`（原流程）；
- 其它位置（已登记的被动位 + 未登记的宿主新增位）→ 直接返回 false。

已登记的被动位包含短剧完播贴片广告位 `play_end_patch_ad`。

### 1.4 开屏 / 全屏

| hook id | 类#方法 | 行为 |
| --- | --- | --- |
| `splash-ad-activity-open` | `NsAdImpl#openOpeningScreenAdActivity(Context, PageRecorder)` | void no-op |
| `splash-ad-brand-view` / `-imc-view` / `-natural-view` | `...openingscreenad.OpeningScreenADActivity#showBrandAdView/showImcSplashView/showNaturalAdView(View)` | void no-op |
| `splash-activity-show-ad` | `com.dragon.read.pages.splash.SplashActivity#showAd()` | void no-op |
| `splash-brand-topview-strategy` | `...ad.splash.BrandTopViewDisplayStrategy#c(AbsActivity)` | false |
| `splash-enable-series-feed-topview` | `NsAdImpl#enableSeriesFeedTopViewAd()` | false |
| `splash-shake-disabled` | `com.dragon.read.component.NsMineDependImpl#canOpenSplashShake()` | false |
| `splash-config-empty` | `NsAdImpl#isSplashConfigEmpty()` | true |
| `fullscreen-ad-depend-gate` | `com.dragon.read.component.NsUtilsDependImpl#canShowScreenAd(Object)` | false |
| `fullscreen-ad:<impl>#<m>` | 实现 `com.dragon.read.ad.screen.IActivityScreenAdManager#onScreenAdDialogShow` 的类上的零参 boolean 方法（DexKit 反查） | false |

### 1.5 听书 / 音频

| hook id | 目标 | 行为 |
| --- | --- | --- |
| `audio-info-flow-ad` | `NsAdImpl#enableRequestAudioInfoFlowAd()` | false |
| `audio-patch-ad` | `NsAdImpl#enableRequestAudioPatchAd()` | false |
| `audio:AudioAdManager#...` | `...audio.impl.ui.ad.AudioAdManager#checkPatchAdAvailable/checkPatchAdEnable/checkInfoFlowAdEnable/canShowPatchAdInChapterChange/isInShowPatchAdRange` | false |

### 1.6 界面净化（可关）

| hook id | 目标 | 行为 |
| --- | --- | --- |
| `hide-vip-entrance` | `NsVipImpl#canShowVipEntranceHere(VipEntrance)` | false |
| `hide-vip-entrance-in-ad` | `NsVipImpl#canShowVipEntranceInAd()` | false |
| `inspire-disable-ad-gift` | `NsAdImpl#disableAdGift()` | true |
| `inspire-disable-banner-dismiss-anim` | `NsAdImpl#disableBannerDismissAnimation()` | true |
| `purify-search-ai-*` | `FanqieSearchActivity` 读取 `showFloatButton` / `entryInBanner` / `entryInSearchBox` 的 getter | false（DexKit 字段反查，仅番茄） |
| `purify:NsAdImpl#shouldSuppressReaderBanner` 等 | `NsAdImpl#isBannerNoAdView/isHideInspireAd/isBrandTopViewShowing`、`NsUiDependImpl#isBrandTopViewShowing`、`NsCommunityDependImpl#isHideFunctionInspireAd`、`NsVideoCommentAdDependImpl#isVideoCommentAdEnable`、`ExperimentUtil#isHideInspireAd/enableShortStoryAd` | 对应布尔值 |

### 1.7 广告权益放行（可关）

| 类 | 方法 → true |
| --- | --- |
| `...privilege.PrivilegeManager` | `hasNoAdFollAllScene`、`hasNoAdForShortSeries`、`hasNoAdPrivilege`、`hasNoAdReadConsumptionPrivilege`、`isForeverNoAd`、`isNoAd` |
| `...inspire.impl.NovelRewardAdDependImpl` | `hasNoAdFollAllScene`、`isNoAd` |
| `com.dragon.read.component.NsAdDependImpl` | `readerIsAdFree`、`audioIsAdFree` |
| `com.dragon.read.ad.util.AdUtil` | `readerIsAdFree` |
| `com.dragon.read.ad.shortseries.privilege.b`（红果系） | `i(String)`、`j(String)`、`h()` → true；让 OneStop 在广告回包/缓存消费/创建 View 前丢弃短剧中插 |

### 1.8 附加闸门规则表

`RuleKit.booleanTable / voidTable` 中的跨版本规则（返回 false / true / void no-op）：

- `StoryAdController#insertStoryAdView / isStoryAdShown / canInsertInCurrentScene / tryTriggerStoryAdInsert`
- `MotionComicPatchAdImpl#canShowMotionComicPatchAd / enableMotionComicPatchAd`
- `PatchExperimentImpl#enableMusicPatchAd / enablePatchAdShowOpt / enablePatchAdUseAiStrategy`
- `NonStandardAdApiImpl#isSeriesPatchAdAvailable / hasSeriesPatchAd`
- `ReadFlowAdDynamicInsertFacade#isExistValidAd`
- `BannerAdConfigUtil#canRequestBanner / enableBanner`
- `BannerDependImpl#canRequestSeriesBanner / requestBannerAd`
- `ReaderBannerOneStopHelper#checkCanShowBanner`
- `ReaderBannerRequestManager#checkBannerAdAvailable / requestBannerIfNeed`
- `ReaderBannerDisplayStrategy#checkCanShowBanner`
- `NsAdImpl#enableSdkPatchAd / requestBannerIfNeed / isSplashConfigEmpty / shouldSuppressReaderBanner / isBannerNoAdView / isHideInspireAd`
- `NsComicAdDependImpl#tryShowInspireAd`、`NsCommunityDependImpl#isHideFunctionInspireAd`

## 2. HongguoViewHooks（`com.phoenix.read` / `com.kylin.read`）

| hook id | 目标 | 行为 |
| --- | --- | --- |
| `hongguo-main-feed-ad-hide` | `androidx.recyclerview.widget.RecyclerView#dispatchChildAttached(View)` | RecyclerView id == `hap` 且 child 子树含 `fzp` → GONE + lp.height=0，随后放行原方法 |
| `hongguo-main-feed-ad-measure-zero:<cls>` | 命中广告 item 的运行类 `onMeasure(int,int)`（后置） | 把测量高度压成 0 |
| `hongguo-bottom-tab-hide` | `com.dragon.read.widget.BottomTabBarLayout#b2(bt5.h)` | tab view id == `aqp`(福利) / `aqr`(商城) → 不 proceed |
| `hongguo-relate-product-off:ab` | `com.dragon.read.base.ssconfig.SsConfigMgr#getABValue(String,Object)`（后置） | key == `playlet_same_product_stragegy_v679` 时把返回配置的 `toolEnable` 置 false |
| `hongguo-relate-product-off:companion` | `...ecom.relateproduct.PlayletSameProductStragegy$a#a()`（后置） | 兜底把同一配置的 `toolEnable` 置 false |

资源 id 名（`hap/fzp/aqp/aqr`）运行时用 `Resources.getIdentifier` 解析并缓存；解析不到只 WARN 一次。

红果 7.5.1.32 的详情页「剧同款好物 / 红果优选」是电商推荐模块，不走广告 SDK，也不一定查询
`checkAdAvailable`；旧版 View 详情页与 KMP 详情页都会先判断 `PlayletSameProductStragegy.toolEnable`。
强制该字段为 false 后，宿主自己跳过模块注册，不保留空白占位。

## 3. XsFmHooks（`com.xs.fm` 番茄畅听）

| hook id | 目标 | 行为 |
| --- | --- | --- |
| `xsfm-position-gate` | `com.dragon.read.base.ad.AdConfigManager#checkAdAvailable(String,String)` | 过滤器：只拦 `XSFM_BLOCKED`，其余放行 |
| `xsfm-lynx-scene-gate` | `com.dragon.read.lynx.AdLynxHelper#checkIfRitAvailable(String scene, ...)` | 命中 `XSFM_LYNX_SCENES` → 返回 `ad_available_check_rit_disenable` |
| `xsfm-free-ad-dialog-show` | `com.dragon.read.ad.freead.FreeAdConversionDialog#show()` | void no-op |
| `xsfm-unlock-dialog:*` | `...adfm.unlocktime.AdUnlockTimeDialogManager#realShowDialog/showDialog/showUnlockDialog/checkAndShowDialog/show` | void no-op |
| `xsfm-music-patch-container` | `com.dragon.read.music.player.widget.MusicPatchAdContainer` 构造 / `setAdPatchView` | 构造后与注入后一律 GONE |
| `xsfm-ad-view:*` | `MusicAdUnlockTimeView`、`AdUnlockTimeFloatingView`、`...entranceview.h`、`...wholeday.u0`、`...wholeday.kmp.v2.g0` | 构造后 GONE（仅 View 子类） |
| `xsfm-audio:*` | `...speech.ad.AudioAdManager#interceptStartPlay()`（普通版 + `kmp.v2`） | false |
| `xsfm-activity-ad-blocker` | `android.app.Activity#onResume()`（后置） | 广告 Activity 前缀命中 → `finish()` |
| `xsfm-listen-info` | `com.xs.fm.rpc.model.ListenTimeAdFreeInfo` 构造 | 补 `hasPrivilege/credible/autoUnlock=true`、`hasRewardDuration=86400000`、`adUnlockTimes4AdFreePrivilege=1` |
| `xsfm-listen-time:*` | `ListenTimeManager#f()`（普通版 + KMP） | 返回 24h 毫秒 |
| `xsfm-listen-getter:*` | `com.xs.fm.ad.impl.AdImpl`（及 KMP 版）`getLeftListenTimeV2/getLeftTimeFromSp/getListenTime/getLeftListenTimeWithDefault/getInterruptLeftListenTime` | 返回 24h 毫秒 |
| `xsfm-wholeday-C/l/N` | `...unlocktime.wholeday.{c1,u0,kmp.v2.w0,kmp.v2.g0}`（需含返回 `ListenTimeAdFreeInfo` 的方法） | `C()`→true；`l()` / `N()` 返回或回写的模型补特权字段 |

番茄畅听**刻意不拦**的广告位（内容流可用性开关）：`audio_patch_pre_ad`、`book_mall_feed_ad`、
`music_feed_ad`、`music_immersive_ad`。

## 4. GsonAdConfigHooks（全部宿主）

| hook id | 目标 | 行为 |
| --- | --- | --- |
| `cfg:sdk` | `com.google.gson.Gson#fromJson(String, Type)` | 解析结果若是广告配置模型 → 开关字段置 false |
| `cfg:sdkClass` | `com.google.gson.Gson#fromJson(String, Class)` | 同上 |

归零的字段路径（与宿主模型字段名绑定，跨版本稳定）：
- `adSdkConfig.commonAdConfig.shortSeriesAdConfig.shortVideoAdEnable`
- `adSdkConfig.commonAdConfig.shortSeriesLandscapeInsertAdConfig.landscapeInsertAdEnable`
- `adSdkConfig.seriesAdConfig.enableMultiSeriesFlowAd`
- `shortSeriesAdConfig.shortVideoAdEnable`
- `shortSeriesAdConfig.shortSeriesLandscapeInsertAdConfig.landscapeInsertAdEnable`
- `shortSeriesLandscapeInsertAdConfig.landscapeInsertAdEnable`
- 模型顶层 `shortVideoAdEnable` / `landscapeInsertAdEnable` / `enableMultiSeriesFlowAd`
- 以及深度 ≤ 3 的 public 字段扫描：`enableMusicPatchAd`、`enableSdkPatchAd`、`enablePatchAdShowOpt`、
  `enablePatchAdUseAiStrategy`、`enableSeriesFeedTopViewAd`、`enableShortStoryAd`、`enableReaderBanner` 等（完整集合见代码）。
