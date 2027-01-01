package com.dtou.hook.hooks;

import android.annotation.SuppressLint;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import com.dtou.hook.ClassResolver;
import com.dtou.hook.HookManager;
import com.dtou.hook.ModuleLog;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 红果系（com.phoenix.read / com.kylin.read）View 层净化：
 *
 *  1. 推荐流信息流广告 item：挂 RecyclerView#dispatchChildAttached(View)，当 RecyclerView
 *     id == hap 且 child 子树里含 FrameLayout id == fzp 时，把该 item 设为 GONE + 高度 0，
 *     并给它运行时的类补一条 onMeasure 后置 hook 把测量高度压成 0（兜底自定义 LayoutManager）。
 *  2. 底部 tab 栏的「福利」(aqp) /「商城」(aqr)：挂 BottomTabBarLayout#b2(bt5.h)，
 *     目标 tab 直接不进入底栏。
 *  3. 红果短剧详情页的「剧同款好物 / 红果优选」电商推荐：把 AB 配置中的
 *     PlayletSameProductStragegy.toolEnable 压成 false，让旧版 View 详情页和 KMP 详情页
 *     都不注册该模块。该卡片不走广告 SDK，也不一定命中 checkAdAvailable，
 *     所以必须单独关掉业务开关。
 *
 * 资源 id 名字（hap/fzp/aqp/aqr）是混淆资源名，运行时用 Resources.getIdentifier 解析并缓存；
 * 解析失败只打一次 WARN，hook 保持直通。
 */
public final class HongguoViewHooks {

    private static final String HONGGUO_PACKAGE = "com.phoenix.read";
    private static final String KYLIN_PACKAGE = "com.kylin.read";
    private static final String RECYCLERVIEW_CLASS = "androidx.recyclerview.widget.RecyclerView";
    private static final String BOTTOM_TAB_BAR_LAYOUT_CLASS = "com.dragon.read.widget.BottomTabBarLayout";
    private static final String TAB_BUTTON_CLASS = "bt5.h";
    private static final String SS_CONFIG_MGR = "com.dragon.read.base.ssconfig.SsConfigMgr";
    private static final String SAME_PRODUCT_CONFIG =
            "com.dragon.read.component.shortvideo.impl.seriesdetail.ecom.relateproduct."
                    + "PlayletSameProductStragegy";
    private static final String SAME_PRODUCT_COMPANION = SAME_PRODUCT_CONFIG + "$a";
    private static final String SAME_PRODUCT_AB_KEY = "playlet_same_product_stragegy_v679";

    private final HookManager hooks;
    private final ClassResolver resolver;
    private final ModuleLog log;
    private final String hostPackage;

    private final IdPairCache feedIdCache = new IdPairCache("hap", "fzp");
    private final IdPairCache tabIdCache = new IdPairCache("aqp", "aqr");
    private final Map<String, Integer> hookedMeasureClasses = new ConcurrentHashMap<>();
    private volatile Field sameProductToolEnableField;
    private volatile Constructor<?> sameProductFalseCtor;
    private final AtomicBoolean sameProductReported = new AtomicBoolean(false);

    public HongguoViewHooks(HookManager hooks, ClassResolver resolver, ModuleLog log,
                            String hostPackage) {
        this.hooks = hooks;
        this.resolver = resolver;
        this.log = log;
        this.hostPackage = hostPackage;
    }

    public void installAll() {
        if (!HONGGUO_PACKAGE.equals(hostPackage) && !KYLIN_PACKAGE.equals(hostPackage)) {
            return;
        }
        installMainFeedAdHook();
        installBottomTabHooks();
        installRelateProductOffHooks();
    }

    // ───────────────────── 1. 推荐流广告 item ─────────────────────

