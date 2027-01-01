package com.dtou.hook.hooks;

import android.app.Activity;
import android.view.View;

import com.dtou.hook.AdPositions;
import com.dtou.hook.ClassResolver;
import com.dtou.hook.Flags;
import com.dtou.hook.HookManager;
import com.dtou.hook.ModuleLog;
import com.dtou.hook.Settings;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 番茄畅听（com.xs.fm）专属规则。
 *
 * 畅听与番茄小说不是同一版 dragon 基线：NsAdImpl / NsVipImpl 在畅听里不存在，
 * 广告位总闸是 {@code com.dragon.read.base.ad.AdConfigManager.checkAdAvailable(String,String)}。
 *
 * 本类覆盖：
 *  - 广告位总闸（只拦已登记的被动广告位，内容流开关如 audio_patch_pre_ad 刻意不拦）；
 *  - Lynx 广告场景闸门 AdLynxHelper.checkIfRitAvailable；
 *  - 看广告免时长弹窗 FreeAdConversionDialog / 解锁时长弹窗 / 歌页贴片广告容器；
 *  - 听书语音广告让路（AudioAdManager.interceptStartPlay 恒 false）；
 *  - 广告 Activity 启动即 finish；
 *  - 剩余畅听时长 / 全天畅听特权字段放行（对应「看视频免 N 分钟」机制）。
 */
public final class XsFmHooks {

    private static final String AD_CONFIG_MANAGER = "com.dragon.read.base.ad.AdConfigManager";
    private static final String AD_LYNX_HELPER = "com.dragon.read.lynx.AdLynxHelper";
    private static final String FREE_AD_DIALOG = "com.dragon.read.ad.freead.FreeAdConversionDialog";
    private static final String UNLOCK_TIME_DIALOG_MANAGER =
            "com.dragon.read.admodule.adfm.unlocktime.AdUnlockTimeDialogManager";
    private static final String MUSIC_PATCH_CONTAINER =
            "com.dragon.read.music.player.widget.MusicPatchAdContainer";
    private static final String LISTEN_INFO = "com.xs.fm.rpc.model.ListenTimeAdFreeInfo";

    /** 24 小时的毫秒数：剩余畅听时长的伪装值（避免 MAX_VALUE 在倒计时格式化时溢出）。 */
    private static final long FAKE_LEFT_LISTEN_MS = 24L * 60L * 60L * 1000L;

    private static final String[] AD_VIEW_CLASSES = {
            "com.dragon.read.music.player.block.common.adunlock.MusicAdUnlockTimeView",
            "com.dragon.read.admodule.adfm.unlocktime.AdUnlockTimeFloatingView",
            "com.dragon.read.admodule.adfm.unlocktime.entranceview.h",
            "com.dragon.read.admodule.adfm.unlocktime.wholeday.u0",
            "com.dragon.read.admodule.adfm.unlocktime.wholeday.kmp.v2.g0",
    };

    /** 广告 Activity 前缀：启动后立即 finish。刻意不含激励视频正常入口与金币 / 任务页。 */
    private static final String[] BLOCKED_ACTIVITY_PREFIXES = {
            "com.dragon.read.ad.dark.ui.",
            "com.dragon.read.ad.immersive.",
            "com.dragon.read.ad.feedbanner.",
            "com.dragon.read.ad.freead.",
            "com.dragon.read.ad.openingscreenad.",
            "com.dragon.read.ad.exciting.video.AdBrowserActivity",
            "com.dragon.read.ad.exciting.video.ExcitingDarkAdActivity",
            "com.dragon.read.ad.exciting.video.ExcitingSubmitDialogActivity",
            "com.dragon.read.admodule.adfm.landing.activity.",
            "com.dragon.read.admodule.adfm.unlocktime.",
            "com.dragon.read.admodule.adfm.inspire.",
            "com.dragon.read.pages.splash.ad.",
            "com.dragon.read.pages.freeadvertising",
            "com.dragon.read.reader.speech.ad.",
            "com.ss.android.excitingvideo.",
    };

    private final HookManager hooks;
    private final ClassResolver resolver;
    private final ModuleLog log;
    private final Settings settings;
    private final Flags flags;
    private final String hostPackage;

    private final boolean tracePositions;
    private final Map<String, Integer> positionLogCounts = new ConcurrentHashMap<>();
    private final Set<String> seenPositions = ConcurrentHashMap.newKeySet();
    private final Set<String> reportedClasses = ConcurrentHashMap.newKeySet();

