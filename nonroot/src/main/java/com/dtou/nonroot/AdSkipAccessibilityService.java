package com.dtou.nonroot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;

/** Optional no-root helper for Red Fruit's full-screen short-drama ad pages. */
public final class AdSkipAccessibilityService extends AccessibilityService {

    private static final String TARGET_PACKAGE = "com.phoenix.read";
    private static final long COUNTDOWN_FIRST_DELAY_MS = 4500L;
    private static final long COUNTDOWN_SECOND_DELAY_MS = 5500L;
    private static final long SHORT_COOLDOWN_MS = 8000L;
    private static final long PROMPT_GONE_RESET_MS = 1500L;

    private static volatile boolean enabled;
    private static final AtomicInteger skipCount = new AtomicInteger();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long countdownStartedAt;
    private long lastCountdownSeenAt;
    private long lastShortSwipeAt;
    private boolean shortSwipePending;

    private final Runnable resetCountdownTask = () -> {
        if (SystemClock.uptimeMillis() - lastCountdownSeenAt >= PROMPT_GONE_RESET_MS) {
            resetCountdown();
        }
    };

    private final Runnable secondCountdownSwipe = () -> {
        if (enabled && scanPrompts() == AdPromptMatcher.Prompt.COUNTDOWN) performSwipe();
        handler.postDelayed(resetCountdownTask, PROMPT_GONE_RESET_MS);
    };

    private final Runnable firstCountdownSwipe = () -> {
        if (!enabled || scanPrompts() != AdPromptMatcher.Prompt.COUNTDOWN) return;
        if (performSwipe()) {
            handler.postDelayed(secondCountdownSwipe, COUNTDOWN_SECOND_DELAY_MS);
        } else {
            resetCountdown();
        }
    };

    private final Runnable shortSwipeTask = () -> {
        shortSwipePending = false;
        if (!enabled || scanPrompts() != AdPromptMatcher.Prompt.SHORT) return;
        performSwipe();
    };

    public static boolean isEnabled() {
        return enabled;
    }

    public static int getSkipCount() {
        return skipCount.get();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        enabled = true;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!enabled || event == null) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null || !TARGET_PACKAGE.contentEquals(pkg)) return;

        AdPromptMatcher.Prompt prompt = scanPrompts();
        long now = SystemClock.uptimeMillis();
        if (prompt == AdPromptMatcher.Prompt.COUNTDOWN) {
            if (countdownStartedAt == 0L) {
                countdownStartedAt = now;
                handler.postDelayed(firstCountdownSwipe, COUNTDOWN_FIRST_DELAY_MS);
            }
            lastCountdownSeenAt = now;
            handler.removeCallbacks(resetCountdownTask);
            handler.postDelayed(resetCountdownTask,
                    Math.max(PROMPT_GONE_RESET_MS, COUNTDOWN_FIRST_DELAY_MS + 500L));
            return;
        }

        if (countdownStartedAt != 0L) resetCountdown();
        if (prompt == AdPromptMatcher.Prompt.SHORT && !shortSwipePending
                && now - lastShortSwipeAt >= SHORT_COOLDOWN_MS) {
            shortSwipePending = true;
            lastShortSwipeAt = now;
            handler.postDelayed(shortSwipeTask, 120L);
        }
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
        super.onDestroy();
    }

    private void disableInternal() {
        enabled = false;
        handler.removeCallbacksAndMessages(null);
        shortSwipePending = false;
        resetCountdown();
    }

    private void resetCountdown() {
        handler.removeCallbacks(firstCountdownSwipe);
        handler.removeCallbacks(secondCountdownSwipe);
        handler.removeCallbacks(resetCountdownTask);
        countdownStartedAt = 0L;
        lastCountdownSeenAt = 0L;
    }

    private AdPromptMatcher.Prompt scanPrompts() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return AdPromptMatcher.Prompt.NONE;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        boolean shortFound = false;
        while (!queue.isEmpty() && visited++ < 2000) {
            AccessibilityNodeInfo node = queue.removeFirst();
            if (node.isVisibleToUser()) {
                AdPromptMatcher.Prompt text = AdPromptMatcher.match(node.getText());
                AdPromptMatcher.Prompt description =
                        AdPromptMatcher.match(node.getContentDescription());
                if (text == AdPromptMatcher.Prompt.COUNTDOWN
                        || description == AdPromptMatcher.Prompt.COUNTDOWN) {
                    return AdPromptMatcher.Prompt.COUNTDOWN;
                }
                if (text == AdPromptMatcher.Prompt.SHORT
                        || description == AdPromptMatcher.Prompt.SHORT) {
                    shortFound = true;
                }
            }
            int children = node.getChildCount();
            for (int i = 0; i < children; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) queue.addLast(child);
            }
        }
        return shortFound ? AdPromptMatcher.Prompt.SHORT : AdPromptMatcher.Prompt.NONE;
    }

    private boolean performSwipe() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        float x = metrics.widthPixels / 2f;
        Path path = new Path();
        path.moveTo(x, metrics.heightPixels * 0.70f);
        path.lineTo(x, metrics.heightPixels * 0.30f);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, 200L))
                .build();
        return dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription description) {
                skipCount.incrementAndGet();
            }
        }, handler);
    }
}