    private void installMainFeedAdHook() {
        Class<?> rvClass = resolver.findClass(RECYCLERVIEW_CLASS);
        if (rvClass == null) {
            hooks.skip("hongguo-main-feed-ad-hide", "RecyclerView class not found");
            return;
        }
        Method method;
        try {
            method = rvClass.getDeclaredMethod("dispatchChildAttached", View.class);
            method.setAccessible(true);
        } catch (Throwable t) {
            hooks.skip("hongguo-main-feed-ad-hide",
                    "dispatchChildAttached lookup failed: " + t.getClass().getSimpleName());
            return;
        }
        hooks.install("hongguo-main-feed-ad-hide", method, true, chain -> {
            Object thisObj = chain.getThisObject();
            Object arg0 = chain.getArg(0);
            if (thisObj instanceof View && arg0 instanceof View) {
                View rv = (View) thisObj;
                View child = (View) arg0;
                int[] ids = resolveIds(rv, feedIdCache);
                if (ids != null && rv.getId() == ids[0]
                        && hasSelfOrDescendantWithId(child, ids[1], 6)) {
                    ViewGroup.LayoutParams lp = child.getLayoutParams();
                    if (lp != null && lp.height != 0) lp.height = 0;
                    if (child.getVisibility() != View.GONE) child.setVisibility(View.GONE);
                    ensureMeasureZeroHook(child.getClass());
                    if (loggedAdClasses.add(child.getClass().getName())) {
                        log.info("blocked main feed ad item: RecyclerView(id=" + feedIdCache.firstName
                                + ") child holds anchor id=" + feedIdCache.secondName
                                + ", class=" + child.getClass().getName());
                    }
                }
            }
            // 必须放行：adapter / attach 监听器分发不能断。
            return chain.proceed();
        });
    }

    private void ensureMeasureZeroHook(Class<?> cls) {
        if (hookedMeasureClasses.containsKey(cls.getName())) return;
        synchronized (hookedMeasureClasses) {
            if (hookedMeasureClasses.containsKey(cls.getName())) return;
            Method target = null;
            Class<?> c = cls;
            while (c != null && c != View.class) {
                try {
                    target = c.getDeclaredMethod("onMeasure", int.class, int.class);
                    break;
                } catch (NoSuchMethodException e) {
                    c = c.getSuperclass();
                }
            }
            if (target == null) {
                hookedMeasureClasses.put(cls.getName(), 0);
                log.warn("measure-zero: no onMeasure found on " + cls.getName() + " hierarchy");
                return;
            }
            target.setAccessible(true);
            hooks.install("hongguo-main-feed-ad-measure-zero:" + cls.getName(), target, true,
                    chain -> {
                        Object result = chain.proceed();
                        Object thisObj = chain.getThisObject();
                        if (thisObj instanceof View && feedIdCache.value != null) {
                            View v = (View) thisObj;
                            int measuredH = v.getMeasuredHeight();
                            if (measuredH != 0) {
                                ViewParent p = v.getParent();
                                if (p instanceof View && ((View) p).getId() == feedIdCache.value[0]) {
                                    View parent = (View) p;
                                    if (hasSelfOrDescendantWithId(v, feedIdCache.value[1], 6)) {
                                int oldHeight = v.getMeasuredHeight();
                                setMeasuredDimensionReflectively(v, v.getMeasuredWidth(), 0);
                                Integer prev = hookedMeasureClasses.get(cls.getName());
                                int n = (prev != null ? prev : 0) + 1;
                                hookedMeasureClasses.put(cls.getName(), n);
                                if (n <= 5) {
                                    log.info("measure-zero hit[" + n + "]: " + cls.getName()
                                            + " height " + oldHeight + "->0");
                                }
                                    }
                                }
                            }
                        }
                        return result;
                    });
            hookedMeasureClasses.put(cls.getName(), 0);
        }
    }

    private volatile Method setMeasuredDimensionMethod;
    private final Set<String> loggedAdClasses = ConcurrentHashMap.newKeySet();

