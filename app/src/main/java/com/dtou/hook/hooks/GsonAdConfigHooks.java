package com.dtou.hook.hooks;

import com.dtou.hook.ClassResolver;
import com.dtou.hook.HookManager;
import com.dtou.hook.ModuleLog;
import com.dtou.hook.Settings;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「Gson 广告 SDK 配置归零」。
 *
 * 宿主用 Gson 把服务端下发的广告设置解析成模型（SDK SettingsModel / CommonAdConfig /
 * SeriesAdConfig 等）。这里 hook Gson.fromJson 的两个常用重载，解析结束后把模型里的
 * 广告开关字段置 false：
 *   shortVideoAdEnable（短剧中插）、landscapeInsertAdEnable（横屏中插）、
 *   enableMultiSeriesFlowAd（短剧信息流总开关）以及一组同类广告开关。
 *
 * 不依赖混淆类名：只按「字段是否存在」识别广告配置模型，因此宿主升级后仍然生效。
 */
public final class GsonAdConfigHooks {

    /** 判定一个类型「是广告配置模型」的字段线索。 */
    private static final Set<String> AD_CONFIG_HINTS = new HashSet<>(Arrays.asList(
            "adSdkConfig",
            "shortVideoAdEnable",
            "shortSeriesAdConfig",
            "enableMultiSeriesFlowAd",
            "landscapeInsertAdEnable",
            "shortSeriesLandscapeInsertAdConfig",
            "enableMusicPatchAd",
            "enableSdkPatchAd",
            "enablePatchAdShowOpt",
            "enablePatchAdUseAiStrategy",
            "enableReaderBanner",
            "readerBannerEnable",
            "audioPatchAdEnable",
            "enableAudioInfoFlowAd",
            // 短剧完播贴片广告（一集播完、下一集开始前）：
            // com.dragon.read.base.ssconfig.model.ShortVideoBackPatchAdConfig
            "enableBackPatchAd"
    ));

    /** 需要置 false 的广告开关字段名（public 字段）。 */
    private static final Set<String> AD_ENABLE_FIELDS = new HashSet<>(Arrays.asList(
            "shortVideoAdEnable",
            "landscapeInsertAdEnable",
            "enableMultiSeriesFlowAd",
            "enableMusicPatchAd",
            "enablePatchAdShowOpt",
            "enablePatchAdUseAiStrategy",
            "enableSdkPatchAd",
            "enableSeriesFeedTopViewAd",
            "enableShortStoryAd",
            "enableSeriesBanner",
            "enableBanner",
            "enableSdkSettings",
            "enableBannerAd",
            "splashAdEnable",
            "enableSplashAd",
            "enableReaderBanner",
            "readerBannerEnable",
            "enableReadFlowAd",
            "readFlowAdEnable",
            "audioPatchAdEnable",
            "enableAudioPatchAd",
            "audioInfoFlowAdEnable",
            "enableAudioInfoFlowAd",
            "enableRecommendVideoAd",
            "recommendVideoAdEnable",
            "shortSeriesAdEnable",
            "enableSeriesPauseAd",
            "seriesPauseAdEnable",
            "enableCommentAd",
            "commentAdEnable",
            "enableStoryAd",
            "storyAdEnable",
            "enableCreatorAd",
            "creatorAdEnable",
            "enableProcessedAd",
            "processedAdEnable",
            "landscapeShortSeriesAdEnable",
            "enableLandscapeShortSeriesAd",
            "shortSeriesBannerEnable",
            "enableShortSeriesBanner",
            "bookMallFeedAdEnable",
            "enableBookMallFeedAd",
            "musicFeedAdEnable",
            "enableMusicFeedAd",
            "musicImmersiveAdEnable",
            "enableMusicImmersiveAd",
            "enableBackPatchAd"
    ));

    private final HookManager hooks;
    private final ClassResolver resolver;
    private final ModuleLog log;
    private final Settings settings;

    private final Map<String, Field> fieldCache = new ConcurrentHashMap<>();
    private final Map<Class<?>, Boolean> adConfigCache = new ConcurrentHashMap<>();

    public GsonAdConfigHooks(HookManager hooks, ClassResolver resolver, ModuleLog log,
                             Settings settings) {
        this.hooks = hooks;
        this.resolver = resolver;
        this.log = log;
        this.settings = settings;
    }

    public void installAll() {
        if (!settings.enabled(Settings.SDK_CONFIG)) return;
        Class<?> gson = resolver.findClass("com.google.gson.Gson");
        if (gson == null) {
            log.info("sdk-config: com.google.gson.Gson not found; skipped");
            return;
        }
        hookFromJson(gson, "cfg:sdk", String.class, Type.class);
        hookFromJson(gson, "cfg:sdkClass", String.class, Class.class);
    }

