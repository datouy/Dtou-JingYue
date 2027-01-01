package com.dtou.nonroot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 免 Root 无障碍看护引擎（网络拦截 + 无障碍兜底 组合闭环版）：
 *
 * 1. 开屏广告（含网络拦截后无倒计时、无跳过按钮的黑屏开屏页）：
 *    - 感知 event.getClassName() 里的 SplashActivity / OpeningScreenADActivity，兼容首帧只报 FrameLayout 的情况；
 *    - 出现可见「跳过 / 跳过广告」按钮立即点击；
 *    - 开屏停留满 1.2s 仍无跳过或跳过未生效 -> 自动 BACK 退出开屏进入正片；
 *    - 若节点里已出现主界面底部 Tab（首页/剧场/我的），立即取消待执行的 BACK，绝不误退主页/正片。
 * 2. 广告容器页（AdBrowser / AdLanding / AdLynx / 穿山甲落地页 / 广告下载中转页）：
 *    - 识别到广告容器类名后 220ms 内按 BACK 关闭；执行前复核窗口仍是广告容器，避免开屏已自动关闭后补刀正片。
 * 3. 流内与倒计时广告：「上滑继续观看短剧」立即上滑，倒计时到点立即上滑/点关闭。
 * 4. 用户主动激励保护：穿山甲激励视频 Activity（RewardVideo / ExcitingVideo）和「看广告解锁 / 看完广告领奖励」
 *    流程不 BACK、不强杀；而「领1776金币 / 立即领取」等开屏广告角标不再触发激励保护。
 * 5. 防外跳：广告拉起系统浏览器、应用商店、应用宝或快应用时，200ms 内自动 BACK 退回宿主。
 */
public final class AdSkipAccessibilityService extends AccessibilityService {

    private static final String TAG = "JingYueSkip";

    private static final long SHORT_FIRST_SWIPE_DELAY_MS = 120L;
    private static final long SHORT_VERIFY_DELAY_MS = 1200L;
    private static final long SWIPE_COOLDOWN_AFTER_SUCCESS_MS = 3500L;
    private static final int MAX_VERIFY_RETRIES = 2;

    private static final long RETURN_FROM_EXTERNAL_DELAY_MS = 200L;
    private static final long EXTERNAL_RETURN_COOLDOWN_MS = 2000L;
    private static final long ACTION_THROTTLE_MS = 1500L;

    private static volatile boolean enabled;
    private static volatile boolean systemSwitchEnabled;
    private static final AtomicInteger skipCount = new AtomicInteger();
    private static final AtomicInteger splashSkipCount = new AtomicInteger();
    private static final AtomicInteger closeAdCount = new AtomicInteger();
    private static final AtomicInteger bounceBackCount = new AtomicInteger();

    private final Handler handler = new Handler(Looper.getMainLooper());

