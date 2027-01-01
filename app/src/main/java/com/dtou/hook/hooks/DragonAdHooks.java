package com.dtou.hook.hooks;

import com.dtou.hook.AdPositions;
import com.dtou.hook.ClassResolver;
import com.dtou.hook.Flags;
import com.dtou.hook.HookManager;
import com.dtou.hook.ModuleLog;
import com.dtou.hook.Settings;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dragon 基线（番茄免费小说 com.dragon.read / 红果免费短剧 com.phoenix.read /
 * 红果免费漫剧 com.kylin.read）的业务层广告闸门。
 *
 * 目标：
 *  - 阅读器广告行、视频广告、TopView；
 *  - 短剧暂停广告、短剧中插 / 横屏插入、短剧 banner / 引导；
 *  - 开屏 / 全屏广告；
 *  - 听书 / 音频贴片广告；
 *  - 广告位总闸 {@code checkAdAvailable(position, source)}：用户主动的激励 / 金币位放行，
 *    其余被动广告位（含宿主以后新增的未登记位置）统一返回 false。
 *
 * 所有目标都按「类名 + 方法名」解析，缺失只跳过该条并写日志，不影响其它 hook。
 */
public final class DragonAdHooks {

    private static final String NS_AD = "com.dragon.read.component.biz.impl.NsAdImpl";
    private static final String NS_VIP = "com.dragon.read.component.biz.impl.NsVipImpl";
    private static final String PRIVILEGE = "com.dragon.read.component.biz.impl.privilege.PrivilegeManager";
    private static final String EXPERIMENT = "com.dragon.read.reader.ad.experiment.ExperimentUtil";
    private static final String SPLASH_ACTIVITY =
            "com.dragon.read.ad.openingscreenad.OpeningScreenADActivity";
    /** 短剧一集播完后、下一集开始前展示的「完播贴片」广告（含互动游戏广告）。 */
    private static final String PLAY_END_PATCH =
            "com.dragon.read.ad.onestop.playendpatch.PlayEndPatchAdServiceImpl";
    /**
     * 红果短剧专用免广告权益（7.5.1.32 混淆名 b）。
     * i(String) / j(String) 判断当前剧是否免广，h() 判断全局免广版本；
     * 短剧中插的请求回包、缓存消费、横屏中插和完播贴片展示前都会查这里。
     */
    private static final String SHORT_SERIES_PRIVILEGE =
            "com.dragon.read.ad.shortseries.privilege.b";

    private static final int POSITION_LOG_FIRST = 3;
    private static final int POSITION_LOG_EVERY = 200;

    private final HookManager hooks;
    private final ClassResolver resolver;
    private final ModuleLog log;
    private final Settings settings;
    private final Flags flags;
    private final String hostPackage;

    private final boolean tracePositions;
    private final Map<String, Integer> positionLogCounts = new ConcurrentHashMap<>();
    private final Set<String> seenPositions = ConcurrentHashMap.newKeySet();

    public DragonAdHooks(HookManager hooks, ClassResolver resolver, ModuleLog log,
                         Settings settings, Flags flags, String hostPackage) {
        this.hooks = hooks;
        this.resolver = resolver;
        this.log = log;
        this.settings = settings;
        this.flags = flags;
        this.hostPackage = hostPackage;
        this.tracePositions = flags.enabled(Flags.TRACE_POSITIONS, false);
    }