    private void setMeasuredDimensionReflectively(View view, int w, int h) {
        try {
            Method m = setMeasuredDimensionMethod;
            if (m == null) {
                m = View.class.getDeclaredMethod("setMeasuredDimension", int.class, int.class);
                m.setAccessible(true);
                setMeasuredDimensionMethod = m;
            }
            m.invoke(view, w, h);
        } catch (Throwable ignored) {
        }
    }

    // ───────────────────── 2. 底部 tab「福利 / 商城」 ─────────────────────

    private void installBottomTabHooks() {
        Method method = resolver.findMethod(BOTTOM_TAB_BAR_LAYOUT_CLASS, "b2", TAB_BUTTON_CLASS);
        if (method == null) {
            hooks.skip("hongguo-bottom-tab-hide", "BottomTabBarLayout#b2 not found");
            return;
        }
        hooks.install("hongguo-bottom-tab-hide", method, true, chain -> {
            Object arg = chain.getArgs().isEmpty() ? null : chain.getArgs().get(0);
            View view = arg == null ? null : getViewReflectively(arg);
            int[] ids = view == null ? null : resolveIds(view, tabIdCache);
            if (view != null && ids != null
                    && (view.getId() == ids[0] || view.getId() == ids[1])) {
                String tag = view.getId() == ids[0] ? "welfare" : "mall";
                if (loggedAdClasses.add("tab:" + tag)) {
                    log.info("blocked bottom tab: " + tag + "(" + tabIdCache.firstName + ")");
                }
                // b2 返回 void：不 proceed 即该 tab 永远不进底栏。
                return null;
            }
            return chain.proceed();
        });
    }

    private volatile Method getViewMethod;
    private volatile Class<?> getViewOwner;

