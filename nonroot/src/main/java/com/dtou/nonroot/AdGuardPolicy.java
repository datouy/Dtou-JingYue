package com.dtou.nonroot;

import java.util.Locale;

/**
 * 免 Root 看护引擎的窗口分类与决策策略（纯 Java，不依赖 Android 框架，便于单元测试）。
 *
 * 边界原则：
 * - 开屏窗口：有「跳过」按钮优先点跳过；无跳过（或点不动）时，在开屏窗口持续存在达到
 *   {@link #SPLASH_BACK_TIMEOUT_MS}ms 后按一次 BACK 退出（专治被网络拦截后卡黑屏的开屏广告）。
 * - 明确广告容器 / 落地页 Activity：延迟 {@link #AD_CONTAINER_BACK_DELAY_MS}ms 后 BACK 关闭，
 *   且执行前复核当前窗口仍是广告容器类名，绝不补刀已经回到正片的界面。
 * - 用户主动激励页：激励视频 Activity（RewardVideo / ExcitingVideo）或明确的「看广告解锁剧集」
 *   页面绝不 BACK、绝不强杀。单独的「领金币 / 领1776金币 / 领奖励」红包角标不算激励保护凭证。
 */
final class AdGuardPolicy {

    static final long SPLASH_BACK_TIMEOUT_MS = 1200L;
    static final long SPLASH_TICK_INTERVAL_MS = 250L;
    static final long AD_CONTAINER_BACK_DELAY_MS = 220L;
    static final long AD_CONTAINER_COOLDOWN_MS = 2000L;

    /** 冷启动/切回前台时，窗口类名暂未就绪（常为 FrameLayout）的开屏观察窗口。 */
    static final long STARTUP_OBSERVE_WINDOW_MS = 7000L;

    /** 允许开屏执行 BACK 的「从外部进入红果后的启动窗口期」（超时说明已在 App 内正常浏览，绝不 BACK）。 */
    static final long SPLASH_BACK_ALLOWED_AFTER_ENTER_MS = 12000L;

    /**
     * 开屏观察期间，getRootInActiveWindow() 尚未就绪或被系统授权弹窗遮挡时的最长等待时间。
     * 模拟器/低端机冷启动首帧 FrameLayout 事件后，根节点可能要 2.5~4s 才能读取。
     */
    static final long SPLASH_TRANSIENT_WAIT_TIMEOUT_MS = 7000L;
    static final long SPLASH_TRANSIENT_RETRY_MS = 250L;

    /** 系统弹窗 / SystemUI 浮层连续遮挡的最长暂停上限（仅兜底防泄漏，超时也只取消看护、绝不按 BACK）。 */
    static final long SPLASH_OVERLAY_PAUSE_MAX_MS = 15000L;

    /** 开屏看护某个轮询时刻的前台状态分类。 */
    enum SplashForegroundState {
        DRAMA_READY,           // 根节点可读且属于目标短剧 App，可正常扫描跳过/Tab/1.2s BACK
        ROOT_NOT_READY,        // 根节点暂为 null（窗口创建中），继续观察，绝不当作离开
        SYSTEM_OVERLAY_PAUSE,  // 系统授权弹窗 / SystemUI 浮层遮挡：暂停看护，不取消也不按 BACK
        LEFT_DRAMA             // 明确切到桌面 / 浏览器 / 商店 / 其他应用：真正离开，取消看护
    }

    /** 开屏轮询任务根据前台分类得出的动作决策（任何非 RUN_DRAMA_CHECKS 分支都不会产生 BACK）。 */
    enum SplashTickDecision {
        RUN_DRAMA_CHECKS,      // 仅 DRAMA_READY：执行跳过点击 / 主页 Tab 复核 / 1.2s BACK
        PAUSE_KEEP_WAITING,    // 窗口未就绪或系统浮层遮挡：继续等待、不取消、不按 BACK
        CANCEL_LEFT_DRAMA,     // 明确离开红果：取消看护
        CANCEL_WAIT_TIMEOUT    // 窗口一直未就绪（或弹窗遮挡超时兜底）：放弃本轮看护、不按 BACK
    }