    public void installAll() {
        boolean reader = settings.enabled(Settings.READER_AD);
        boolean gate = settings.enabled(Settings.AD_GATE);
        boolean splash = settings.enabled(Settings.SPLASH_AD);
        boolean audio = settings.enabled(Settings.AUDIO_AD);
        boolean purify = settings.enabled(Settings.UI_PURIFY);
        boolean entitlement = settings.enabled(Settings.AD_ENTITLEMENT);
        boolean viewPurify = settings.enabled(Settings.VIEW_PURIFY);

        if (reader) {
            installReaderHooks();
            installTopViewHooks();
            installSeriesPauseHooks();
            installReaderAdManagerHooks();
            installShortSeriesHooks();
            installReaderShortSeriesBannerHook();
            installSeriesGuideHook();
            installPlayEndPatchHooks();
            installExtraAdGates();
        }
        if (gate) {
            installPositionFilter();
        }
        if (splash) {
            installSplashHooks();
            installFullscreenHooks();
        }
        if (audio) {
            installAudioAdHooks();
        }
        if (purify) {
            installVipEntranceHooks();
            installInspireCosmeticHooks();
            installUiPurifyHooks();
        }
        if (entitlement) {
            installEntitlementHooks();
        }
        if (viewPurify && isHongguoFamily()) {
            new HongguoViewHooks(hooks, resolver, log, hostPackage).installAll();
        }
    }

    private boolean isHongguoFamily() {
        return "com.phoenix.read".equals(hostPackage) || "com.kylin.read".equals(hostPackage);
    }

    // ───────────────────────── 1. 阅读器 ─────────────────────────

    private void installReaderHooks() {
        hooks.replaceBooleanFalse(
                "read-flow-ad-line",
                resolver.findMethod(NS_AD, "needReadFlowAdLine",
                        "com.dragon.reader.lib.ReaderClient"),
                true);
        hooks.replaceBooleanFalse(
                "reader-video-ad",
                resolver.findMethod(NS_AD, "canReaderVideoAdShow"),
                true);
        hooks.replaceBooleanFalse(
                "reader-ad-for-sati",
                resolver.findMethod("com.dragon.read.reader.ad.ReaderAdManager",
                        "canLoadAd", "String"),
                true);
        // 阅读页 banner：宿主询问「是否要抑制阅读器 banner」/「是不是 banner 无广告视图」。
        RuleKit.booleanRule(hooks, resolver, "reader", NS_AD,
                "shouldSuppressReaderBanner", true);
        RuleKit.booleanRule(hooks, resolver, "reader", NS_AD, "isBannerNoAdView", true);
    }

    // ───────────────────────── 2. TopView ─────────────────────────

    private void installTopViewHooks() {
        hooks.replaceBooleanFalse(
                "topview-main",
                resolver.findMethod(NS_AD, "checkCanShowTopViewInMainPage",
                        "com.dragon.read.base.AbsActivity"),
                true);
        hooks.replaceBooleanFalse(
                "topview-reader",
                resolver.findMethod(NS_AD, "checkCanShowTopViewInReader",
                        "com.dragon.read.base.AbsActivity",
                        "com.dragon.reader.lib.ReaderClient", "String"),
                true);
    }

    // ───────────────────────── 3. 短剧暂停广告 ─────────────────────────

    private void installSeriesPauseHooks() {
        String pause = "com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl";
        hooks.replaceBooleanFalse(
                "series-pause-enable",
                resolver.findMethod(pause, "enablePauseAd"),
                true);
        hooks.replaceBooleanFalse(
                "series-pause-show",
                resolver.findMethodIgnoringParams(pause, "canShowPauseAd", "boolean"),
                true);
        hooks.installVoidNoop(
                "series-pause-request",
                resolver.findMethodIgnoringParams(pause, "requestAd", "void"),
                true);
    }

    // ───────────────────────── 4. 广告位总闸 ─────────────────────────

