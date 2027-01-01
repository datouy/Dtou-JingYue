package com.dtou.nonroot;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AdGuardPolicyTest {

    @Test
    public void splashWindows_areRecognized() {
        assertTrue(AdGuardPolicy.isSplashClassName("com.dragon.read.ad.openingscreenad.OpeningScreenADActivity"));
        assertTrue(AdGuardPolicy.isSplashClassName("com.dragon.read.pages.splash.SplashActivity"));
        assertTrue(AdGuardPolicy.isSplashClassName("com.phoenix.read.pages.splash.SplashActivity"));
        assertFalse(AdGuardPolicy.isSplashClassName("android.widget.FrameLayout"));
        assertFalse(AdGuardPolicy.isSplashClassName("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"));
        assertFalse(AdGuardPolicy.isSplashClassName("com.dragon.read.component.biz.impl.gamecenter.shortcut.GameCenterSplashActivity"));
    }

    @Test
    public void adContainers_areBlocked_whileUserRewardActivities_arePreserved() {
        assertTrue(AdGuardPolicy.isBlockedAdContainerClassName("com.dragon.read.ad.exciting.video.AdBrowserActivity"));
        assertTrue(AdGuardPolicy.isBlockedAdContainerClassName("com.dragon.read.ad.dark.ui.AdLandingActivity"));
        assertTrue(AdGuardPolicy.isBlockedAdContainerClassName("com.dragon.read.ad.dark.ui.NewAdLandingActivity"));
        assertTrue(AdGuardPolicy.isBlockedAdContainerClassName("com.dragon.read.pages.splash.ad.NormalAdLandingActivity"));
        assertTrue(AdGuardPolicy.isBlockedAdContainerClassName("com.bytedance.tomato.lynxwebsdk.view.AdLynxActivity"));
        assertTrue(AdGuardPolicy.isBlockedAdContainerClassName("com.ss.android.downloadlib.activity.AppInfoDialogActivity"));

        // 用户主动激励视频：绝不按容器页杀掉
        assertTrue(AdGuardPolicy.isUserRewardActivity("com.ss.android.excitingvideo.ExcitingVideoActivity"));
        assertTrue(AdGuardPolicy.isUserRewardActivity("com.bytedance.sdk.openadsdk.core.reward.RewardVideoActivity"));
        assertFalse(AdGuardPolicy.isBlockedAdContainerClassName("com.ss.android.excitingvideo.ExcitingVideoActivity"));
        assertFalse(AdGuardPolicy.isBlockedAdContainerClassName("com.bytedance.sdk.openadsdk.core.reward.RewardVideoActivity"));

        // 正片和主页不能算广告容器
        assertFalse(AdGuardPolicy.isBlockedAdContainerClassName("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"));
        assertFalse(AdGuardPolicy.isBlockedAdContainerClassName("com.dragon.read.pages.main.MainFragmentActivity"));
        assertTrue(AdGuardPolicy.isKnownNonAdPageClassName("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"));
        assertTrue(AdGuardPolicy.isKnownNonAdPageClassName("com.dragon.read.pages.main.MainFragmentActivity"));
    }

    @Test
    public void splashTimeout_is1_2Seconds() {
        assertTrue(AdGuardPolicy.nextSplashCheckDelayMs(0L) > 0L);
        assertTrue(AdGuardPolicy.nextSplashCheckDelayMs(1150L) <= 50L);
        assertTrue(AdGuardPolicy.nextSplashCheckDelayMs(1199L) <= 50L);
        assertTrue(AdGuardPolicy.nextSplashCheckDelayMs(1200L) == 0L);
        assertTrue(AdGuardPolicy.nextSplashCheckDelayMs(1300L) == 0L);
    }

    @Test
    public void dramaPackageAndNonInterruptingSystemPackages_areClassifiedCorrectly() {
        assertTrue(AdGuardPolicy.isDramaPackageName("com.phoenix.read"));
        assertTrue(AdGuardPolicy.isDramaPackageName("com.kylin.read"));
        assertFalse(AdGuardPolicy.isDramaPackageName("com.dragon.read"));
        assertFalse(AdGuardPolicy.isDramaPackageName(null));

        assertTrue(AdGuardPolicy.isNonInterruptingSystemPackage("android"));
        assertTrue(AdGuardPolicy.isNonInterruptingSystemPackage("com.android.systemui"));
        assertTrue(AdGuardPolicy.isNonInterruptingSystemPackage("com.android.permissioncontroller"));
        assertTrue(AdGuardPolicy.isNonInterruptingSystemPackage("com.google.android.permissioncontroller"));
        assertTrue(AdGuardPolicy.isNonInterruptingSystemPackage("com.android.packageinstaller"));

        // 桌面 / 浏览器 / 商店 / 其他第三方绝不能算作「非打断系统浮层」
        assertFalse(AdGuardPolicy.isNonInterruptingSystemPackage("app.lawnchair"));
        assertFalse(AdGuardPolicy.isNonInterruptingSystemPackage("com.android.browser"));
        assertFalse(AdGuardPolicy.isNonInterruptingSystemPackage("com.android.vending"));
        assertFalse(AdGuardPolicy.isNonInterruptingSystemPackage("com.tencent.mm"));

        assertTrue(AdGuardPolicy.isInputMethodPackage("com.sohu.inputmethod.sogou"));
        assertTrue(AdGuardPolicy.isInputMethodPackage("com.google.android.inputmethod.latin"));
        assertFalse(AdGuardPolicy.isInputMethodPackage("com.phoenix.read"));
    }

    @Test
    public void splashForeground_classifiesNullOverlayAndLeaveSeparately() {
        assertEquals(AdGuardPolicy.SplashForegroundState.ROOT_NOT_READY,
                AdGuardPolicy.classifySplashForeground(null));
        assertEquals(AdGuardPolicy.SplashForegroundState.ROOT_NOT_READY,
                AdGuardPolicy.classifySplashForeground(""));
        assertEquals(AdGuardPolicy.SplashForegroundState.DRAMA_READY,
                AdGuardPolicy.classifySplashForeground("com.phoenix.read"));
        assertEquals(AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE,
                AdGuardPolicy.classifySplashForeground("com.android.systemui"));
        assertEquals(AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE,
                AdGuardPolicy.classifySplashForeground("com.android.permissioncontroller"));
        assertEquals(AdGuardPolicy.SplashForegroundState.LEFT_DRAMA,
                AdGuardPolicy.classifySplashForeground("app.lawnchair"));
        assertEquals(AdGuardPolicy.SplashForegroundState.LEFT_DRAMA,
                AdGuardPolicy.classifySplashForeground("com.android.chrome"));
    }

    @Test
    public void decideSplashTick_onlyRunsChecksWhenDramaReady_andNeverBacksOnNullOrOverlay() {
        // null 根节点：7s 内持续等待，不按 BACK；超过 7s 才放弃本轮（同样不按 BACK）
        assertEquals(AdGuardPolicy.SplashTickDecision.PAUSE_KEEP_WAITING,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.ROOT_NOT_READY, 3000L, 0L, 0L));
        assertEquals(AdGuardPolicy.SplashTickDecision.PAUSE_KEEP_WAITING,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.ROOT_NOT_READY, 6999L, 0L, 0L));
        assertEquals(AdGuardPolicy.SplashTickDecision.CANCEL_WAIT_TIMEOUT,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.ROOT_NOT_READY, 7000L, 0L, 0L));

        // 系统浮层遮挡：即使超过 7s 也不按根节点超时取消，继续暂停等弹窗自己消失
        assertEquals(AdGuardPolicy.SplashTickDecision.PAUSE_KEEP_WAITING,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE, 8000L, 0L, 8000L));
        assertEquals(AdGuardPolicy.SplashTickDecision.PAUSE_KEEP_WAITING,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE, 100000L, 0L, 12000L));
        // 极端兜底超时同样只是 CANCEL_WAIT_TIMEOUT，绝不是 RUN_DRAMA_CHECKS（绝不 BACK）
        assertEquals(AdGuardPolicy.SplashTickDecision.CANCEL_WAIT_TIMEOUT,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.SYSTEM_OVERLAY_PAUSE, 16000L, 0L, 15000L));

        // 明确切到桌面 / 浏览器：立即取消
        assertEquals(AdGuardPolicy.SplashTickDecision.CANCEL_LEFT_DRAMA,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.LEFT_DRAMA, 500L, 0L, 0L));

        // 只有 DRAMA_READY 返回 RUN_DRAMA_CHECKS
        assertEquals(AdGuardPolicy.SplashTickDecision.RUN_DRAMA_CHECKS,
                AdGuardPolicy.decideSplashTick(AdGuardPolicy.SplashForegroundState.DRAMA_READY, 500L, 0L, 0L));
    }

    @Test
    public void splashClock_freezesDuringSystemOverlayPause() {
        // 窗口在 t=3000ms 才可读，1.2s 计时从 3000ms 起算，4200ms 才满
        assertEquals(1200L, AdGuardPolicy.computeSplashElapsedMs(4200L, 3000L, 0L, 0L));
        assertFalse(AdGuardPolicy.computeSplashElapsedMs(4199L, 3000L, 0L, 0L) >= 1200L);

        // t=3500ms 弹出系统授权框，遮挡到 t=9000ms 才关闭：关闭瞬间有效可读时长仍只有 500ms
        long nowAfterOverlay = 9000L;
        long pausedTotal = 9000L - 3500L;
        assertEquals(500L, AdGuardPolicy.computeSplashElapsedMs(nowAfterOverlay, 3000L, pausedTotal, 0L));
        // 弹窗刚关掉后仍 KEEP_OBSERVING，绝不立刻 BACK
        assertEquals(AdGuardPolicy.SplashContentAction.KEEP_OBSERVING,
                AdGuardPolicy.decideSplashContent(nowAfterOverlay, 3000L, pausedTotal, 0L,
                        0L, 0, false, false, false, false, false));
        // 弹窗还在时（pauseStartedAt=3500，now=8000）累计时长也保持 500ms
        assertEquals(500L, AdGuardPolicy.computeSplashElapsedMs(8000L, 3000L, 0L, 3500L));
    }

    @Test
    public void decideSplashContent_backRequiresFull1_2sAfterContentReady() {
        // 窗口在 3.6s 才读到内容：在 3.6 + 1.199s 之前绝不 BACK
        long readyAt = 3600L;
        for (long now = readyAt; now < readyAt + 1200L; now += 50L) {
            assertEquals(AdGuardPolicy.SplashContentAction.KEEP_OBSERVING,
                    AdGuardPolicy.decideSplashContent(now, readyAt, 0L, 0L,
                            0L, 0, false, false, false, false, false));
        }
        // 满 1.2s 且仍无跳过：第一次 BACK
        assertEquals(AdGuardPolicy.SplashContentAction.BACK,
                AdGuardPolicy.decideSplashContent(readyAt + 1200L, readyAt, 0L, 0L,
                        0L, 0, false, false, false, false, false));
    }

    @Test
    public void decideSplashContent_homeTabsAndRewardAlwaysPreventBack() {
        long wayPastTimeout = 999999L;
        // 主页底部 Tab 出现：无论过了多久、是否有跳过按钮，绝不 BACK
        assertEquals(AdGuardPolicy.SplashContentAction.CANCEL_MAIN_PAGE,
                AdGuardPolicy.decideSplashContent(wayPastTimeout, 0L, 0L, 0L,
                        0L, 0, false, false, false, true, false));
        assertEquals(AdGuardPolicy.SplashContentAction.CANCEL_MAIN_PAGE,
                AdGuardPolicy.decideSplashContent(wayPastTimeout, 0L, 0L, 0L,
                        0L, 1, false, false, false, true, true));
        // 激励保护 / 明确激励解锁文案：绝不 BACK
        assertEquals(AdGuardPolicy.SplashContentAction.CANCEL_PROTECTED,
                AdGuardPolicy.decideSplashContent(wayPastTimeout, 0L, 0L, 0L,
                        0L, 0, false, true, false, false, false));
        assertEquals(AdGuardPolicy.SplashContentAction.CANCEL_PROTECTED,
                AdGuardPolicy.decideSplashContent(wayPastTimeout, 0L, 0L, 0L,
                        0L, 0, false, false, true, false, false));
    }

    @Test
    public void decideSplashContent_skipClickGraceAndMaxBacksAreRespected() {
        long now = 10000L;
        // 有跳过按钮且可点：优先点跳过（哪怕还没到 1.2s）
        assertEquals(AdGuardPolicy.SplashContentAction.CLICK_SKIP,
                AdGuardPolicy.decideSplashContent(200L, 0L, 0L, 0L,
                        0L, 0, false, false, false, false, true));

        // 刚点过跳过 100ms：处于 600ms 宽限中，既不重复点也不 BACK（即便 elapsed 已满 1.2s）
        assertEquals(AdGuardPolicy.SplashContentAction.KEEP_OBSERVING,
                AdGuardPolicy.decideSplashContent(now, now - 2000L, 0L, 0L,
                        now - 100L, 0, true, false, false, false, true));

        // 点跳过后宽限已过且已到 1.2s：允许 BACK（专治跳过点不动）
        assertEquals(AdGuardPolicy.SplashContentAction.BACK,
                AdGuardPolicy.decideSplashContent(now, now - 2000L, 0L, 0L,
                        now - 700L, 0, true, false, false, false, true));

        // 已达 2 次 BACK 仍卡住：只返回 FINISH_MAX_BACKS 进入冷却，绝不返回 BACK
        assertEquals(AdGuardPolicy.SplashContentAction.FINISH_MAX_BACKS,
                AdGuardPolicy.decideSplashContent(now, 0L, 0L, 0L,
                        0L, 2, false, false, false, false, false));
        assertEquals(AdGuardPolicy.SplashContentAction.FINISH_MAX_BACKS,
                AdGuardPolicy.decideSplashContent(now, 0L, 0L, 0L,
                        0L, 5, false, false, false, false, false));
    }

    @Test
    public void windowStateMainFragmentActivity_neverCancelsSplashAlone_butShortSeriesDoes() {
        // 实测：OpeningScreenADActivity 打开 1ms 后就发 MainFragmentActivity 事件（SplashActivity 别名/底层主页）
        assertFalse(AdGuardPolicy.shouldCancelSplashOnWindowStateClass("com.dragon.read.pages.main.MainFragmentActivity"));
        assertFalse(AdGuardPolicy.shouldCancelSplashOnWindowStateClass("com.phoenix.read.pages.main.MainFragmentActivity"));
        // 正片页是独立 Activity，可作为非开屏页面信号
        assertTrue(AdGuardPolicy.shouldCancelSplashOnWindowStateClass("com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"));
        // 通用容器 / 开屏 / 广告容器不取消
        assertFalse(AdGuardPolicy.shouldCancelSplashOnWindowStateClass("android.widget.FrameLayout"));
        assertFalse(AdGuardPolicy.shouldCancelSplashOnWindowStateClass("android.widget.TextView"));
        assertTrue(AdGuardPolicy.shouldCancelSplashOnWindowStateClass("com.dragon.read.component.biz.impl.HongguoSearchActivity"));
        assertFalse(AdGuardPolicy.shouldCancelSplashOnWindowStateClass("com.dragon.read.ad.openingscreenad.OpeningScreenADActivity"));
    }

    @Test
    public void mergeDramaWindowClassName_preservesSpecificClassOverGenericContainer() {
        assertEquals("com.dragon.read.pages.main.MainFragmentActivity",
                AdGuardPolicy.mergeDramaWindowClassName("com.dragon.read.pages.main.MainFragmentActivity", "android.widget.FrameLayout"));
        assertEquals("com.dragon.read.ad.openingscreenad.OpeningScreenADActivity",
                AdGuardPolicy.mergeDramaWindowClassName("android.widget.FrameLayout", "com.dragon.read.ad.openingscreenad.OpeningScreenADActivity"));
        assertEquals("android.widget.FrameLayout",
                AdGuardPolicy.mergeDramaWindowClassName("", "android.widget.FrameLayout"));
    }

    @Test
    public void splashBackWindow_restrictsGenericContainerFallbackInsideApp_butAllowsExplicitSplash() {
        // 从桌面刚进入红果（如第 2 秒）：FrameLayout 兜底可以 BACK
        assertTrue(AdGuardPolicy.isSplashBackAllowed(2000L, 0L, false));
        assertTrue(AdGuardPolicy.isSplashBackAllowed(12000L, 0L, false));
        // 已进入 App 内部浏览超过 12s（如进入 HongguoSearchActivity 后弹键盘触发 FrameLayout）：绝不 BACK
        assertFalse(AdGuardPolicy.isSplashBackAllowed(12001L, 0L, false));
        assertFalse(AdGuardPolicy.isSplashBackAllowed(600000L, 0L, false));
        // 明确开屏类名（OpeningScreenADActivity / SplashActivity 窗口状态变化）：不受 12s 启动窗口限制
        assertTrue(AdGuardPolicy.isSplashBackAllowed(600000L, 0L, true));

        // 非启动窗口期（如搜索页内）：即使 elapsed 早已超过 1.2s、无主页 Tab、无跳过按钮，也绝不返回 BACK
        for (long t = 10000L; t < 60000L; t += 500L) {
            assertEquals(AdGuardPolicy.SplashContentAction.KEEP_OBSERVING,
                    AdGuardPolicy.decideSplashContent(t, 0L, 0L, 0L,
                            0L, 0, false, false, false, false, false, false));
        }
    }

    @Test
    public void countdownCompletionDoesNotSwipeAnAlreadyRestoredNormalPage() {
        assertFalse(AdGuardPolicy.hasCountdownActionTarget(
                AdPromptMatcher.Prompt.NONE, false, false, false, false));
        assertTrue(AdGuardPolicy.hasCountdownActionTarget(
                AdPromptMatcher.Prompt.COUNTDOWN, false, false, false, false));
        assertTrue(AdGuardPolicy.hasCountdownActionTarget(
                AdPromptMatcher.Prompt.NONE, false, true, false, false));
        assertTrue(AdGuardPolicy.hasCountdownActionTarget(
                AdPromptMatcher.Prompt.NONE, true, false, false, false));
    }
}