    /** 开屏窗口「已可读（DRAMA_READY）」后的具体内容动作决策。 */
    enum SplashContentAction {
        CLICK_SKIP,        // 点击跳过按钮（仅 DRAMA_READY 且跳过可用、非冷却/宽限中）
        BACK,              // 有效可读时长已满 1.2s 且 BACK 次数未达上限
        CANCEL_MAIN_PAGE,  // 检测到主页底部 Tab：取消看护（绝不 BACK）
        CANCEL_PROTECTED,  // 用户主动激励流程：取消看护（绝不 BACK）
        KEEP_OBSERVING,    // 继续观察
        FINISH_MAX_BACKS   // 已达最大 BACK 次数仍未能关闭：结束本轮并进入冷却（不再 BACK）
    }

    /** 非开屏普通界面内容扫描最小间隔（ms），防止视频播放期间 contentChanged 把主线程扫爆。 */
    static final long NORMAL_CONTENT_SCAN_INTERVAL_MS = 500L;
    static final long ACTIVE_CONTENT_SCAN_INTERVAL_MS = 260L;

    private AdGuardPolicy() {
    }

    static boolean isDramaPackageName(String pkg) {
        return "com.phoenix.read".equals(pkg) || "com.kylin.read".equals(pkg);
    }

    /**
     * 不会代表「用户离开短剧 App」的系统界面包名：授权弹窗、SystemUI 状态栏/Toast/浮层、系统框架弹窗。
     * 注意：桌面（含 lawnchair / 各厂商 launcher）不在此列，按 HOME 回桌面属于真正离开。
     */
    static boolean isNonInterruptingSystemPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return pkg.equals("android")
                || pkg.equals("com.android.systemui")
                || pkg.startsWith("com.android.systemui.")
                || pkg.endsWith(".permissioncontroller")
                || pkg.equals("com.android.packageinstaller")
                || pkg.equals("com.google.android.packageinstaller")
                || pkg.equals("com.lbe.security.miui");
    }

    /** 软键盘属于临时输入遮挡：弹起/收起不应当作离开短剧 App，也不能对其按 BACK。 */
    static boolean isInputMethodPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return pkg.startsWith("com.android.inputmethod.")
                || pkg.startsWith("com.google.android.inputmethod")
                || pkg.startsWith("com.sohu.inputmethod.")
                || pkg.startsWith("com.baidu.input")
                || pkg.startsWith("com.iflytek.inputmethod")
                || pkg.equals("com.samsung.android.honeyboard")
                || pkg.startsWith("com.miui.inputmethod");
    }

    /** 根据 getRootInActiveWindow() 的包名判断开屏看护本轮该怎么处理。 */
    static SplashForegroundState classifySplashForeground(String rootPkg) {
        if (rootPkg == null || rootPkg.isEmpty()) return SplashForegroundState.ROOT_NOT_READY;
        if (isDramaPackageName(rootPkg)) return SplashForegroundState.DRAMA_READY;
        if (isNonInterruptingSystemPackage(rootPkg)) return SplashForegroundState.SYSTEM_OVERLAY_PAUSE;
        return SplashForegroundState.LEFT_DRAMA;
    }

    /** 是否还处在「等待根节点就绪 / 等待系统弹窗消失」的宽限时间内。 */
    static boolean shouldKeepWaitingForSplashContent(long nowMs, long splashStartedAtMs) {
        return nowMs - splashStartedAtMs < SPLASH_TRANSIENT_WAIT_TIMEOUT_MS;
    }

    /**
     * 根据本轮前台状态给出看护动作。约定：只有 DRAMA_READY 会返回 RUN_DRAMA_CHECKS，
     * 其他所有分支（null 根节点、系统弹窗遮挡、超时放弃）都绝不执行点击或 BACK。
     *
     * @param currentPauseMs 本轮连续暂停已持续的毫秒数（未暂停传 0）
     */
    static SplashTickDecision decideSplashTick(SplashForegroundState state, long nowMs,
                                               long notReadySinceMs, long currentPauseMs) {
        if (state == null || state == SplashForegroundState.LEFT_DRAMA) {
            return SplashTickDecision.CANCEL_LEFT_DRAMA;
        }
        if (state == SplashForegroundState.DRAMA_READY) {
            return SplashTickDecision.RUN_DRAMA_CHECKS;
        }
        if (state == SplashForegroundState.SYSTEM_OVERLAY_PAUSE) {
            // 系统授权弹窗不按 7s 根节点超时取消：弹窗还在就继续暂停等它自己消失，绝不对弹窗 BACK。
            return currentPauseMs < SPLASH_OVERLAY_PAUSE_MAX_MS
                    ? SplashTickDecision.PAUSE_KEEP_WAITING
                    : SplashTickDecision.CANCEL_WAIT_TIMEOUT;
        }
        return shouldKeepWaitingForSplashContent(nowMs, notReadySinceMs)
                ? SplashTickDecision.PAUSE_KEEP_WAITING
                : SplashTickDecision.CANCEL_WAIT_TIMEOUT;
    }

    /**
     * 计算开屏窗口「实际可读」的累计时长：扣除所有非 DRAMA_READY 暂停时段，
     * 确保系统弹窗消失或窗口重新 attach 后，1.2s 倒计时不会瞬间跳到点而误按 BACK。
     */
    static long computeSplashElapsedMs(long nowMs, long enteredAtMs, long pausedTotalMs, long pauseStartedAtMs) {
        long currentPauseMs = pauseStartedAtMs > 0L ? Math.max(0L, nowMs - pauseStartedAtMs) : 0L;
        return Math.max(0L, nowMs - enteredAtMs - Math.max(0L, pausedTotalMs) - currentPauseMs);
    }

    /** 点击跳过后给宿主自行切走的最短宽限时间。 */
    static final long SPLASH_SKIP_CLICK_GRACE_MS = 600L;

    /**
     * 开屏内容已可读时的动作决策（纯函数）。
     * 关键不变量：
     * 1. 只要主页底部 Tab 出现、激励保护生效或有激励解锁文案，绝不返回 CLICK_SKIP（除主页残留跳过按钮外）或 BACK；
     * 2. 只有有效可读时长（扣除暂停）满 SPLASH_BACK_TIMEOUT_MS 且刚点跳过已超过 600ms 宽限，才会 BACK；
     * 3. 每次 BACK 后调用方应把 clockBaseAtMs 重置为当前时间、pausedTotalMs 清零，保证下一次 BACK 重新攒满 1.2s；
     * 4. BACK 达到 2 次后只可能返回 FINISH_MAX_BACKS（冷却观察），绝不无限 BACK。
     */
    static SplashContentAction decideSplashContent(
            long nowMs, long clockBaseAtMs, long pausedTotalMs, long pauseStartedAtMs,
            long lastSkipAtMs, int backSentCount, boolean clickThrottled,
            boolean rewardProtected, boolean hasExplicitRewardFlow,
            boolean hasMainHomeTabs, boolean hasSkipNode) {
        return decideSplashContent(nowMs, clockBaseAtMs, pausedTotalMs, pauseStartedAtMs,
                lastSkipAtMs, backSentCount, clickThrottled, rewardProtected, hasExplicitRewardFlow,
                hasMainHomeTabs, hasSkipNode, true);
    }

    static SplashContentAction decideSplashContent(
            long nowMs, long clockBaseAtMs, long pausedTotalMs, long pauseStartedAtMs,
            long lastSkipAtMs, int backSentCount, boolean clickThrottled,
            boolean rewardProtected, boolean hasExplicitRewardFlow,
            boolean hasMainHomeTabs, boolean hasSkipNode, boolean backWindowAllowed) {
        if (rewardProtected || hasExplicitRewardFlow) {
            return SplashContentAction.CANCEL_PROTECTED;
        }
        if (hasMainHomeTabs) {
            return SplashContentAction.CANCEL_MAIN_PAGE;
        }

        boolean inSkipGrace = lastSkipAtMs > 0L && nowMs - lastSkipAtMs < SPLASH_SKIP_CLICK_GRACE_MS;
        if (hasSkipNode && !clickThrottled && !inSkipGrace) {
            return SplashContentAction.CLICK_SKIP;
        }

        long elapsed = computeSplashElapsedMs(nowMs, clockBaseAtMs, pausedTotalMs, pauseStartedAtMs);
        if (elapsed >= SPLASH_BACK_TIMEOUT_MS && !inSkipGrace) {
            if (!backWindowAllowed) return SplashContentAction.KEEP_OBSERVING;
            return backSentCount < 2 ? SplashContentAction.BACK : SplashContentAction.FINISH_MAX_BACKS;
        }
        return SplashContentAction.KEEP_OBSERVING;
    }

    /**
     * 收到窗口状态事件类名时，是否应取消正在进行的开屏看护。
     * 注意：MainFragmentActivity 绝不单凭事件类名取消——它是 SplashActivity 的别名，
     * 且 OpeningScreenADActivity 叠加在主页上时底层也会发 MainFragmentActivity 事件（实测间隔仅 1ms）。
     * 主页是否加载完成只由真实节点树的底部 Tab 指纹（hasMainHomeTabs）判定。
     */
    static boolean shouldCancelSplashOnWindowStateClass(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        if (isSplashClassName(cls) || isBlockedAdContainerClassName(cls)) return false;
        if (isUserRewardActivity(cls)) return true;
        if (isGenericContainerClassName(cls)) return false;
        String c = cls.toLowerCase(Locale.ROOT);
        // MainFragmentActivity 是 SplashActivity 的别名，也是开屏广告底层压着的页面，绝不单凭事件类名取消；
        // 其他明确的业务 Activity（ShortSeriesActivity / HongguoSearchActivity / ReaderActivity 等）
        // 以及非容器的系统控件类名一旦在窗口状态变化中出现，说明已进入具体页面，取消开屏 BACK。
        if (c.endsWith(".mainfragmentactivity")) return false;
        if (c.startsWith("android.widget.") || c.startsWith("android.view.")) return false;
        return true;
    }

    /**
     * 当前是否仍处在「刚从外部进入红果的启动窗口期」内，允许对无 Tab、无跳过的黑屏开屏执行 BACK。
     * 用户已在 App 内浏览（如搜索页弹键盘、剧场页切换 Fragment）时不处于启动窗口期，绝不 BACK。
     */
    static boolean isWithinStartupBackWindow(long nowMs, long lastDramaForegroundAtMs) {
        long elapsed = nowMs - lastDramaForegroundAtMs;
        return elapsed >= 0L && elapsed <= SPLASH_BACK_ALLOWED_AFTER_ENTER_MS;
    }

    /**
     * 是否允许执行开屏 BACK：
     * - 明确开屏类名事件（SplashActivity / OpeningScreenADActivity）触发：不受 12s 启动窗口限制（热启动插屏常延迟出现），
     *   但仍需通过主页 Tab、激励保护、前台红果包名三重复核；
     * - 通用容器（FrameLayout）兜底观察触发：只在「刚从外部进入红果后的 12s 启动窗口期」内允许 BACK，
     *   防止在 App 内浏览普通页面（如搜索页 HongguoSearchActivity）时因弹键盘/切 Fragment 误 BACK。
     */
    static boolean isSplashBackAllowed(long nowMs, long lastDramaForegroundAtMs, boolean explicitSplashClass) {
        if (explicitSplashClass) return true;
        return isWithinStartupBackWindow(nowMs, lastDramaForegroundAtMs);
    }

    /**
     * 合并从 getWindows() / 根节点恢复到的窗口类名：红果开屏和主页根节点 className 常为 FrameLayout，
     * 不能用通用容器类名覆盖已知 Activity 类名（如 SplashActivity / MainFragmentActivity）。
     */
    static String mergeDramaWindowClassName(String previousCls, String observedRootCls) {
        if (observedRootCls != null && !observedRootCls.isEmpty()
                && !isGenericContainerClassName(observedRootCls)) {
            return observedRootCls;
        }
        if (previousCls != null && !previousCls.isEmpty()) return previousCls;
        return observedRootCls != null ? observedRootCls : "";
    }

    /**
     * 用户主动激励视频 / 激励广告页：这些 Activity 出现时不按 BACK、不强制划走。
     * 与被动广告容器区分的关键是名称含 RewardVideo / ExcitingVideo，而落地页浏览器是 AdBrowserActivity（应拦截）。
     */
    static boolean isUserRewardActivity(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        String c = cls.toLowerCase(Locale.ROOT);
        return c.contains("rewardvideoactivity")
                || c.contains("excitingvideoactivity")
                || c.contains("inspirevideoactivity")
                || c.contains("rewardadactivity")
                || c.contains(".rewardvideo.");
    }

    /**
     * 开屏窗口识别。
     * 注意：红果短剧的 com.dragon.read.pages.splash.SplashActivity 是桌面启动别名（指向 MainFragmentActivity），
     * 真正负责开屏广告的独立容器是 OpeningScreenADActivity；但在开屏展示阶段，前台 Activity 窗口类名确实会报告为
     * SplashActivity（番茄小说里同样如此）。因此把 SplashActivity 视为「开屏候选窗口」，配合 1.2s 观察与主页指纹
     * 复核（出现主界面底部 tab 立即取消 BACK）就能既抓住黑屏开屏，又不会误伤已经加载完成的主页。
     */
    static boolean isSplashClassName(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        String c = cls.toLowerCase(Locale.ROOT);
        // 排除小游戏引擎壳 Activity（名字恰好也叫 SplashActivity）
        if (c.contains("gamecenter") || c.contains("epicgames") || c.contains("miniapp")
                || c.contains(".bdp.")) {
            return false;
        }
        return c.endsWith(".openingscreenadactivity")
                || c.contains(".openingscreenad.")
                || c.endsWith(".splashactivity")
                || c.endsWith(".splashadsplashactivity")
                || c.endsWith(".splashadactivity");
    }

    /**
     * 非开屏的明确广告容器 / 广告落地页 / 广告下载引导页（应立即 BACK 拦截）。
     * 不含开屏（开屏走 1.2s 点跳过/BACK 专属通道），也不含用户激励视频播放页。
     */
    static boolean isBlockedAdContainerClassName(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        if (isSplashClassName(cls)) return false;
        String c = cls.toLowerCase(Locale.ROOT);
        if (isUserRewardActivity(c)) return false;

        // 红果 / 番茄业务层被动落地页与下载容器
        if (c.startsWith("com.dragon.read.ad.dark.")) return true;
        if (c.startsWith("com.dragon.read.pages.splash.ad.")) return true;
        if (c.startsWith("com.dragon.read.ad.immersive.")) return true;
        if (c.startsWith("com.dragon.read.ad.feedbanner.")) return true;
        if (c.equals("com.dragon.read.ad.exciting.video.adbrowseractivity")) return true;
        if (c.equals("com.dragon.read.ad.exciting.video.excitingdarkadactivity")) return true;
        if (c.equals("com.dragon.read.ad.exciting.video.excitingsubmitdialogactivity")) return true;
        if (c.startsWith("com.dragon.read.admodule.adfm.landing.activity.")) return true;

        // 广告 Lynx 容器
        if (c.equals("com.bytedance.tomato.lynxwebsdk.view.adlynxactivity")) return true;

        // 穿山甲 / Pangle SDK 独立广告落地页（不含激励视频播放页）
        if (c.contains("openadsdk") || c.contains("pangle")) {
            return c.contains("landing") || c.contains("browser") || c.contains("web")
                    || c.contains("splash") || c.contains("interstitial") || c.contains("fullscreen")
                    || c.contains("adlanding") || c.contains("appinfo");
        }

        // 广告下载、安装引导与跳转中转容器
        if (c.startsWith("com.ss.android.downloadlib.activity.")) return true;
        if (c.startsWith("com.ss.android.downloadlib.addownload.compliance.")) return true;
        if (c.startsWith("com.ss.android.downloadlib.custominstall.")) return true;
        if (c.startsWith("com.ss.android.socialbase.appdownloader.view.download")) return true;
        if (c.startsWith("com.ss.android.socialbase.appdownloader.view.jumpunknownsource")) return true;
        if (c.startsWith("com.ss.android.ad.applinksdk.")) return true;

        return false;
    }

    /** 已知业务/播放页面类名：一旦确认前台已经回到这类页面，必须立刻取消待执行的开屏 BACK。 */
    static boolean isKnownNonAdPageClassName(String cls) {
        if (cls == null || cls.isEmpty()) return false;
        if (isSplashClassName(cls) || isBlockedAdContainerClassName(cls)) return false;
        String c = cls.toLowerCase(Locale.ROOT);
        return c.contains(".shortseries") && c.contains("activity")
                || c.endsWith(".mainfragmentactivity")
                || c.endsWith(".readeractivity")
                || c.endsWith(".simplereaderactivity")
                || c.endsWith(".audioplayactivity");
    }

    /** 是否是通用容器类名（开屏加载初期窗口状态事件常报 FrameLayout，不能据此认为已经离开开屏）。 */
    static boolean isGenericContainerClassName(String cls) {
        if (cls == null || cls.isEmpty()) return true;
        String c = cls.toLowerCase(Locale.ROOT);
        return c.equals("android.widget.framelayout")
                || c.equals("android.widget.linearlayout")
                || c.equals("android.view.viewgroup")
                || c.equals("android.view.view")
                || c.equals("android.widget.relativelayout")
                || c.contains("decorview")
                || c.endsWith(".drawerlayout");
    }

    /**
     * 计算开屏下次检查延迟（ms）。elapsed < timeout 时返回不超过剩余时间的间隔，到期返回 0。
     */
    static long nextSplashCheckDelayMs(long elapsedMs) {
        if (elapsedMs >= SPLASH_BACK_TIMEOUT_MS) return 0L;
        long remain = SPLASH_BACK_TIMEOUT_MS - elapsedMs;
        return Math.max(50L, Math.min(remain, SPLASH_TICK_INTERVAL_MS));
    }

    /**
     * 倒计时卡点计算：根据首次看到的剩余秒数推算绝对结束时刻，避免每条 contentChanged 事件重置定时器。
     */
    static long computeCountdownEndAt(long nowMs, int seconds) {
        if (seconds <= 0) return nowMs + 60L;
        // 倒计时文案是向上取整或向下取整因宿主而异：按 seconds*1000 作为保守到期点
        return nowMs + seconds * 1000L;
    }

    static long countdownActionDelayMs(long nowMs, long countdownEndAt) {
        long remain = countdownEndAt - nowMs;
        if (remain <= 0L) return 80L;
        return Math.min(remain + 120L, 15000L);
    }

    /**
     * A scheduled countdown action may fire just after the host removed the final "0s" label.
     * If the tree no longer contains any ad signal, the normal page is already visible; swiping
     * it would move to a different episode/detail page. Only act when an ad fingerprint remains.
     */
    static boolean hasCountdownActionTarget(AdPromptMatcher.Prompt prompt, boolean hasCloseableAd,
                                             boolean hasStrongOverlay, boolean hasSkip,
                                             boolean hasClose) {
        return prompt != AdPromptMatcher.Prompt.NONE || hasCloseableAd
                || hasStrongOverlay || hasSkip || hasClose;
    }
}