    private void installPositionFilter() {
        Method nsAdCheck = resolver.findMethod(NS_AD, "checkAdAvailable", "String", "String");
        hooks.installChainBooleanFilter("position-filter:NsAdImpl", nsAdCheck, true,
                this::filterDragonPosition);

        List<Class<?>> impls = resolver.findClassImplementingInterface(
                "com.dragon.read.ad.manager.NsAdConfigManagerApi", "checkAdAvailable");
        if (impls.isEmpty()) {
            log.info("position-filter: no NsAdConfigManagerApi impl resolved (DexKit may be "
                    + "unavailable); NsAdImpl gate is still active");
            return;
        }
        for (Class<?> cls : impls) {
            if (NS_AD.equals(cls.getName())) continue;
            Method m = findMethodOnClass(cls, "checkAdAvailable", "String", "String");
            if (m != null) {
                hooks.installChainBooleanFilter("position-filter:" + cls.getName(), m, true,
                        this::filterDragonPosition);
            }
        }
    }

    private Method findMethodOnClass(Class<?> cls, String name, String... paramNames) {
        try {
            Class<?>[] params = new Class<?>[paramNames.length];
            ClassLoader cl = cls.getClassLoader();
            for (int i = 0; i < paramNames.length; i++) {
                String p = paramNames[i];
                switch (p) {
                    case "String": params[i] = String.class; break;
                    case "boolean": params[i] = boolean.class; break;
                    case "int": params[i] = int.class; break;
                    case "Object": params[i] = Object.class; break;
                    default:
                        params[i] = Class.forName(p, false, cl);
                        break;
                }
            }
            Method m = cls.getDeclaredMethod(name, params);
            m.setAccessible(true);
            return m;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * @return true 表示拦截本次广告位查询（返回 false）；false 表示放行（激励 / 金币位）。
     */
    private final Map<String, java.util.concurrent.atomic.AtomicInteger> positionCounters =
            new ConcurrentHashMap<>();

    private boolean filterDragonPosition(io.github.libxposed.api.XposedInterface.Chain chain) {
        Object p0 = chain.getArg(0);
        Object p1 = chain.getArg(1);
        String position = p0 instanceof String ? (String) p0 : (p0 != null ? String.valueOf(p0) : "");
        String source = p1 instanceof String ? (String) p1 : (p1 != null ? String.valueOf(p1) : "");
        boolean reward = AdPositions.DRAGON_PRESERVED.contains(position);
        // Only pay counter/logging bookkeeping for sampled positions or when tracePositions is on.
        // Preserve log cadence: first POSITION_LOG_FIRST hits + every POSITION_LOG_EVERY hits.
        java.util.concurrent.atomic.AtomicInteger counter = positionCounters.get(position);
        if (counter == null) {
            counter = new java.util.concurrent.atomic.AtomicInteger(0);
            java.util.concurrent.atomic.AtomicInteger prev = positionCounters.putIfAbsent(position, counter);
            if (prev != null) counter = prev;
        }
        int hit = counter.incrementAndGet();
        if (tracePositions && seenPositions.add(position)) {
            log.info("ad position seen: " + position + " source=" + source
                    + (reward ? " (user-initiated, allow)" : " (passive, block)"));
        }
        boolean shouldLog = hit <= POSITION_LOG_FIRST || hit % POSITION_LOG_EVERY == 0;
        if (reward) {
            if (shouldLog) {
                log.info("allow reward ad position=" + position + " source=" + source
                        + " hit=" + hit);
            }
            return false;
        }
        if (shouldLog) {
            log.info("blocked ad position=" + position + " source=" + source
                    + " hit=" + hit + " kind="
                    + (AdPositions.DRAGON_BLOCKED.contains(position) ? "passive" : "unlisted"));
        }
        return true;
    }

    // ───────────────────────── 5. VIP 营销入口（纯界面） ─────────────────────────

    private void installVipEntranceHooks() {
        hooks.replaceBooleanFalse(
                "hide-vip-entrance",
                resolver.findMethod(NS_VIP, "canShowVipEntranceHere",
                        "com.dragon.read.component.biz.api.data.VipEntrance"),
                true);
        hooks.replaceBooleanFalse(
                "hide-vip-entrance-in-ad",
                resolver.findMethod(NS_VIP, "canShowVipEntranceInAd"),
                true);
    }

    // ───────────────────────── 6. ReaderAdManager ─────────────────────────

    private void installReaderAdManagerHooks() {
        hooks.replaceBooleanTrue(
                "reader-fetch-intercept",
                resolver.findMethod("com.dragon.read.reader.ad.ReaderAdManager",
                        "needInterceptFetchAd", "String"),
                true);
    }

    // ───────────────────────── 7. 激励入口外观 ─────────────────────────

    private void installInspireCosmeticHooks() {
        hooks.replaceBooleanTrue(
                "inspire-disable-ad-gift",
                resolver.findMethod(NS_AD, "disableAdGift"),
                true);
        hooks.replaceBooleanTrue(
                "inspire-disable-banner-dismiss-anim",
                resolver.findMethod(NS_AD, "disableBannerDismissAnimation"),
                true);
    }

    // ───────────────────────── 8. 听书 / 音频广告 ─────────────────────────

    private void installAudioAdHooks() {
        hooks.replaceBooleanFalse(
                "audio-info-flow-ad",
                resolver.findMethod(NS_AD, "enableRequestAudioInfoFlowAd"),
                true);
        hooks.replaceBooleanFalse(
                "audio-patch-ad",
                resolver.findMethod(NS_AD, "enableRequestAudioPatchAd"),
                true);

        final String audioManager = "com.dragon.read.component.audio.impl.ui.ad.AudioAdManager";
        RuleKit.booleanRule(hooks, resolver, "audio", audioManager, "checkPatchAdAvailable", false);
        RuleKit.booleanRule(hooks, resolver, "audio", audioManager, "checkInfoFlowAdAvailable", false);
        RuleKit.booleanRule(hooks, resolver, "audio", audioManager, "checkPatchAdEnable", false);
        RuleKit.booleanRule(hooks, resolver, "audio", audioManager, "checkInfoFlowAdEnable", false);
        RuleKit.booleanRule(hooks, resolver, "audio", audioManager,
                "canShowPatchAdInChapterChange", false);
        RuleKit.booleanRule(hooks, resolver, "audio", audioManager, "isInShowPatchAdRange", false);
    }

    // ───────────────────────── 9. 短剧广告开关 ─────────────────────────

    private void installShortSeriesHooks() {
        final String bannerConfig =
                "com.dragon.read.ad.onestop.seriesbanner.config.SeriesBannerAdConfig";
        hooks.replaceBooleanFalse(
                "series-banner-enable",
                resolver.findMethod(bannerConfig, "enableBanner"),
                true);
        hooks.replaceBooleanFalse(
                "series-banner-sdk-settings",
                resolver.findMethod(bannerConfig, "enableSdkSettings"),
                true);

        Method hongguoJoin = resolver.findMethod(
                "com.dragon.read.ad.banner.impl.HongguoBannerServiceImpl",
                "enableShortSeriesAdJoinRevert");
        if (hongguoJoin != null) {
            hooks.replaceBooleanFalse("hongguo-banner-join-revert", hongguoJoin, true);
        } else if (isHongguoFamily()) {
            hooks.skip("hongguo-banner-join-revert", "method not found");
        } else {
            hooks.knownMissing("hongguo-banner-join-revert", "Hongguo-only class");
        }

        Method multiFlow = resolver.findNoArgBooleanGetterReadingField(
                EXPERIMENT, "enableMultiSeriesFlowAd");
        if (multiFlow == null) multiFlow = resolver.findMethod(EXPERIMENT, "p");
        hooks.replaceBooleanFalse("short-series-ad-enable", multiFlow, true);

        Method landscape = resolver.findNoArgBooleanGetterReadingField(
                EXPERIMENT, "landscapeInsertAdEnable");
        if (landscape == null) landscape = resolver.findMethod(EXPERIMENT, "q0");
        hooks.replaceBooleanFalse("short-series-landscape-insert-ad", landscape, true);
    }

    // ───────────────────────── 10. 阅读器短剧推广 banner ─────────────────────────

    private void installReaderShortSeriesBannerHook() {
        Method target = resolver.findMethod("v93.d", "r");
        if (target == null) {
            Class<?> c = resolver.findClass("v93.d");
            if (c != null) {
                try {
                    for (Method m : c.getDeclaredMethods()) {
                        if (m.getName().equals("invoke") && m.getParameterCount() == 1) {
                            m.setAccessible(true);
                            target = m;
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        hooks.installVoidNoop("reader-short-series-banner-show", target, true);
    }

    // ───────────────────────── 10b. 阅读器短剧引导推广 ─────────────────────────

    private void installSeriesGuideHook() {
        Class<?> guideView = resolver.findClass(
                "com.dragon.read.component.biz.impl.bookmall.videotab.guide.SeriesGuideFloatingView");
        if (guideView == null) {
            hooks.knownMissing("series-guide-promotion-enable", "SeriesGuideFloatingView not found");
            return;
        }
        Class<?> manager = null;
        for (String iface : new String[]{"ym4.q0", "bo4.q0"}) {
            for (Class<?> cls : resolver.findClassImplementingInterface(iface, "onLoginFailed")) {
                try {
                    for (Method m : cls.getDeclaredMethods()) {
                        if (m.getName().equals("h") && m.getParameterCount() == 1
                                && m.getParameterTypes()[0] == guideView) {
                            manager = cls;
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (manager != null) break;
            }
            if (manager != null) break;
        }
        if (manager == null) {
            hooks.skip("series-guide-promotion-enable", "series guide manager not found");
            return;
        }
        Method enableGate = null;
        try {
            int staticBoolCount = 0;
            Method single = null;
            for (Method m : manager.getDeclaredMethods()) {
                if (m.getParameterCount() == 0 && m.getReturnType() == boolean.class
                        && Modifier.isStatic(m.getModifiers())) {
                    staticBoolCount++;
                    single = m;
                    if (m.getName().equals("f")) enableGate = m;
                }
            }
            if (enableGate == null && staticBoolCount == 1) enableGate = single;
            if (enableGate != null) enableGate.setAccessible(true);
        } catch (Throwable ignored) {
        }
        hooks.replaceBooleanFalse("series-guide-promotion-enable", enableGate, true);
    }

    // ───────────────────────── 10c. 短剧完播贴片广告 ─────────────────────────

    /**
     * 红果免费短剧 / 红果免费漫剧：一集播完切下一集前的「完播贴片广告」。
     * 宿主短剧页会先询问 IPlayEndPatchAdService.enableBackPatchAd()，为 true 才注册广告
     * View 注入器并发起请求；这里让该总开关恒返回 false。同时 GsonAdConfigHooks 会把
     * ShortVideoBackPatchAdConfig.enableBackPatchAd 配置字段一并归零，形成双保险。
     */
    private void installPlayEndPatchHooks() {
        hooks.replaceBooleanFalse(
                "play-end-patch-enable",
                resolver.findMethod(PLAY_END_PATCH, "enableBackPatchAd"),
                true);
    }

    // ───────────────────────── 11. 开屏广告 ─────────────────────────

    private void installSplashHooks() {
        hooks.installVoidNoop(
                "splash-ad-activity-open",
                resolver.findMethod(NS_AD, "openOpeningScreenAdActivity",
                        "android.content.Context", "com.dragon.read.report.PageRecorder"),
                true);
        hooks.installVoidNoop(
                "splash-ad-brand-view",
                resolver.findMethod(SPLASH_ACTIVITY, "showBrandAdView", "android.view.View"),
                true);
        hooks.installVoidNoop(
                "splash-ad-imc-view",
                resolver.findMethod(SPLASH_ACTIVITY, "showImcSplashView", "android.view.View"),
                true);
        hooks.installVoidNoop(
                "splash-ad-natural-view",
                resolver.findMethod(SPLASH_ACTIVITY, "showNaturalAdView", "android.view.View"),
                true);
        // 7.5.x 起 showAd 增加了参数，按「类名 + 方法名 + void 返回」定位，忽略混淆参数表。
        Method showAd = resolver.findMethodIgnoringParams(
                "com.dragon.read.pages.splash.SplashActivity", "showAd", "void");
        if (showAd == null) {
            showAd = resolver.findMethod("com.dragon.read.pages.splash.SplashActivity", "showAd");
        }
        hooks.installVoidNoop("splash-activity-show-ad", showAd, true);

        // 品牌开屏 TopView 策略：方法名也随版本变化，按「AbsActivity -> boolean」结构查找。
        Class<?> brandStrategy = resolver.findClass(
                "com.dragon.read.ad.splash.BrandTopViewDisplayStrategy");
        Class<?> absActivity = resolver.findClass("com.dragon.read.base.AbsActivity");
        Method legacyBrand = absActivity == null ? null : resolver.findMethod(
                "com.dragon.read.ad.splash.BrandTopViewDisplayStrategy", "c", absActivity);
        if (legacyBrand != null) {
            hooks.replaceBooleanFalse("splash-brand-topview-strategy", legacyBrand, true);
        } else if (brandStrategy != null && absActivity != null) {
            boolean any = false;
            for (Method m : brandStrategy.getDeclaredMethods()) {
                if (m.getParameterCount() == 1 && m.getReturnType() == boolean.class
                        && absActivity.isAssignableFrom(m.getParameterTypes()[0])) {
                    m.setAccessible(true);
                    hooks.replaceBooleanFalse(
                            "splash-brand-topview-strategy:" + m.getName(), m, true);
                    any = true;
                }
            }
            if (!any) {
                hooks.skip("splash-brand-topview-strategy", "AbsActivity boolean gate not found");
            }
        } else {
            hooks.skip("splash-brand-topview-strategy", "strategy or AbsActivity class not found");
        }
        hooks.replaceBooleanFalse(
                "splash-enable-series-feed-topview",
                resolver.findMethod(NS_AD, "enableSeriesFeedTopViewAd"),
                true);
        hooks.replaceBooleanFalse(
                "splash-shake-disabled",
                resolver.findMethod("com.dragon.read.component.NsMineDependImpl",
                        "canOpenSplashShake"),
                true);
        hooks.replaceBooleanTrue(
                "splash-config-empty",
                resolver.findMethod(NS_AD, "isSplashConfigEmpty"),
                true);
    }

    // ───────────────────────── 12. 全屏广告根闸 ─────────────────────────

    private void installFullscreenHooks() {
        hooks.replaceBooleanFalse(
                "fullscreen-ad-depend-gate",
                resolver.findMethod("com.dragon.read.component.NsUtilsDependImpl",
                        "canShowScreenAd", "Object"),
                true);

        List<Class<?>> impls = resolver.findClassImplementingInterface(
                "com.dragon.read.ad.screen.IActivityScreenAdManager", "onScreenAdDialogShow");
        if (impls.isEmpty()) {
            log.info("fullscreen-ad: no IActivityScreenAdManager impl resolved (DexKit may be "
                    + "unavailable); depend gate is still active");
            return;
        }
        for (Class<?> cls : impls) {
            try {
                for (Method m : cls.getDeclaredMethods()) {
                    if (m.getParameterCount() == 0
                            && m.getReturnType() == boolean.class
                            && !Modifier.isStatic(m.getModifiers())) {
                        m.setAccessible(true);
                        hooks.replaceBooleanFalse(
                                "fullscreen-ad:" + cls.getName() + "#" + m.getName(), m, true);
                    }
                }
            } catch (Throwable t) {
                log.warn("fullscreen-ad: cannot enumerate " + cls.getName() + " methods ("
                        + t.getClass().getSimpleName() + ")");
            }
        }
    }

    // ───────────────────────── 13. 界面 / 推广入口净化 ─────────────────────────

    private void installUiPurifyHooks() {
        final String searchActivity = "com.dragon.read.component.biz.impl.FanqieSearchActivity";
        boolean searchExists = resolver.findClass(searchActivity) != null;
        if (searchExists) {
            replaceFieldGetter("purify-search-ai-float-button", searchActivity,
                    "showFloatButton");
            replaceFieldGetter("purify-search-ai-banner-entry", searchActivity,
                    "entryInBanner");
            replaceFieldGetter("purify-search-ai-box-entry", searchActivity,
                    "entryInSearchBox");
        } else {
            hooks.knownMissing("purify-search-ai-float-button", "FanqieSearchActivity absent");
            hooks.knownMissing("purify-search-ai-banner-entry", "FanqieSearchActivity absent");
            hooks.knownMissing("purify-search-ai-box-entry", "FanqieSearchActivity absent");
        }

        RuleKit.booleanRule(hooks, resolver, "purify", NS_AD,
                "isHideInspireAd", true);
        RuleKit.booleanRule(hooks, resolver, "purify", NS_AD, "isBrandTopViewShowing", false);

        RuleKit.booleanRule(hooks, resolver, "purify",
                "com.dragon.read.component.NsUiDependImpl", "isBrandTopViewShowing", false);
        RuleKit.booleanRule(hooks, resolver, "purify",
                "com.dragon.read.component.NsCommunityDependImpl",
                "isHideFunctionInspireAd", true);
        RuleKit.booleanRule(hooks, resolver, "purify",
                "com.dragon.read.ad.onestop.comment.NsVideoCommentAdDependImpl",
                "isVideoCommentAdEnable", false);
        RuleKit.voidRule(hooks, resolver, "purify",
                "com.dragon.read.component.NsComicAdDependImpl", "tryShowInspireAd");

        RuleKit.booleanRule(hooks, resolver, "purify", EXPERIMENT, "isHideInspireAd", true);
        RuleKit.booleanRule(hooks, resolver, "purify", EXPERIMENT, "enableShortStoryAd", false);
    }

    private void replaceFieldGetter(String id, String className, String fieldName) {
        Method m = resolver.findNoArgBooleanGetterReadingField(className, fieldName);
        hooks.replaceBooleanFalse(id, m, true);
    }

    // ───────────────────────── 14. 广告权益（免广告资格）放行 ─────────────────────────

    private void installEntitlementHooks() {
        String[] privilegeTrue = {
                "hasNoAdFollAllScene",
                "hasNoAdForShortSeries",
                "hasNoAdPrivilege",
                "hasNoAdReadConsumptionPrivilege",
                "isForeverNoAd",
                "isNoAd",
        };
        for (String method : privilegeTrue) {
            RuleKit.booleanRule(hooks, resolver, "entitlement", PRIVILEGE, method, true);
        }

        final String rewardDepend =
                "com.dragon.read.ad.exciting.video.inspire.impl.NovelRewardAdDependImpl";
        RuleKit.booleanRule(hooks, resolver, "entitlement", rewardDepend,
                "hasNoAdFollAllScene", true);
        RuleKit.booleanRule(hooks, resolver, "entitlement", rewardDepend, "isNoAd", true);

        RuleKit.booleanRule(hooks, resolver, "entitlement",
                "com.dragon.read.component.NsAdDependImpl", "readerIsAdFree", true);
        RuleKit.booleanRule(hooks, resolver, "entitlement",
                "com.dragon.read.component.NsAdDependImpl", "audioIsAdFree", true);
        RuleKit.booleanRule(hooks, resolver, "entitlement",
                "com.dragon.read.ad.util.AdUtil", "readerIsAdFree", true);

        // 红果系专用：命中短剧免广权益后，OneStop 会主动丢弃广告回包和缓存，
        // 不会创建 ShortSeriesAdOneStopView，也不需要等广告出现后再跳过。
        if (isHongguoFamily()) {
            RuleKit.booleanRule(hooks, resolver, "entitlement-short-series",
                    SHORT_SERIES_PRIVILEGE, "i", true);
            RuleKit.booleanRule(hooks, resolver, "entitlement-short-series",
                    SHORT_SERIES_PRIVILEGE, "j", true);
            RuleKit.booleanRule(hooks, resolver, "entitlement-short-series",
                    SHORT_SERIES_PRIVILEGE, "h", true);
        }
    }

    // ───────────────────────── 15. 附加闸门（跨版本规则表） ─────────────────────────

    private void installExtraAdGates() {
        // 返回 false 的被动广告闸门
        RuleKit.booleanTable(hooks, resolver, "gate-false", false, new String[][]{
                {"com.dragon.read.ad.onestop.story.controller.StoryAdController",
                        "insertStoryAdView"},
                {"com.dragon.read.ad.onestop.story.controller.StoryAdController",
                        "isStoryAdShown"},
                {"com.dragon.read.ad.onestop.story.controller.StoryAdController",
                        "canInsertInCurrentScene"},
                {"com.dragon.read.ad.onestop.motioncomicpatch.impl.MotionComicPatchAdImpl",
                        "canShowMotionComicPatchAd"},
                {"com.dragon.read.ad.onestop.motioncomicpatch.impl.MotionComicPatchAdImpl",
                        "enableMotionComicPatchAd"},
                {"com.dragon.read.ad.onestop.impl.PatchExperimentImpl", "enableMusicPatchAd"},
                {"com.dragon.read.ad.onestop.impl.PatchExperimentImpl", "enablePatchAdShowOpt"},
                {"com.dragon.read.ad.onestop.impl.PatchExperimentImpl",
                        "enablePatchAdUseAiStrategy"},
                {"com.dragon.read.nonstandard.ad.impl.NonStandardAdApiImpl",
                        "isSeriesPatchAdAvailable"},
                {"com.dragon.read.nonstandard.ad.impl.NonStandardAdApiImpl",
                        "hasSeriesPatchAd"},
                {NS_AD, "enableSdkPatchAd"},
                {"com.dragon.read.ad.dynamicrequest.facade.ReadFlowAdDynamicInsertFacade",
                        "isExistValidAd"},
                {"com.dragon.read.ad.banner.manager.BannerAdConfigUtil", "canRequestBanner"},
                {"com.dragon.read.ad.banner.manager.BannerAdConfigUtil", "enableBanner"},
                {"com.dragon.read.ad.onestop.seriesbanner.impl.BannerDependImpl",
                        "canRequestSeriesBanner"},
                {"com.dragon.read.ad.onestop.readerbanner.ReaderBannerOneStopHelper",
                        "checkCanShowBanner"},
                {"com.dragon.read.ad.banner.manager.ReaderBannerRequestManager",
                        "checkBannerAdAvailable"},
                {"com.dragon.read.ad.banner.manager.ReaderBannerDisplayStrategy",
                        "checkCanShowBanner"},
        });

        // void no-op：直接阻止广告请求 / 弹窗（其余已在各自分组里的目标不重复登记）
        RuleKit.voidTable(hooks, resolver, "gate-void", new String[][]{
                {"com.dragon.read.ad.onestop.story.controller.StoryAdController",
                        "tryTriggerStoryAdInsert"},
                {"com.dragon.read.ad.onestop.seriesbanner.impl.BannerDependImpl",
                        "requestBannerAd"},
                {"com.dragon.read.ad.banner.manager.ReaderBannerRequestManager",
                        "requestBannerIfNeed"},
                {NS_AD, "requestBannerIfNeed"},
        });
    }
}