    public XsFmHooks(HookManager hooks, ClassResolver resolver, ModuleLog log,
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
        if (settings.enabled(Settings.XSFM)) {
            installAdConfigGate();
            installLynxGate();
            installFreeAdDialogBlocker();
            installAdUnlockDialogs();
            installPatchContainerHooks();
            installAudioAdHooks();
            installActivityBlocker();
        }
        if (settings.enabled(Settings.LISTEN_TIME)) {
            installListenTimeHooks();
        }
    }

    // ───────────────────── 1. 广告位总闸 ─────────────────────

    private void installAdConfigGate() {
        Method method = resolver.findMethod(AD_CONFIG_MANAGER, "checkAdAvailable",
                "String", "String");
        hooks.installChainBooleanFilter("xsfm-position-gate", method, true, this::filterXsPosition);
    }

    private final Map<String, java.util.concurrent.atomic.AtomicInteger> xsPositionCounters =
            new ConcurrentHashMap<>();

    private boolean filterXsPosition(io.github.libxposed.api.XposedInterface.Chain chain) {
        Object p0 = chain.getArg(0);
        String position = p0 instanceof String ? (String) p0 : (p0 != null ? String.valueOf(p0) : "");
        boolean block = AdPositions.XSFM_BLOCKED.contains(position)
                && !AdPositions.XSFM_PRESERVED.contains(position);
        if (tracePositions || block) {
            Object p1 = chain.getArg(1);
            String source = p1 instanceof String ? (String) p1 : (p1 != null ? String.valueOf(p1) : "");
            java.util.concurrent.atomic.AtomicInteger counter = xsPositionCounters.get(position);
            if (counter == null) {
                counter = new java.util.concurrent.atomic.AtomicInteger(0);
                java.util.concurrent.atomic.AtomicInteger prev = xsPositionCounters.putIfAbsent(position, counter);
                if (prev != null) counter = prev;
            }
            int hit = counter.incrementAndGet();
            if (tracePositions && seenPositions.add(position)) {
                log.info("xsfm ad position seen: " + position + " source=" + source
                        + (block ? " (block)" : " (allow)"));
            }
            boolean shouldLog = hit <= 3 || hit % 200 == 0;
            if (block && shouldLog) {
                log.info("xsfm blocked ad position=" + position + " source=" + source + " hit=" + hit);
            }
        }
        return block;
    }

    // ───────────────────── 2. Lynx 广告场景闸门 ─────────────────────

    private void installLynxGate() {
        Method method = resolver.findMethodIgnoringParams(AD_LYNX_HELPER,
                "checkIfRitAvailable", "java.lang.String");
        hooks.install("xsfm-lynx-scene-gate", method, true, chain -> {
            Object a0 = chain.getArg(0);
            String scene = a0 != null ? String.valueOf(a0) : "";
            if (AdPositions.XSFM_LYNX_SCENES.contains(scene)) {
                log.info("xsfm blocked lynx ad scene: " + scene);
                return AdPositions.LYNX_RIT_DISABLED;
            }
            return chain.proceed();
        });
    }

    // ───────────────────── 3. 看广告免时长弹窗 ─────────────────────