    private void hookFromJson(Class<?> gson, String id, Class<?>... params) {
        Method m;
        try {
            m = gson.getMethod("fromJson", params);
            m.setAccessible(true);
        } catch (Throwable t) {
            hooks.skip(id, "Gson#fromJson not found");
            return;
        }
        hooks.install(id, m, true, chain -> {
            Object typeArg = chain.getArgs().size() > 1 ? chain.getArgs().get(1) : null;
            Class<?> target = rawClass(typeArg);
            Object out = chain.proceed();
            if (out == null || target == null || !looksLikeAdConfig(target)) {
                return out;
            }
            try {
                int n = disableAdConfig(out);
                if (n > 0) {
                    log.info("sdk settings (" + target.getSimpleName() + ") -> false (" + n + ")");
                }
            } catch (Throwable t) {
                log.warn("sdk mutate failed: " + t.getClass().getSimpleName() + ": "
                        + t.getMessage());
            }
            return out;
        });
    }

    private static Class<?> rawClass(Object type) {
        if (type instanceof Class) return (Class<?>) type;
        if (type instanceof ParameterizedType) {
            Type raw = ((ParameterizedType) type).getRawType();
            if (raw instanceof Class) return (Class<?>) raw;
        }
        return null;
    }

    private boolean looksLikeAdConfig(Class<?> c) {
        Boolean cached = adConfigCache.get(c);
        if (cached != null) return cached;
        boolean hit = false;
        try {
            for (String name : AD_CONFIG_HINTS) {
                if (hasPublicField(c, name)) {
                    hit = true;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        adConfigCache.put(c, hit);
        return hit;
    }

    private static boolean hasPublicField(Class<?> c, String name) {
        try {
            c.getField(name);
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }

    /**
     * 按已知字段路径关开关。Gson 用 Unsafe 分配对象，嵌套配置可能是 null，
     * 所以逐级 get-or-create；直接解析到具体配置类时的兜底也在最后。
     */
    private int disableAdConfig(Object model) {
        int n = 0;

        Object adSdk = getOrCreate(model, "adSdkConfig");
        if (adSdk != null) {
            Object common = getOrCreate(adSdk, "commonAdConfig");
            n += setFalse(getOrCreate(common, "shortSeriesAdConfig"), "shortVideoAdEnable");
            n += setFalse(getOrCreate(common, "shortSeriesLandscapeInsertAdConfig"),
                    "landscapeInsertAdEnable");
            n += setFalse(getOrCreate(adSdk, "seriesAdConfig"), "enableMultiSeriesFlowAd");
        }

        Object shortSeries = getOrCreate(model, "shortSeriesAdConfig");
        n += setFalse(shortSeries, "shortVideoAdEnable");
        n += setFalse(getOrCreate(shortSeries, "shortSeriesLandscapeInsertAdConfig"),
                "landscapeInsertAdEnable");

        n += setFalse(getOrCreate(model, "shortSeriesLandscapeInsertAdConfig"),
                "landscapeInsertAdEnable");

        n += setFalse(model, "shortVideoAdEnable");
        n += setFalse(model, "landscapeInsertAdEnable");
        n += setFalse(model, "enableMultiSeriesFlowAd");

        // 短剧一集播完、切下一集前的完播贴片广告开关（含互动游戏广告）。
        n += setFalse(getOrCreate(model, "shortVideoBackPatchAdConfig"),
                "enableBackPatchAd");

        // 兜底：在这棵模型图里把其它已登记的广告开关字段也置 false（深度 3，最多 256 个对象）。
        n += sweep(model, 3, new int[]{256});
        return n;
    }

    private int sweep(Object obj, int depth, int[] budget) {
        if (obj == null || depth < 0 || budget[0] <= 0) return 0;
        budget[0]--;
        int n = 0;
        Class<?> c = obj.getClass();
        if (c.isPrimitive() || c == String.class || c.isArray()
                || Collection.class.isAssignableFrom(c) || Map.class.isAssignableFrom(c)) {
            return 0;
        }
        Field[] fields;
        try {
            fields = c.getFields();
        } catch (Throwable t) {
            return 0;
        }
        for (Field f : fields) {
            try {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                Class<?> ft = f.getType();
                if (ft == boolean.class && AD_ENABLE_FIELDS.contains(f.getName())) {
                    f.setAccessible(true);
                    if (f.getBoolean(obj)) {
                        f.setBoolean(obj, false);
                        n += 1;
                    }
                } else if (!ft.isPrimitive() && ft != String.class
                        && !Collection.class.isAssignableFrom(ft)
                        && !Map.class.isAssignableFrom(ft)) {
                    f.setAccessible(true);
                    Object child = f.get(obj);
                    if (child != null) n += sweep(child, depth - 1, budget);
                }
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    private Field field(Class<?> c, String name) {
        String key = c.getName() + '#' + name;
        Field f = fieldCache.get(key);
        if (f != null) return f;
        try {
            f = c.getField(name);
            f.setAccessible(true);
            fieldCache.put(key, f);
            return f;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private Object getOrCreate(Object parent, String name) {
        if (parent == null) return null;
        Field f = field(parent.getClass(), name);
        if (f == null) return null;
        try {
            Object value = f.get(parent);
            if (value == null) {
                value = f.getType().getDeclaredConstructor().newInstance();
                f.set(parent, value);
            }
            return value;
        } catch (Throwable t) {
            return null;
        }
    }

    private int setFalse(Object obj, String name) {
        if (obj == null) return 0;
        Field f = field(obj.getClass(), name);
        if (f == null || f.getType() != boolean.class) return 0;
        try {
            if (f.getBoolean(obj)) {
                f.setBoolean(obj, false);
                return 1;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }
}