    private View getViewReflectively(Object tab) {
        try {
            Method m = getViewMethod;
            if (m == null || tab == null || getViewOwner == null || !getViewOwner.isInstance(tab)) {
                for (Method candidate : tab.getClass().getMethods()) {
                    if (candidate.getName().equals("getView")
                            && candidate.getParameterCount() == 0) {
                        // Obfuscated tab classes are commonly package-private; a public method
                        // on a non-public declaring class still needs setAccessible(true).
                        candidate.setAccessible(true);
                        m = candidate;
                        getViewMethod = m;
                        getViewOwner = tab.getClass();
                        break;
                    }
                }
            }
            if (m == null) return null;
            Object out = m.invoke(tab);
            return out instanceof View ? (View) out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ───────────────────── 3. 「剧同款好物 / 红果优选」电商推荐 ─────────────────────

    /**
     * 红果 7.5.1.32 的详情页把商品推荐作为电商业务模块下发，展示的是商品卡而不是
     * checkAdAvailable 控制的广告位。所有旧版/KMP 详情页调用最终都会读取
     * PlayletSameProductStragegy.toolEnable；这里在 AB 返回值上把它改为 false。
     *
     * 主路径：SsConfigMgr.getABValue("playlet_same_product_stragegy_v679", default)。
     * 兜底：PlayletSameProductStragegy 的 Kotlin companion 访问器 a()，防止宿主
     * 绕过 SsConfigMgr 或缓存了旧对象。
     */
    private void installRelateProductOffHooks() {
        Method abRead = resolver.findMethod(SS_CONFIG_MGR, "getABValue", "String", "Object");
        Method companionRead = resolver.findMethodIgnoringParams(
                SAME_PRODUCT_COMPANION, "a", SAME_PRODUCT_CONFIG);

        if (abRead == null && companionRead == null) {
            hooks.skip("hongguo-relate-product-off", "same-product config accessors not found");
            return;
        }
        if (abRead != null) {
            hooks.install("hongguo-relate-product-off:ab", abRead, true, chain -> {
                Object result = chain.proceed();
                Object key = chain.getArgs().isEmpty() ? null : chain.getArgs().get(0);
                if (SAME_PRODUCT_AB_KEY.equals(key)) {
                    result = forceSameProductOff(result);
                }
                return result;
            });
        }
        if (companionRead != null) {
            hooks.install("hongguo-relate-product-off:companion", companionRead, true, chain -> {
                Object result = chain.proceed();
                result = forceSameProductOff(result);
                return result;
            });
        }
    }

    private Object forceSameProductOff(Object config) {
        if (config == null) return null;
        try {
            Field field = sameProductToolEnableField;
            if (field == null || !field.getDeclaringClass().isInstance(config)) {
                field = findField(config.getClass(), "toolEnable");
                if (field == null || field.getType() != boolean.class) {
                    return newDisabledSameProductConfig(config);
                }
                field.setAccessible(true);
                sameProductToolEnableField = field;
            }
            if (field.getBoolean(config)) {
                field.setBoolean(config, false);
                if (sameProductReported.compareAndSet(false, true)) {
                    log.info("disabled Hongguo same-product commerce: toolEnable=false ("
                            + config.getClass().getName() + ")");
                }
            }
            return config;
        } catch (Throwable t) {
            Object replacement = newDisabledSameProductConfig(config);
            if (replacement != null) {
                return replacement;
            }
            if (sameProductReported.compareAndSet(false, true)) {
                log.warn("disable same-product commerce failed: "
                        + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
            return config;
        }
    }

    /** 修改 final 字段失败时的无副作用兜底：构造同类型、toolEnable=false 的新配置。 */
    private Object newDisabledSameProductConfig(Object original) {
        try {
            Constructor<?> ctor = sameProductFalseCtor;
            if (ctor == null || !ctor.getDeclaringClass().isInstance(original)) {
                ctor = original.getClass().getDeclaredConstructor(boolean.class);
                ctor.setAccessible(true);
                sameProductFalseCtor = ctor;
            }
            Object replacement = ctor.newInstance(false);
            if (sameProductReported.compareAndSet(false, true)) {
                log.info("disabled Hongguo same-product commerce: replacement toolEnable=false ("
                        + original.getClass().getName() + ")");
            }
            return replacement;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    // ───────────────────── 资源 id 解析 / 工具 ─────────────────────

    private static final class IdPairCache {
        final String firstName;
        final String secondName;
        volatile int[] value;
        volatile boolean failed;

        IdPairCache(String firstName, String secondName) {
            this.firstName = firstName;
            this.secondName = secondName;
        }
    }

    @SuppressLint("DiscouragedApi") // Host resource IDs are renamed between releases; names are the stable contract.
    private int[] resolveIds(View view, IdPairCache cache) {
        int[] cached = cache.value;
        if (cached != null) return cached;
        if (cache.failed) return null;
        synchronized (cache) {
            if (cache.value != null) return cache.value;
            if (cache.failed) return null;
            int first = 0;
            int second = 0;
            try {
                String pkg = view.getContext().getPackageName();
                first = view.getResources().getIdentifier(cache.firstName, "id", pkg);
                second = view.getResources().getIdentifier(cache.secondName, "id", pkg);
                if (first != 0 && second != 0) {
                    log.info("resolved view ids: " + cache.firstName + "=0x"
                            + Integer.toHexString(first) + ", " + cache.secondName + "=0x"
                            + Integer.toHexString(second) + " (package=" + pkg + ")");
                    int[] ids = new int[]{first, second};
                    cache.value = ids;
                    return ids;
                }
            } catch (Throwable ignored) {
            }
            cache.failed = true;
            log.warn("view id lookup failed: " + cache.firstName + "=" + first + " "
                    + cache.secondName + "=" + second + "; hook stays passive");
            return null;
        }
    }

    private boolean hasSelfOrDescendantWithId(View v, int target, int maxDepth) {
        if (v.getId() == target) return true;
        if (maxDepth <= 0 || !(v instanceof ViewGroup)) return false;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            if (hasSelfOrDescendantWithId(g.getChildAt(i), target, maxDepth - 1)) return true;
        }
        return false;
    }
}