    private void installFreeAdDialogBlocker() {
        Class<?> c = resolver.findClass(FREE_AD_DIALOG);
        if (c == null) return;
        boolean any = false;
        try {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals("show") && m.getParameterCount() == 0) {
                    m.setAccessible(true);
                    if (hooks.installVoidNoop("xsfm-free-ad-dialog-show", m, true) != null) {
                        any = true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (!any) {
            hooks.skip("xsfm-free-ad-dialog-show", "FreeAdConversionDialog#show not found");
        }
    }

    private void installAdUnlockDialogs() {
        for (String mn : new String[]{
                "realShowDialog", "showDialog", "showUnlockDialog", "checkAndShowDialog", "show"}) {
            RuleKit.voidRule(hooks, resolver, "xsfm-unlock-dialog",
                    UNLOCK_TIME_DIALOG_MANAGER, mn);
        }
    }

    // ───────────────────── 4. 歌页贴片容器 / 解锁时长悬浮 View ─────────────────────

    private void installPatchContainerHooks() {
        Class<?> c = resolver.findClass(MUSIC_PATCH_CONTAINER);
        if (c != null && View.class.isAssignableFrom(c)) {
            installViewCtorHide(c, "xsfm-music-patch-container");
            try {
                for (Method m : c.getDeclaredMethods()) {
                    if (!m.getName().equals("setAdPatchView")) continue;
                    m.setAccessible(true);
                    hooks.install("xsfm-music-patch-container-setAdPatchView:" + m.getParameterCount(),
                            m, true, chain -> {
                                Object result = chain.proceed();
                                Object thisObj = chain.getThisObject();
                                if (thisObj instanceof View) {
                                    ((View) thisObj).setVisibility(View.GONE);
                                }
                                return result;
                            });
                }
            } catch (Throwable ignored) {
            }
        }
        for (String vn : AD_VIEW_CLASSES) {
            Class<?> v = resolver.findClass(vn);
            if (v != null && View.class.isAssignableFrom(v)) {
                installViewCtorHide(v, "xsfm-ad-view");
            }
        }
    }

    private void installViewCtorHide(Class<?> c, String idPrefix) {
        try {
            Constructor<?>[] ctors = c.getDeclaredConstructors();
            for (int i = 0; i < ctors.length; i++) {
                Constructor<?> ctor = ctors[i];
                ctor.setAccessible(true);
                hooks.installConstructor(idPrefix + ":" + c.getSimpleName() + "/" + i, ctor, true,
                        chain -> {
                            Object result = chain.proceed();
                            Object thisObj = chain.getThisObject();
                            if (thisObj instanceof View) {
                                ((View) thisObj).setVisibility(View.GONE);
                            }
                            return result;
                        });
            }
        } catch (Throwable t) {
            log.warn("xsfm: cannot hook ctor of " + c.getName() + " ("
                    + t.getClass().getSimpleName() + ")");
        }
    }

    // ───────────────────── 5. 听书语音广告让路 ─────────────────────

    private void installAudioAdHooks() {
        for (String cn : new String[]{
                "com.dragon.read.reader.speech.ad.AudioAdManager",
                "com.dragon.read.reader.speech.ad.kmp.v2.AudioAdManager"}) {
            RuleKit.booleanRule(hooks, resolver, "xsfm-audio", cn,
                    "interceptStartPlay", false);
        }
    }

    // ───────────────────── 6. 广告 Activity 启动即 finish ─────────────────────

    private void installActivityBlocker() {
        Method onResume;
        try {
            Class<?> activity = Class.forName("android.app.Activity");
            onResume = activity.getDeclaredMethod("onResume");
            onResume.setAccessible(true);
        } catch (Throwable t) {
            hooks.skip("xsfm-activity-ad-blocker", "Activity#onResume not found");
            return;
        }
        hooks.install("xsfm-activity-ad-blocker", onResume, false, chain -> {
            Object result = chain.proceed();
            Object thisObj = chain.getThisObject();
            if (thisObj instanceof Activity) {
                String cn = thisObj.getClass().getName();
                for (String prefix : BLOCKED_ACTIVITY_PREFIXES) {
                    if (cn.startsWith(prefix)) {
                        try {
                            ((Activity) thisObj).finish();
                        } catch (Throwable ignored) {
                        }
                        if (reportedClasses.add(cn)) {
                            log.info("xsfm blocked ad activity: " + cn);
                        }
                        break;
                    }
                }
            }
            return result;
        });
    }

    // ───────────────────── 7. 畅听时长 / 全天畅听特权 ─────────────────────

    private void installListenTimeHooks() {
        // ① 网络模型 ListenTimeAdFreeInfo：构造即补特权字段
        Class<?> info = resolver.findClass(LISTEN_INFO);
        if (info != null) {
            try {
                Constructor<?>[] ctors = info.getDeclaredConstructors();
                for (int i = 0; i < ctors.length; i++) {
                    Constructor<?> ctor = ctors[i];
                    ctor.setAccessible(true);
                    hooks.installConstructor("xsfm-listen-info/" + i, ctor, true, chain -> {
                        Object result = chain.proceed();
                        forceAdFreeInfo(chain.getThisObject());
                        return result;
                    });
                }
            } catch (Throwable ignored) {
            }
        }

        // ② 剩余时长数据源 ListenTimeManager.f()（普通版 + KMP 版）
        for (String cn : new String[]{
                "com.dragon.read.admodule.patch.filter.ListenTimeManager",
                "com.dragon.read.admodule.patch.filter.kmp.v2.ListenTimeManager"}) {
            Method m = resolver.findMethodIgnoringParams(cn, "f", "long");
            hooks.install("xsfm-listen-time:" + cn, m, true, chain -> {
                return FAKE_LEFT_LISTEN_MS;
            });
        }

        // ③ AdApi 的剩余时长读取入口（AdImpl 与 KMP 版）
        for (String cn : new String[]{
                "com.xs.fm.ad.impl.AdImpl",
                "com.xs.fm.ad.impl.kmp.v2.AdImpl",
                "com.xs.fm.ad.impl.kmp.v2.k0"}) {
            for (String mn : new String[]{
                    "getLeftListenTimeV2", "getLeftTimeFromSp", "getListenTime",
                    "getLeftListenTimeWithDefault", "getInterruptLeftListenTime"}) {
                Method m = resolver.findMethodIgnoringParams(cn, mn, "long");
                hooks.install("xsfm-listen-getter:" + cn + "#" + mn, m, true, chain -> {
                    return FAKE_LEFT_LISTEN_MS;
                });
            }
        }

        // ④ 全天畅听管理器：C() 恒 true；l()/N() 返回或回写的 ListenTimeAdFreeInfo 补字段
        for (String cn : new String[]{
                "com.dragon.read.admodule.adfm.unlocktime.wholeday.c1",
                "com.dragon.read.admodule.adfm.unlocktime.wholeday.kmp.v2.w0",
                "com.dragon.read.admodule.adfm.unlocktime.wholeday.u0",
                "com.dragon.read.admodule.adfm.unlocktime.wholeday.kmp.v2.g0"}) {
            Class<?> c = resolver.findClass(cn);
            if (c == null) continue;
            boolean isWholeDayGate = false;
            try {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getReturnType().getName().endsWith("ListenTimeAdFreeInfo")) {
                        isWholeDayGate = true;
                        break;
                    }
                }
            } catch (Throwable ignored) {
            }
            if (!isWholeDayGate) continue;

            hooks.replaceBooleanTrue("xsfm-wholeday-C:" + cn,
                    resolver.findMethodIgnoringParams(cn, "C", "boolean"), true);
            Method lm = resolver.findMethodIgnoringParams(cn, "l", LISTEN_INFO);
            hooks.install("xsfm-wholeday-l:" + cn, lm, true, chain -> {
                Object result = chain.proceed();
                forceAdFreeInfo(result);
                return result;
            });
            try {
                for (Method m : c.getDeclaredMethods()) {
                    if (!m.getName().equals("N") || m.getParameterCount() < 2) continue;
                    m.setAccessible(true);
                    hooks.install("xsfm-wholeday-N:" + cn, m, true, chain -> {
                        Object result = chain.proceed();
                        try {
                            forceAdFreeInfo(chain.getArg(1));
                        } catch (IndexOutOfBoundsException ignored) {
                        }
                        return result;
                    });
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 把 ListenTimeAdFreeInfo 的「全天畅听」特权字段补成 true / 正数。 */
    private void forceAdFreeInfo(Object obj) {
        if (obj == null) return;
        try {
            setField(obj, "hasPrivilege", Boolean.TRUE);
            setField(obj, "credible", Boolean.TRUE);
            setField(obj, "autoUnlock", Boolean.TRUE);
            setField(obj, "hasRewardDuration", 86400000L);
            setField(obj, "adUnlockTimes4AdFreePrivilege", 1L);
        } catch (Throwable ignored) {
        }
    }

    private static final Map<Class<?>, Map<String, java.util.Optional<Field>>> FIELD_CACHE =
            new ConcurrentHashMap<>();
    private static final java.util.Optional<Field> EMPTY_FIELD = java.util.Optional.empty();

    private static void setField(Object obj, String name, Object value) {
        Class<?> c = obj.getClass();
        Map<String, java.util.Optional<Field>> classMap = FIELD_CACHE.get(c);
        if (classMap == null) {
            classMap = new ConcurrentHashMap<>();
            Map<String, java.util.Optional<Field>> prev = FIELD_CACHE.putIfAbsent(c, classMap);
            if (prev != null) classMap = prev;
        }
        java.util.Optional<Field> opt = classMap.get(name);
        if (opt == null) {
            Field f = findFieldRecursive(c, name);
            opt = f != null ? java.util.Optional.of(f) : EMPTY_FIELD;
            java.util.Optional<Field> prev = classMap.putIfAbsent(name, opt);
            if (prev != null) opt = prev;
        }
        if (!opt.isPresent()) return;
        Field cached = opt.get();
        try {
            Class<?> t = cached.getType();
            if (t == boolean.class && value instanceof Boolean) {
                cached.setBoolean(obj, (Boolean) value);
            } else if (t == long.class && value instanceof Long) {
                cached.setLong(obj, (Long) value);
            } else if (t == int.class && value instanceof Number) {
                cached.setInt(obj, ((Number) value).intValue());
            } else {
                cached.set(obj, value);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Field findFieldRecursive(Class<?> c, String name) {
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }
}