    // 所有访问红果节点树的扫描与动作（getRootInActiveWindow/getText/getChild 等同步 Binder 调用）
    // 全部放到单后台线程串行执行：红果冷启动主线程繁忙时绝不会把本服务的主线程 Handler 定时器一起卡死。
    private final ExecutorService workerExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "jingyue-guard-worker");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean splashWorkerQueued = new AtomicBoolean(false);
    private final AtomicBoolean contentWorkerQueued = new AtomicBoolean(false);
    private final AtomicBoolean adContainerWorkerQueued = new AtomicBoolean(false);
    private final AtomicBoolean contentScanScheduled = new AtomicBoolean(false);

    private boolean submitIfIdle(AtomicBoolean queued, Runnable task) {
        if (queued.getAndSet(true)) return false;
        try {
            workerExecutor.execute(() -> {
                try {
                    task.run();
                } finally {
                    queued.set(false);
                }
            });
            return true;
        } catch (RuntimeException rejected) {
            queued.set(false);
            return false;
        }
    }

    private void executeOnWorker(Runnable task) {
        try {
            workerExecutor.execute(task);
        } catch (RuntimeException ignored) {
            // onDestroy may race with an already-posted main-thread callback.
        }
    }

    private void enqueueSplashGuardWorker(long delayMs) {
        handler.postDelayed(() -> {
            if (!enabled || !splashTracking) return;
            submitIfIdle(splashWorkerQueued, this::runSplashGuard);
        }, Math.max(0L, delayMs));
    }

    // ── 流内 / 倒计时广告状态 ──
    // Handler only dispatches; every getRootInActiveWindow()/tree scan stays on the single worker.
    private final Runnable shortFirstTask = () -> executeOnWorker(this::runShortFirst);
    private final Runnable shortVerifyTask = () -> executeOnWorker(this::runShortVerify);
    private volatile boolean swipePending;
    private volatile boolean shortActionInFlight;
    private volatile int shortRetryCount;
    private volatile long lastSuccessfulSwipeAt;
    private volatile long lastAdActionAt;
    private volatile long countdownEndAtElapsed;

    // ── 窗口与开屏状态（全部只在主线程访问） ──
    private volatile String lastWindowClassName = "";
    private final java.util.concurrent.atomic.AtomicLong windowStateEpoch = new java.util.concurrent.atomic.AtomicLong();
    private volatile String lastDramaWindowClassName = "";
    private volatile String lastForegroundPkg = "";
    private volatile long lastDramaForegroundAt;
    private volatile long splashCooldownUntil;

    private volatile boolean splashTracking;
    private volatile boolean splashExplicitClassTriggered;
    private volatile long splashObserveStartedAt;
    private volatile long splashEnteredAt;
    private volatile long splashContentReadyAt;
    private volatile boolean splashWaitingForContent;
    private volatile long splashNotReadySince;
    private volatile long splashPauseStartedAt;
    private volatile long splashPausedTotalMs;
    private volatile long splashLastBackAt;
    private volatile long splashLastSkipAt;
    private volatile int splashBackSentCount;

    private volatile boolean adContainerBackPending;
    private volatile long lastAdContainerBackAt;
    private volatile String pendingAdContainerClassName = "";

    private volatile boolean rewardActivityActive;
    private volatile long nextContentScanAt;
    private volatile long lastScanHadSignalAt;
    private volatile long lastNonInterruptingEventAt;

    // ── 外跳状态 ──
    private volatile long lastExternalReturnAt;
    private volatile boolean returnPending;

    // ════════════════════════ 生命周期 ════════════════════════

    public static boolean isEnabled() {
        return enabled || systemSwitchEnabled;
    }

    public static boolean isEnabledInSettings(android.content.Context context) {
        try {
            String setting = android.provider.Settings.Secure.getString(
                    context.getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            systemSwitchEnabled = false;
            if (setting == null) return enabled;
            String target = context.getPackageName() + "/" + AdSkipAccessibilityService.class.getName();
            String shortTarget = context.getPackageName() + "/." + AdSkipAccessibilityService.class.getSimpleName();
            // Avoid allocating String[] via split() on the main thread.
            int start = 0;
            int len = setting.length();
            while (start <= len) {
                int colon = setting.indexOf(':', start);
                int end = colon >= 0 ? colon : len;
                String item = setting.substring(start, end);
                if (target.equalsIgnoreCase(item) || shortTarget.equalsIgnoreCase(item)) {
                    systemSwitchEnabled = true;
                    return true;
                }
                if (colon < 0) break;
                start = colon + 1;
            }
            return enabled;
        } catch (Throwable t) {
            return enabled;
        }
    }

    /** Returns cached enabled state without IPC; safe to call on the UI refresh timer. */
    public static boolean isEnabledCached() {
        return enabled || systemSwitchEnabled;
    }

    public static int getSkipCount() {
        return skipCount.get();
    }

    public static int getSplashSkipCount() {
        return splashSkipCount.get();
    }

    public static int getCloseAdCount() {
        return closeAdCount.get();
    }

    public static int getBounceBackCount() {
        return bounceBackCount.get();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        enabled = true;
        Log.i(TAG, "accessibility guard connected (window-aware v2)");
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        disableInternal();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        disableInternal();
        workerExecutor.shutdownNow();
        super.onDestroy();
    }

    private void disableInternal() {
        enabled = false;
        systemSwitchEnabled = false;
        handler.removeCallbacksAndMessages(null);
        contentScanScheduled.set(false);
        shortActionInFlight = false;
        swipePending = false;
        returnPending = false;
        splashTracking = false;
        splashContentReadyAt = 0L;
        splashWaitingForContent = false;
        splashNotReadySince = 0L;
        splashPauseStartedAt = 0L;
        splashPausedTotalMs = 0L;
        countdownEndAtElapsed = 0L;
        shortRetryCount = 0;
        lastSuccessfulSwipeAt = 0L;
        lastAdActionAt = 0L;
        adContainerBackPending = false;
        rewardActivityActive = false;
        lastForegroundPkg = "";
    }

    // ════════════════════════ 无障碍事件入口（零节点扫描，绝不阻塞主线程） ════════════════════════

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!enabled || event == null) return;
        long now = SystemClock.uptimeMillis();

        // event 的这些字段都来自本地已反序列化的 Parcel，不产生跨进程 Binder 调用
        CharSequence pkgCs = event.getPackageName();
        String pkg = pkgCs != null ? pkgCs.toString() : "";
        int type = event.getEventType();

        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;
        }

        // 1. 外跳看护：非目标宿主、非安全系统界面，按窗口状态变化退回
        if (!pkg.isEmpty() && !isDramaPackage(pkg)) {
            // 本 App 自身后台窗口变化 / 系统授权弹窗 / SystemUI 状态栏与 Toast / 软键盘均属于非离开遮挡：
            // 不改写 lastForegroundPkg、不取消开屏或广告容器看护（真实切到桌面/其他 App 由 TYPE_WINDOW_STATE_CHANGED
            // 或后台 worker 的活跃根节点包名轮询确认）。
            if (pkg.equals(getPackageName())
                    || AdGuardPolicy.isNonInterruptingSystemPackage(pkg)
                    || AdGuardPolicy.isInputMethodPackage(pkg)) {
                lastNonInterruptingEventAt = now;
                return;
            }

            // 广告外跳退回仅由真正的窗口切换（TYPE_WINDOW_STATE_CHANGED）触发
            if (!isSafeSystemOrOwnPackage(pkg) && type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && isLikelyAdRedirectTarget(pkg)
                    && now - lastExternalReturnAt >= EXTERNAL_RETURN_COOLDOWN_MS) {
                if (!returnPending) {
                    returnPending = true;
                    handler.postDelayed(returnExternalTask, RETURN_FROM_EXTERNAL_DELAY_MS);
                }
            }

            // 只有「窗口切换 / 窗口集合变化」才代表前台应用可能真的切走了；
            // 后台 App 或悬浮控件的 contentChanged 不改写 lastForegroundPkg，也不取消看护。
            // 关键：TYPE_WINDOWS_CHANGED 的 getPackageName() 只是「发生变化的那个窗口」的包名（可能是后台窗口、
            // 输入法或悬浮窗），绝不代表前台应用切换！只有 TYPE_WINDOW_STATE_CHANGED 才能更新前台归属。
            boolean foregroundSwitchEvent = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            if (foregroundSwitchEvent && !pkg.equals(lastForegroundPkg)) {
                // 事件可能比真实活跃窗口晚到（例如刚收到的非红果事件时红果已重新 attach），以活跃窗口复核为准
                String confirmedFg = resolveForegroundPackageForSwitch(pkg, now);
                if (!confirmedFg.isEmpty() && !confirmedFg.equals(pkg)
                        && (isDramaPackage(confirmedFg)
                        || AdGuardPolicy.isNonInterruptingSystemPackage(confirmedFg)
                        || AdGuardPolicy.isInputMethodPackage(confirmedFg))) {
                    return;
                }
                String prevPkg = lastForegroundPkg;
                lastForegroundPkg = confirmedFg.isEmpty() ? pkg : confirmedFg;
                if (isDramaPackage(prevPkg)) {
                    // 离开了红果/番茄，取消所有开屏与广告容器动作，避免切回时误触发
                    cancelSplashTracking("left drama to " + pkg);
                    cancelAdContainerBack("left drama to " + pkg);
                    rewardActivityActive = false;
                }
            }
            return;
        }

        // pkg 属于红果：main 线程绝不调用 getRootInActiveWindow()（红果冷启动主线程繁忙时 Binder 同步调用会卡住主线程数秒）。
        // 红果窗口状态事件本身就代表红果窗口正在前台建立或更新，真实前台归属由后台 worker 的 runSplashGuard 周期复核。
        if (!isDramaPackage(lastForegroundPkg)) {
            lastDramaForegroundAt = now;
        } else if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && now - lastDramaForegroundAt > 5000L) {
            lastDramaForegroundAt = now;
        }
        if (isDramaPackage(pkg)) {
            lastForegroundPkg = pkg;
        }

        // 3. 窗口类名感知：开屏 / 广告容器 / 激励视频
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            windowStateEpoch.incrementAndGet();
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            CharSequence cn = event.getClassName();
            String cls = cn != null ? cn.toString() : "";
            handleWindowClassChange(cls, now, type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        }

        // 4. 普通内容扫描：节流合并，绝不每条 contentChanged 都扫树
        scheduleCoalescedContentScan(now);
    }

    private void handleWindowClassChange(String cls, long now, boolean isWindowTransition) {
        boolean typeIsStateChange = isWindowTransition;
        if (cls.isEmpty()) return;
        String prevClass = lastWindowClassName;
        lastWindowClassName = cls;

        // 激励视频 Activity（穿山甲 RewardVideo / 宿主 ExcitingVideo）：立即保护，取消任何开屏/容器动作
        if (AdGuardPolicy.isUserRewardActivity(cls)) {
            if (!rewardActivityActive) {
                Log.i(TAG, "user reward activity entered, protect: " + cls);
            }
            rewardActivityActive = true;
            cancelSplashTracking("reward activity");
            cancelAdContainerBack("reward activity");
            lastDramaWindowClassName = cls;
            return;
        }
        if (!AdGuardPolicy.isGenericContainerClassName(cls)) {
            rewardActivityActive = false;
        }

        if (AdGuardPolicy.isSplashClassName(cls)) {
            Log.i(TAG, "splash window class: " + cls);
            lastDramaWindowClassName = cls;
            cancelAdContainerBack("enter splash");
            beginSplashTracking(cls, now, true);
            return;
        }

        if (AdGuardPolicy.isBlockedAdContainerClassName(cls)) {
            cancelSplashTracking("enter ad container " + cls);
            scheduleAdContainerBack(cls, now);
            return;
        }

        // 窗口状态切到明确非主页类名的独立页面（如 ShortSeriesActivity 正片页）时取消开屏看护；
        // MainFragmentActivity（SplashActivity 别名 / 开屏广告底层页面）绝不单凭事件类名取消，统一由底部 Tab 指纹判断。
        if (AdGuardPolicy.shouldCancelSplashOnWindowStateClass(cls)) {
            lastDramaWindowClassName = cls;
            if (splashTracking) {
                cancelSplashTracking("window state changed to non-splash page " + cls);
            }
        } else if (AdGuardPolicy.isGenericContainerClassName(cls) && now >= splashCooldownUntil) {
            // 通用容器（FrameLayout）兜底观察：严格限制在「刚从外部进入红果后的启动窗口期」内。
            // 进入红果内部业务页（如搜索页 HongguoSearchActivity、剧场详情页）后弹出的 FrameLayout
            // 绝不开启开屏观察；只有明确开屏类名事件（SplashActivity / OpeningScreenADActivity）才不受此限。
            long sinceDramaEntered = now - lastDramaForegroundAt;
            if (!splashTracking && !rewardActivityActive && typeIsStateChange
                    && sinceDramaEntered >= 0L
                    && sinceDramaEntered < AdGuardPolicy.STARTUP_OBSERVE_WINDOW_MS) {
                beginSplashTracking("startup-container:" + cls, now, false);
            }
        }
        if (!cls.equals(prevClass)) {
            Log.i(TAG, "window class: " + cls);
        }
    }

    // ════════════════════════ 开屏看护（点跳过 / 1.2s 无跳过 BACK） ════════════════════════

    private void beginSplashTracking(String cls, long now, boolean explicitSplashClass) {
        if (now < splashCooldownUntil) return;
        if (!splashTracking) {
            splashTracking = true;
            splashObserveStartedAt = now;
            splashEnteredAt = now;
            splashContentReadyAt = 0L;
            splashWaitingForContent = false;
            splashNotReadySince = now;
            splashPauseStartedAt = 0L;
            splashPausedTotalMs = 0L;
            splashBackSentCount = 0;
            splashLastBackAt = 0L;
        splashLastSkipAt = 0L;
            splashExplicitClassTriggered = explicitSplashClass;
            Log.i(TAG, "splash guard started: " + cls);
            // 立刻尝试点一次「跳过」（如果有），并安排周期检查
            enqueueSplashGuardWorker(0L);
        }
    }

    private void cancelSplashTracking(String reason) {
        if (splashTracking) {
            Log.i(TAG, "splash guard cancel: " + reason);
        }
        splashTracking = false;
        splashObserveStartedAt = 0L;
        splashEnteredAt = 0L;
        splashContentReadyAt = 0L;
        splashWaitingForContent = false;
        splashNotReadySince = 0L;
        splashPauseStartedAt = 0L;
        splashPausedTotalMs = 0L;
    }


    private void runSplashGuard() {
        // 本轮 worker 执行期间只计算期望的下一次轮询延迟（>=0 表示继续轮询，-1 表示停止），结束时释放锁后统一投递
        long nextDelayMs = -1L;
        try {
            nextDelayMs = runSplashGuardOnce();
        } finally {
            splashWorkerQueued.set(false);
            if (enabled && splashTracking) {
                // A cancel+new-splash sequence can arrive while the old worker is still
                // unwinding. Never leave the new generation without a scheduled pass.
                enqueueSplashGuardWorker(Math.max(0L, nextDelayMs));
            }
        }
    }

    private long runSplashGuardOnce() {
        if (!enabled || !splashTracking) return -1L;
        long now = SystemClock.uptimeMillis();

        // 若追踪期间发生了「非开屏业务页面」的窗口状态切换（如冷启动到主页后又进了搜索页 HongguoSearchActivity），
        // 旧开屏窗口已被替换，立即取消看护，绝不把半段开屏计时带到新页面执行 BACK。
        if (AdGuardPolicy.shouldCancelSplashOnWindowStateClass(lastWindowClassName)
                && !lastWindowClassName.toLowerCase(java.util.Locale.ROOT).endsWith(".mainfragmentactivity")) {
            cancelSplashTracking("window state changed to non-splash activity " + lastWindowClassName);
            scheduleCoalescedContentScan(now);
            return -1L;
        }

        // 前台归属判定：先读一次活跃根节点（后台线程执行，红果主线程繁忙也不会卡死看护主线程）。
        AccessibilityNodeInfo probeRoot = getRootInActiveWindow();
        String rootPkg = readNodePackage(probeRoot);
        String rootCls = readNodeClass(probeRoot);
        AdGuardPolicy.SplashForegroundState fgState = AdGuardPolicy.classifySplashForeground(rootPkg);

        if (fgState == AdGuardPolicy.SplashForegroundState.ROOT_NOT_READY
                || fgState == AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE) {
            // 无论是根节点未就绪，还是上一轮被系统弹窗遮挡暂停：都查一次 getWindows()。
            // 只有当 getWindows() 中「当前 isActive()（或 isFocused()）的窗口」已经变回红果时，恢复函数才返回非 null；
            // 只要系统弹窗面板还开着（active 窗口仍是 SystemUI / permissioncontroller），恢复函数返回 null，继续暂停。
            WindowRecovery recovered = recoverDramaRootFromWindows();
            if (recovered != null) {
                recycleQuietly(probeRoot);
                probeRoot = recovered.root;
                rootPkg = recovered.pkg;
                rootCls = recovered.cls;
                fgState = AdGuardPolicy.SplashForegroundState.DRAMA_READY;
            } else if (isRecentOverlayEventWithin(now, 600L)) {
                fgState = AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE;
            }
        }

        AdGuardPolicy.SplashTickDecision decision = AdGuardPolicy.decideSplashTick(
                fgState, now, splashNotReadySince,
                splashPauseStartedAt > 0L ? now - splashPauseStartedAt : 0L);

        if (decision != AdGuardPolicy.SplashTickDecision.RUN_DRAMA_CHECKS) {
            recycleQuietly(probeRoot);
            if (decision == AdGuardPolicy.SplashTickDecision.CANCEL_LEFT_DRAMA) {
                lastForegroundPkg = rootPkg;
                cancelAdContainerBack("foreground left drama (" + rootPkg + ")");
                rewardActivityActive = false;
                cancelSplashTracking("foreground left drama (" + rootPkg + ")");
                return -1L;
            }
            if (decision == AdGuardPolicy.SplashTickDecision.CANCEL_WAIT_TIMEOUT) {
                cancelSplashTracking(fgState == AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE
                        ? "system overlay paused over " + AdGuardPolicy.SPLASH_OVERLAY_PAUSE_MAX_MS + "ms, cancel without BACK"
                        : "splash root still unavailable for " + (now - splashNotReadySince) + "ms, cancel without BACK");
                return -1L;
            }

            // PAUSE_KEEP_WAITING：记录暂停起点（冻结 1.2s BACK 时钟），绝不点击、绝不按 BACK
            if (splashPauseStartedAt == 0L) {
                splashPauseStartedAt = now;
            }
            if (fgState == AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE) {
                splashNotReadySince = now;
            } else if (splashNotReadySince == 0L) {
                splashNotReadySince = now;
            }
            if (!splashWaitingForContent) {
                splashWaitingForContent = true;
                Log.i(TAG, "splash paused (" + fgState + ", rootPkg=" + rootPkg + "), keep observing without BACK");
            }
            return AdGuardPolicy.SPLASH_TRANSIENT_RETRY_MS;
        }

        // ── 以下仅 DRAMA_READY：窗口可读且属于红果，probeRoot 非空（所有权移交 scanPrompts） ──
        if (splashPauseStartedAt != 0L) {
            splashPausedTotalMs += Math.max(0L, now - splashPauseStartedAt);
            splashPauseStartedAt = 0L;
        }
        splashNotReadySince = now;

        if (splashContentReadyAt == 0L) {
            splashContentReadyAt = now;
            splashEnteredAt = now;
            splashPausedTotalMs = 0L;
            splashPauseStartedAt = 0L;
            splashLastSkipAt = 0L;
            splashBackSentCount = 0;
            splashLastBackAt = 0L;
            Log.i(TAG, "splash content ready (waited " + (now - splashObserveStartedAt)
                    + "ms, rootPkg=" + rootPkg + ", rootCls=" + rootCls + "), start 1.2s clock");
            splashWaitingForContent = false;
        }

        if (AdGuardPolicy.shouldCancelSplashOnWindowStateClass(rootCls)
                && now - splashContentReadyAt > 300L) {
            recycleQuietly(probeRoot);
            cancelSplashTracking("active root is non-splash page " + rootCls);
            scheduleCoalescedContentScan(now);
            return -1L;
        }

        long epochBeforeScan = windowStateEpoch.get();
        ScanResult sr = scanPrompts(probeRoot);
        try {
        long afterScanMs = SystemClock.uptimeMillis();

        // 扫描结束后复核：若扫描期间窗口状态发生过切换（例如从开屏切到了主页或搜索页），
        // 本次扫描结果属于旧窗口快照，绝不据此点跳过或 BACK，立即丢弃并进入下一轮重新确认。
        if (windowStateEpoch.get() != epochBeforeScan) {
            if (AdGuardPolicy.shouldCancelSplashOnWindowStateClass(lastWindowClassName)) {
                cancelSplashTracking("window changed during splash scan to " + lastWindowClassName);
                scheduleCoalescedContentScan(afterScanMs);
                return -1L;
            }
            // 窗口刚发生变化，重置有效计时窗口重新观察
            splashEnteredAt = afterScanMs;
            splashPausedTotalMs = 0L;
            splashPauseStartedAt = 0L;
            return 120L;
        }
        if (afterScanMs - now > 800L) {
            // 本次扫描耗时过长（超过 800ms，说明红果主线程正忙或正在切换界面），不使用过期计时决策 BACK
            splashEnteredAt = afterScanMs;
            splashPausedTotalMs = 0L;
            splashPauseStartedAt = 0L;
            return 120L;
        }

        now = afterScanMs;
        long elapsed = AdGuardPolicy.computeSplashElapsedMs(now, splashEnteredAt, splashPausedTotalMs, 0L);
        AdGuardPolicy.SplashContentAction action = AdGuardPolicy.decideSplashContent(
                now, splashEnteredAt, splashPausedTotalMs, 0L,
                splashLastSkipAt, splashBackSentCount,
                now - lastAdActionAt < 800L,
                rewardActivityActive,
                sr.hasExplicitRewardFlow, sr.hasMainHomeTabs, sr.skipNode != null,
                AdGuardPolicy.isSplashBackAllowed(now, lastDramaForegroundAt, splashExplicitClassTriggered));

        switch (action) {
            case CANCEL_PROTECTED:
                cancelSplashTracking("protected reward flow");
                scheduleCoalescedContentScan(now);
                return -1L;
            case CANCEL_MAIN_PAGE:
                if (sr.skipNode != null && isStillOnDramaWindow()) {
                    tryClickSkipOnly(sr, "home-tabs-visible");
                }
                cancelSplashTracking("main home tabs visible");
                scheduleCoalescedContentScan(now);
                return -1L;
            case CLICK_SKIP:
                if (isStillOnDramaWindow() && tryClickSkipOnly(sr, "splash-skip")) {
                    lastAdActionAt = now;
                    splashLastSkipAt = now;
                }
                return AdGuardPolicy.SPLASH_SKIP_CLICK_GRACE_MS;
            case BACK:
                if (!AdGuardPolicy.isSplashBackAllowed(now, lastDramaForegroundAt, splashExplicitClassTriggered)) {
                    cancelSplashTracking("outside startup back window (" + (now - lastDramaForegroundAt)
                            + "ms since drama foreground, explicitSplash=" + splashExplicitClassTriggered + "), skip BACK");
                    return -1L;
                }
                if (!isStillOnDramaWindow()) {
                    cancelSplashTracking("foreground changed before splash BACK, skip BACK");
                    return -1L;
                }
                splashBackSentCount++;
                splashLastBackAt = now;
                lastSuccessfulSwipeAt = now;
                Log.i(TAG, "splash has no working skip after " + elapsed + "ms active content (content ready at +"
                        + (splashContentReadyAt - splashObserveStartedAt) + "ms) -> BACK (#"
                        + splashBackSentCount + ") lastEventCls=" + lastWindowClassName);
                performGlobalAction(GLOBAL_ACTION_BACK);
                splashSkipCount.incrementAndGet();

                if (splashBackSentCount < 2) {
                    splashEnteredAt = now;
                    splashPausedTotalMs = 0L;
                    splashPauseStartedAt = 0L;
                    splashLastSkipAt = 0L;
                    return 700L;
                } else {
                    cancelSplashTracking("splash back attempts finished, cool down");
                    splashCooldownUntil = now + 8000L;
                    nextContentScanAt = 0L;
                    scheduleCoalescedContentScan(now);
                    return -1L;
                }
            case FINISH_MAX_BACKS:
                cancelSplashTracking("splash back attempts finished, cool down");
                splashCooldownUntil = now + 8000L;
                nextContentScanAt = 0L;
                scheduleCoalescedContentScan(now);
                return -1L;
            case KEEP_OBSERVING:
            default:
                return AdGuardPolicy.nextSplashCheckDelayMs(elapsed);
        }
        } finally {
            sr.release();
        }
    }

    private boolean tryClickSkipOnly(ScanResult sr, String reason) {
        AccessibilityNodeInfo node = sr.skipNode;
        if (node == null) {
            sr.release();
            return false;
        }
        try {
            String txt = str(node.getText()) + str(node.getContentDescription());
            if (performNodeClick(node)) {
                splashSkipCount.incrementAndGet();
                lastSuccessfulSwipeAt = SystemClock.uptimeMillis();
                Log.i(TAG, "clicked skip (" + reason + "): " + txt);
                return true;
            }
            return false;
        } finally {
            sr.release();
        }
    }

    // ════════════════════════ 广告容器页拦截（复核类名后 BACK） ════════════════════════

    private void scheduleAdContainerBack(String cls, long now) {
        if (now - lastAdContainerBackAt < AdGuardPolicy.AD_CONTAINER_COOLDOWN_MS) return;
        if (adContainerBackPending && pendingAdContainerClassName.equals(cls)) return;

        pendingAdContainerClassName = cls;
        adContainerBackPending = true;
        handler.removeCallbacks(adContainerBackTask);
        handler.postDelayed(adContainerBackTask, AdGuardPolicy.AD_CONTAINER_BACK_DELAY_MS);
        Log.i(TAG, "ad container activity detected: " + cls + " -> schedule BACK");
    }

    private void cancelAdContainerBack(String reason) {
        if (adContainerBackPending) {
            Log.i(TAG, "ad container BACK cancel: " + reason);
        }
        adContainerBackPending = false;
        pendingAdContainerClassName = "";
        handler.removeCallbacks(adContainerBackTask);
    }

    private final Runnable adContainerBackTask = () -> {
        if (!enabled) return;
        submitIfIdle(adContainerWorkerQueued, this::runAdContainerBack);
    };

    private void runAdContainerBack() {
        adContainerBackPending = false;
        if (!enabled || rewardActivityActive) return;
        if (!isForegroundDramaIgnoringOverlay()) return;

        // 复核当前活跃窗口类名：必须是广告容器，防止延迟执行时误杀已经回到的正片
        String cls = currentWindowClassName();
        String target = cls != null && !cls.isEmpty() && !AdGuardPolicy.isGenericContainerClassName(cls)
                ? cls : lastWindowClassName;
        if (AdGuardPolicy.isUserRewardActivity(target)) return;
        if (!AdGuardPolicy.isBlockedAdContainerClassName(target)) {
            Log.i(TAG, "ad container already closed (now " + target + "), skip BACK");
            return;
        }

        long now = SystemClock.uptimeMillis();
        if (now - lastAdContainerBackAt < 800L) return;
        lastAdContainerBackAt = now;
        lastAdActionAt = now;
        Log.i(TAG, "pressing BACK on ad container: " + target);
        performGlobalAction(GLOBAL_ACTION_BACK);
        closeAdCount.incrementAndGet();
    }

    // ════════════════════════ 普通内容扫描（节流合并） ════════════════════════

    private final Runnable contentScanTask = new Runnable() {
        @Override
        public void run() {
            contentScanScheduled.set(false);
            dispatchContentScan(this);
        }
    };

    private void scheduleContentScanAt(long deadlineUptimeMs) {
        if (!contentScanScheduled.compareAndSet(false, true)) return;
        long delayMs = Math.max(50L, deadlineUptimeMs - SystemClock.uptimeMillis());
        handler.postDelayed(contentScanTask, delayMs);
    }

    private void dispatchContentScan(Runnable self) {
        if (!enabled) return;
        long now = SystemClock.uptimeMillis();
        if (now < nextContentScanAt) {
            scheduleContentScanAt(nextContentScanAt);
            return;
        }
        submitIfIdle(contentWorkerQueued, this::runContentScan);
    }

    private void scheduleCoalescedContentScan(long now) {
        scheduleContentScanAt(now < nextContentScanAt ? nextContentScanAt : now + 60L);
    }

    private void runContentScan() {
        if (!enabled) return;
        long now = SystemClock.uptimeMillis();
        if (now < nextContentScanAt) {
            scheduleContentScanAt(nextContentScanAt);
            return;
        }
        if (!enabled || splashTracking) return;
        if (!isForegroundDrama()) return;

        ScanResult sr = scanPrompts();
        try {
        if (!enabled) return;
        boolean activeSignal = sr.prompt != AdPromptMatcher.Prompt.NONE
                || sr.hasCloseableAd || sr.hasStrongAdOverlay;
        if (activeSignal) lastScanHadSignalAt = now;
        nextContentScanAt = now + ((now - lastScanHadSignalAt < 5000L || shortActionInFlight)
                ? AdGuardPolicy.ACTIVE_CONTENT_SCAN_INTERVAL_MS
                : AdGuardPolicy.NORMAL_CONTENT_SCAN_INTERVAL_MS);

        // 激励视频 Activity 或明确激励解锁文案：不强杀
        if (rewardActivityActive || AdGuardPolicy.isUserRewardActivity(lastDramaWindowClassName)) {
            return;
        }
        if (sr.hasExplicitRewardFlow && sr.prompt == AdPromptMatcher.Prompt.NONE
                && !sr.hasCloseableAd && !sr.hasStrongAdOverlay) {
            return;
        }
        if (splashTracking) {
            return; // 开屏专属任务自行处理
        }

        // 倒计时广告
        if (sr.prompt == AdPromptMatcher.Prompt.COUNTDOWN) {
            shortActionInFlight = false;
            swipePending = false;
            handler.removeCallbacks(shortFirstTask);
            if (sr.countdownSeconds <= 0) {
                if (now - lastAdActionAt >= 1500L) {
                    runCountdownFinishedNow(sr, now);
                }
            } else {
                scheduleCountdownAction(sr.countdownSeconds, now);
            }
            return;
        }

        // 立即可上滑的流内广告
        if (sr.prompt == AdPromptMatcher.Prompt.SHORT) {
            cancelCountdownTask();
            if (!shortActionInFlight && !swipePending
                    && now - lastSuccessfulSwipeAt >= SWIPE_COOLDOWN_AFTER_SUCCESS_MS) {
                swipePending = true;
                handler.postDelayed(shortFirstTask, SHORT_FIRST_SWIPE_DELAY_MS);
            }
            return;
        }

        // 贴片关闭 / 跳过按钮 / 强广告浮层
        if (sr.hasCloseableAd || sr.skipNode != null || sr.hasStrongAdOverlay) {
            if (now - lastAdActionAt < ACTION_THROTTLE_MS) return;
            if (sr.hasCloseableAd && tryClickAdCloseOrSkip(sr, "overlay")) {
                lastAdActionAt = now;
                return;
            }
            if (sr.skipNode != null && tryClickSkipOnly(sr, "overlay")) {
                lastAdActionAt = now;
                return;
            }
            if (sr.hasStrongAdOverlay && !sr.hasExplicitRewardFlow
                    && now - lastSuccessfulSwipeAt >= SWIPE_COOLDOWN_AFTER_SUCCESS_MS) {
                lastAdActionAt = now;
                Log.i(TAG, "strong ad overlay without close button -> swipe");
                performSwipe("strong-ad");
                shortActionInFlight = true;
                shortRetryCount = 0;
                handler.postDelayed(shortVerifyTask, SHORT_VERIFY_DELAY_MS + 200L);
            }
        }
        } finally {
            sr.release();
        }
    }

    private void runShortFirst() {
        swipePending = false;
        if (!enabled || !isForegroundDrama() || splashTracking || rewardActivityActive) return;
        if (SystemClock.uptimeMillis() - lastSuccessfulSwipeAt < SWIPE_COOLDOWN_AFTER_SUCCESS_MS) return;
        ScanResult sr = scanPrompts();
        try {
        if (sr.prompt != AdPromptMatcher.Prompt.SHORT || sr.hasExplicitRewardFlow) return;
        Log.i(TAG, "short ad prompt detected -> swipe now");
        shortActionInFlight = true;
        shortRetryCount = 0;
        performSwipe("short");
        handler.postDelayed(shortVerifyTask, SHORT_VERIFY_DELAY_MS);
        } finally {
            sr.release();
        }
    }

    private void runShortVerify() {
        if (!enabled || !shortActionInFlight) return;
        if (!isForegroundDrama()) {
            shortActionInFlight = false;
            return;
        }
        ScanResult sr = scanPrompts();
        try {
        if (sr.prompt == AdPromptMatcher.Prompt.NONE && !sr.hasStrongAdOverlay && !sr.hasCloseableAd) {
            shortActionInFlight = false;
            lastSuccessfulSwipeAt = SystemClock.uptimeMillis();
            Log.i(TAG, "short ad cleared, cooldown 3.5s");
            return;
        }
        if (sr.prompt == AdPromptMatcher.Prompt.COUNTDOWN && sr.countdownSeconds > 0) {
            shortActionInFlight = false;
            scheduleCountdownAction(sr.countdownSeconds, SystemClock.uptimeMillis());
            return;
        }
        if (sr.hasExplicitRewardFlow) {
            shortActionInFlight = false;
            lastSuccessfulSwipeAt = SystemClock.uptimeMillis() + 60000L - SWIPE_COOLDOWN_AFTER_SUCCESS_MS;
            Log.i(TAG, "reward flow detected in short verify, cool down 60s");
            return;
        }
        if (shortRetryCount < MAX_VERIFY_RETRIES) {
            shortRetryCount++;
            Log.i(TAG, "ad still visible, retry swipe #" + shortRetryCount);
            performSwipe("short-retry");
            handler.postDelayed(shortVerifyTask, SHORT_VERIFY_DELAY_MS + 300L);
        } else {
            shortActionInFlight = false;
            lastSuccessfulSwipeAt = SystemClock.uptimeMillis() + 60000L - SWIPE_COOLDOWN_AFTER_SUCCESS_MS;
            Log.i(TAG, "ad cannot be swiped after retries, cool down 60s");
        }
        } finally {
            sr.release();
        }
    }

    private final Runnable countdownActionTask = () -> executeOnWorker(this::runCountdownAction);

    private void scheduleCountdownAction(int seconds, long now) {
        handler.removeCallbacks(countdownActionTask);
        long candidateEnd = AdGuardPolicy.computeCountdownEndAt(now, seconds);
        if (countdownEndAtElapsed == 0L) {
            countdownEndAtElapsed = candidateEnd;
        } else {
            long expectedSec = Math.max(0L, (countdownEndAtElapsed - now) / 1000L);
            if (seconds < expectedSec || Math.abs(seconds - expectedSec) >= 2) {
                countdownEndAtElapsed = candidateEnd;
            }
        }
        long delay = AdGuardPolicy.countdownActionDelayMs(now, countdownEndAtElapsed);
        handler.postDelayed(countdownActionTask, delay);
    }

    private void runCountdownAction() {
        if (!enabled || splashTracking || rewardActivityActive || !isForegroundDrama()) return;
        // A previous worker can still be queued when contentScan cancels the countdown.
        // Treat that cancellation as authoritative instead of acting on a newer page.
        if (countdownEndAtElapsed <= 0L) return;
        ScanResult sr = scanPrompts();
        try {
        long now = SystemClock.uptimeMillis();
        if (sr.prompt == AdPromptMatcher.Prompt.COUNTDOWN && sr.countdownSeconds > 0) {
            if (countdownEndAtElapsed <= now) {
                countdownEndAtElapsed = AdGuardPolicy.computeCountdownEndAt(now, sr.countdownSeconds);
            }
            long delay = AdGuardPolicy.countdownActionDelayMs(now, countdownEndAtElapsed);
            handler.postDelayed(countdownActionTask, Math.min(delay, 1500L));
            return;
        }
        runCountdownFinishedNow(sr, now);
        } finally {
            sr.release();
        }
    }

    private void runCountdownFinishedNow(ScanResult sr, long now) {
        countdownEndAtElapsed = 0L;
        try {
        if (!AdGuardPolicy.hasCountdownActionTarget(sr.prompt, sr.hasCloseableAd,
                sr.hasStrongAdOverlay, sr.skipNode != null, sr.closeNode != null)) {
            // The countdown label vanished because the ad itself disappeared. The scan may already
            // be looking at the legitimate next page; an unconditional swipe there is harmful.
            return;
        }
        if (sr.hasCloseableAd && tryClickAdCloseOrSkip(sr, "countdown-end")) {
            lastAdActionAt = now;
            return;
        }
        if (sr.skipNode != null && tryClickSkipOnly(sr, "countdown-end")) {
            lastAdActionAt = now;
            return;
        }
        performSwipe("countdown-end");
        lastSuccessfulSwipeAt = now;
        lastAdActionAt = now;
        shortActionInFlight = true;
        shortRetryCount = 0;
        handler.postDelayed(shortVerifyTask, SHORT_VERIFY_DELAY_MS);
        } finally {
            sr.release();
        }
    }

    private void cancelCountdownTask() {
        countdownEndAtElapsed = 0L;
        handler.removeCallbacks(countdownActionTask);
    }

    // ════════════════════════ 外跳返回 ════════════════════════

    private final Runnable returnExternalTask = () -> executeOnWorker(() -> {
        returnPending = false;
        if (!enabled) return;
        String pkg = currentWindowPackage();
        if (pkg == null || isDramaPackage(pkg) || isSafeSystemOrOwnPackage(pkg)) return;
        if (!isLikelyAdRedirectTarget(pkg)) return;

        Log.i(TAG, "bounce back from external ad app: " + pkg);
        performGlobalAction(GLOBAL_ACTION_BACK);
        bounceBackCount.incrementAndGet();
        lastExternalReturnAt = SystemClock.uptimeMillis();
        handler.postDelayed(() -> {
            if (!enabled) return;
            String nowPkg = currentWindowPackage();
            if (nowPkg != null && !isDramaPackage(nowPkg) && !isSafeSystemOrOwnPackage(nowPkg)
                    && isLikelyAdRedirectTarget(nowPkg)) {
                performGlobalAction(GLOBAL_ACTION_BACK);
            }
        }, 500L);
    });

    // ════════════════════════ 节点扫描与工具方法 ════════════════════════

    private static final class ScanResult {
        AdPromptMatcher.Prompt prompt = AdPromptMatcher.Prompt.NONE;
        int countdownSeconds = 0;
        AccessibilityNodeInfo skipNode;
        AccessibilityNodeInfo closeNode;
        boolean hasAdBadge;
        boolean hasAdCta;
        boolean hasExplicitRewardFlow;
        boolean hasMainHomeTabs;
        boolean hasCloseableAd;
        boolean hasStrongAdOverlay;
        private boolean released;

        void release() {
            if (released) return;
            released = true;
            AccessibilityNodeInfo s = skipNode;
            AccessibilityNodeInfo c = closeNode;
            skipNode = null;
            closeNode = null;
            recycleQuietly(s);
            if (c != s) recycleQuietly(c);
        }
    }

    private ScanResult scanPrompts() {
        return scanPrompts(getRootInActiveWindow());
    }

    /** 扫描给定的红果根节点（所有权交给本方法），由纯 Java 内核完成零泄漏遍历与单遍文本识别。 */
    private ScanResult scanPrompts(AccessibilityNodeInfo root) {
        if (root == null) return new ScanResult();
        DisplayMetrics dm = getResources().getDisplayMetrics();
        PromptTreeScanner.Result r = PromptTreeScanner.scan(
                new AndroidNodeAdapter(root), dm.widthPixels, dm.heightPixels,
                SystemClock.uptimeMillis(), 35L, 900);
        ScanResult out = new ScanResult();
        out.prompt = r.prompt;
        out.countdownSeconds = r.countdownSeconds;
        out.skipNode = r.skipNode instanceof AndroidNodeAdapter
                ? ((AndroidNodeAdapter) r.skipNode).node : null;
        out.closeNode = r.closeNode instanceof AndroidNodeAdapter
                ? ((AndroidNodeAdapter) r.closeNode).node : null;
        out.hasAdBadge = r.hasAdBadge;
        out.hasAdCta = r.hasAdCta;
        out.hasExplicitRewardFlow = r.hasExplicitRewardFlow;
        out.hasMainHomeTabs = r.hasMainHomeTabs;
        out.hasCloseableAd = r.hasCloseableAd;
        out.hasStrongAdOverlay = r.hasStrongAdOverlay;
        return out;
    }

    /** Wraps AccessibilityNodeInfo for PromptTreeScanner; recycles underlying Binder node on recycle(). */
    private static final class AndroidNodeAdapter implements PromptTreeScanner.Node {
        private static final ThreadLocal<Rect> SHARED_RECT = new ThreadLocal<Rect>() {
            @Override protected Rect initialValue() { return new Rect(); }
        };
        final AccessibilityNodeInfo node;
        AndroidNodeAdapter(AccessibilityNodeInfo n) { this.node = n; }
        @Override public boolean isVisibleToUser() { return node.isVisibleToUser(); }
        @Override public CharSequence getText() { return node.getText(); }
        @Override public CharSequence getContentDescription() { return node.getContentDescription(); }
        @Override public void getBoundsInScreen(int[] out) {
            Rect r = SHARED_RECT.get();
            r.setEmpty();
            node.getBoundsInScreen(r);
            out[0] = r.top; out[1] = r.left; out[2] = r.right; out[3] = r.bottom;
        }
        @Override public int getChildCount() { return node.getChildCount(); }
        @Override public PromptTreeScanner.Node getChild(int index) {
            AccessibilityNodeInfo c = node.getChild(index);
            return c != null ? new AndroidNodeAdapter(c) : null;
        }
        @Override public void recycle() {
            recycleQuietly(node);
        }
    }
    private boolean tryClickAdCloseOrSkip(ScanResult sr, String reason) {
        AccessibilityNodeInfo node = sr.closeNode != null ? sr.closeNode : sr.skipNode;
        if (node == null) {
            sr.release();
            return false;
        }
        if (!sr.hasCloseableAd && node == sr.closeNode) {
            sr.release();
            return false;
        }
        try {
            boolean ok = performNodeClick(node);
            if (ok) {
                closeAdCount.incrementAndGet();
                lastSuccessfulSwipeAt = SystemClock.uptimeMillis();
                Log.i(TAG, "auto clicked ad close/skip (" + reason + ")");
            }
            return ok;
        } finally {
            sr.release();
        }
    }

    private static String str(CharSequence cs) {
        return cs != null ? cs.toString() : "";
    }

    private static AdPromptMatcher.MatchResult matchAny(CharSequence t, CharSequence d) {
        AdPromptMatcher.MatchResult m1 = AdPromptMatcher.matchDetail(t);
        if (m1.prompt != AdPromptMatcher.Prompt.NONE) return m1;
        return AdPromptMatcher.matchDetail(d);
    }

    private boolean performNodeClick(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        boolean ownsCur = false;
        for (int depth = 0; depth < 4 && cur != null; depth++) {
            if (cur.isClickable() && cur.isEnabled()) {
                boolean ok = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (ownsCur) recycleQuietly(cur);
                return ok;
            }
            AccessibilityNodeInfo parent = null;
            try {
                parent = cur.getParent();
            } catch (Throwable t) {
                break;
            }
            if (ownsCur) recycleQuietly(cur);
            cur = parent;
            ownsCur = true;
        }
        if (ownsCur) recycleQuietly(cur);
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.width() > 0 && r.height() > 0) {
            return performTap(r.centerX(), r.centerY());
        }
        return false;
    }

    private boolean performTap(int x, int y) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, 60L))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    private boolean isRecentOverlayEventWithin(long now, long windowMs) {
        return lastNonInterruptingEventAt != 0L && now - lastNonInterruptingEventAt <= windowMs;
    }

    /**
     * 非红果窗口切换事件到达、且 getRootInActiveWindow() 为 null 时的前台包名解析。
     */
    private String resolveForegroundPackageForSwitch(String eventPkg, long now) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String activePkg = readNodePackage(root);
        recycleQuietly(root);
        if (activePkg != null && !activePkg.isEmpty()) {
            return activePkg;
        }

        if (AdGuardPolicy.isNonInterruptingSystemPackage(eventPkg)
                || AdGuardPolicy.isInputMethodPackage(eventPkg)) {
            // 系统浮层自身的事件：绝不改判为离开红果
            return isDramaPackage(lastForegroundPkg) ? lastForegroundPkg : eventPkg;
        }

        // 非系统包事件（如桌面 Lawnchair）：确认当前活跃/焦点窗口是否已回到红果
        WindowRecovery recovered = recoverDramaRootFromWindows();
        if (recovered != null) {
            recycleQuietly(recovered.root);
            if (now - lastDramaForegroundAt < 3000L) {
                Log.i(TAG, "ignore stale " + eventPkg + " event, active window already back to drama");
                return recovered.pkg;
            }
        }

        // 当前活跃窗口确认不是红果，信任事件包名（桌面/浏览器等第三方 -> 触发取消）
        return eventPkg;
    }

    private static final class WindowRecovery {
        final AccessibilityNodeInfo root;
        final String pkg;
        final String cls;

        WindowRecovery(AccessibilityNodeInfo root, String pkg, String cls) {
            this.root = root;
            this.pkg = pkg;
            this.cls = cls;
        }
    }

    /**
     * 在 getRootInActiveWindow() 返回 null 时，从 getWindows() 尝试恢复红果根节点。
     * 性能硬约束（防止主线程 Binder IPC 阻塞）：
     * - 只用本地 Parcel 字段（getType/isActive/isFocused/getLayer）筛出唯一候选窗口；
     * - 整个方法最多调用 1 次 AccessibilityWindowInfo.getRoot()，绝不遍历所有窗口逐个 getRoot()。
     */
    private WindowRecovery recoverDramaRootFromWindows() {
        List<AccessibilityWindowInfo> windows;
        try {
            windows = getWindows();
        } catch (Throwable t) {
            return null;
        }
        if (windows == null || windows.isEmpty()) return null;

        AccessibilityWindowInfo candidate = null;
        int bestLayer = Integer.MIN_VALUE;
        for (AccessibilityWindowInfo win : windows) {
            if (win == null || win.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            if (win.isActive()) {
                candidate = win;
                break;
            }
            if (win.isFocused() && win.getLayer() > bestLayer) {
                bestLayer = win.getLayer();
                candidate = win;
            }
        }
        if (candidate == null) return null;

        AccessibilityNodeInfo root = null;
        try {
            root = candidate.getRoot();
            String pkg = readNodePackage(root);
            if (!isDramaPackage(pkg)) {
                recycleQuietly(root);
                return null;
            }
            return new WindowRecovery(root, pkg, readNodeClass(root));
        } catch (Throwable t) {
            recycleQuietly(root);
            return null;
        }
    }

    private static String readNodePackage(AccessibilityNodeInfo root) {
        if (root == null) return null;
        try {
            CharSequence cs = root.getPackageName();
            return cs != null ? cs.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String readNodeClass(AccessibilityNodeInfo root) {
        if (root == null) return null;
        try {
            CharSequence cs = root.getClassName();
            return cs != null ? cs.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void recycleQuietly(AccessibilityNodeInfo node) {
        if (node == null) return;
        try {
            node.recycle();
        } catch (Throwable ignored) {
        }
    }

    /** 点跳过 / 按 BACK 前的最后一刻复核：活跃根节点必须属于红果。 */
    private boolean isStillOnDramaWindow() {
        return isForegroundDramaIgnoringOverlay();
    }

    private boolean isForegroundDramaIgnoringOverlay() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String pkg = readNodePackage(root);
        recycleQuietly(root);
        return isDramaPackage(pkg);
    }

    private boolean isForegroundDrama() {
        // 只读一次活跃窗口根节点包名（1 次 IPC）：系统授权框弹出时 getRootInActiveWindow
        // 返回的就是弹窗自身的根节点（包名为 permissioncontroller/systemui），天然不会误判为红果。
        return isForegroundDramaIgnoringOverlay();
    }

    private String currentWindowPackage() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        try {
            CharSequence cs = root.getPackageName();
            return cs != null ? cs.toString() : null;
        } finally {
            try {
                root.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    private String currentWindowClassName() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        try {
            CharSequence cs = root.getClassName();
            return cs != null ? cs.toString() : null;
        } finally {
            try {
                root.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean performSwipe(String source) {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        float x = metrics.widthPixels / 2f;
        Path path = new Path();
        path.moveTo(x, metrics.heightPixels * 0.74f);
        path.lineTo(x, metrics.heightPixels * 0.26f);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, 180L))
                .build();
        return dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription description) {
                skipCount.incrementAndGet();
                Log.i(TAG, "swipe completed (" + source + "), total=" + skipCount.get());
            }

            @Override
            public void onCancelled(GestureDescription description) {
                Log.w(TAG, "swipe cancelled (" + source + ")");
            }
        }, handler);
    }

    private static boolean isDramaPackage(String pkg) {
        return AdGuardPolicy.isDramaPackageName(pkg);
    }

    private boolean isSafeSystemOrOwnPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        // 浏览器/应用商店/快应用即使包名以 com.android. 开头（如 com.android.browser / com.android.vending），
        // 也属于广告外跳目标，不能当安全系统界面放行。
        if (isLikelyAdRedirectTarget(pkg)) return false;
        return pkg.equals("android") || pkg.startsWith("com.android.")
                || pkg.equals("com.google.android.permissioncontroller")
                || pkg.startsWith("com.miui.") || pkg.startsWith("com.vivo.") || pkg.startsWith("com.coloros.")
                || pkg.startsWith("com.bbk.") || pkg.startsWith("com.huawei.")
                || pkg.equals(getPackageName())
                || pkg.contains("launcher")
                || pkg.startsWith("com.nemu") || pkg.startsWith("com.mumu")
                || pkg.equals("com.dragon.read") || pkg.equals("com.xs.fm");
    }

    private static boolean isLikelyAdRedirectTarget(String pkg) {
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("browser") || p.contains("chrome") || p.contains("ucbrowser")
                || p.contains("quark") || p.contains("sogou")
                || p.contains("market") || p.endsWith(".store") || p.contains("appstore")
                || p.contains("appgallery") || p.contains("ppassistant")
                || p.equals("com.baidu.searchbox") || p.equals("com.android.vending")
                || p.contains("quickapp") || p.contains("hapjs") || p.endsWith(".hap");
    }
}
