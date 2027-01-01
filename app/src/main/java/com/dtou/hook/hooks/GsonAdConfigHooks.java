package com.dtou.hook.hooks;

import com.dtou.hook.ClassResolver;
import com.dtou.hook.HookManager;
import com.dtou.hook.ModuleLog;
import com.dtou.hook.Settings;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「Gson 广告 SDK 配置归零」。
 *
 * 宿主用 Gson 把服务端下发的广告设置解析成模型（SDK SettingsModel / CommonAdConfig /
 * SeriesAdConfig 等）。这里 hook Gson.fromJson 的两个常用重载，解析结束后把模型里的
 * 广告开关字段置 false。
 *
 * 性能优化：
 * - 目标类型判定在 chain.proceed() 之前完成，非广告配置（99% 的 Gson 调用）直接走编译后的原方法。
 * - 每个配置类的字段列表、构造器、boolean 开关字段在首次见到时预编译成数组缓存，
 *   后续关闭开关只遍历缓存的 Field[]，不再每次 getFields() / 拼接字符串 key / 查找构造器。
 * - 读取参数使用 chain.getArg(1)，避免 Vector 框架 getArgs() 的数组拷贝。
 */
public final class GsonAdConfigHooks {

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
            "enableBackPatchAd"
    ));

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

    private final Map<Class<?>, Boolean> adConfigCache = new ConcurrentHashMap<>();
    private final Map<Class<?>, ClassPlan> planCache = new ConcurrentHashMap<>();
    private final Map<Class<?>, Map<String, java.util.Optional<CachedField>>> namedFieldCache =
            new ConcurrentHashMap<>();

    private static final class CachedField {
        final Field field;
        final Constructor<?> ctor; // null if field is not an object type or no-arg ctor missing

        CachedField(Field f, Constructor<?> c) {
            this.field = f;
            this.ctor = c;
        }
    }

    private static final class ClassPlan {
        final Field[] booleanFields;
        final Field[] childFields;

        ClassPlan(Field[] booleanFields, Field[] childFields) {
            this.booleanFields = booleanFields;
            this.childFields = childFields;
        }
    }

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
        java.lang.reflect.Method m;
        try {
            m = gson.getMethod("fromJson", params);
            m.setAccessible(true);
        } catch (Throwable t) {
            hooks.skip(id, "Gson#fromJson not found");
            return;
        }
        hooks.install(id, m, false, chain -> {
            Object typeArg = chain.getArg(1);
            Class<?> target = rawClass(typeArg);
            Object out = chain.proceed();
            // Non-ad JSON models return here with a single HashMap<Class,Boolean> lookup.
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

    /** Runs on the rare ad-config path using precompiled Field[] plans. */
    int disableAdConfig(Object model) {
        int n = 0;

        Object adSdk = getOrCreate(model, "adSdkConfig");
        if (adSdk != null) {
            Object common = getOrCreate(adSdk, "commonAdConfig");
            if (common != null) {
                n += setFalse(getOrCreate(common, "shortSeriesAdConfig"), "shortVideoAdEnable");
                n += setFalse(getOrCreate(common, "shortSeriesLandscapeInsertAdConfig"),
                        "landscapeInsertAdEnable");
            }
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

        n += setFalse(getOrCreate(model, "shortVideoBackPatchAdConfig"), "enableBackPatchAd");

        // Sweep using precompiled per-class Field[] plans (depth 3, budget 256 — identical to original).
        n += sweep(model, 3, new int[]{256});
        return n;
    }

    private int sweep(Object obj, int depth, int[] budget) {
        if (obj == null || depth < 0 || budget[0] <= 0) return 0;
        budget[0]--;
        ClassPlan plan = planFor(obj.getClass());
        if (plan == null) return 0;

        int n = 0;
        Field[] bools = plan.booleanFields;
        for (int i = 0; i < bools.length; i++) {
            Field f = bools[i];
            try {
                if (f.getBoolean(obj)) {
                    f.setBoolean(obj, false);
                    n++;
                }
            } catch (Throwable ignored) {
            }
        }
        if (depth > 0) {
            Field[] children = plan.childFields;
            int nextDepth = depth - 1;
            for (int i = 0; i < children.length && budget[0] > 0; i++) {
                try {
                    Object child = children[i].get(obj);
                    if (child != null) n += sweep(child, nextDepth, budget);
                } catch (Throwable ignored) {
                }
            }
        }
        return n;
    }

    private ClassPlan planFor(Class<?> c) {
        ClassPlan plan = planCache.get(c);
        if (plan != null) return plan;
        if (c.isPrimitive() || c == String.class || c.isArray()
                || Collection.class.isAssignableFrom(c) || Map.class.isAssignableFrom(c)) {
            return null;
        }
        Field[] fields;
        try {
            fields = c.getFields();
        } catch (Throwable t) {
            return null;
        }
        java.util.List<Field> bools = new java.util.ArrayList<>();
        java.util.List<Field> children = new java.util.ArrayList<>();
        for (Field f : fields) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            Class<?> ft = f.getType();
            try {
                f.setAccessible(true);
            } catch (Throwable ignored) {
            }
            if (ft == boolean.class && AD_ENABLE_FIELDS.contains(f.getName())) {
                bools.add(f);
            } else if (!ft.isPrimitive() && ft != String.class && !ft.isArray()
                    && !Collection.class.isAssignableFrom(ft) && !Map.class.isAssignableFrom(ft)) {
                children.add(f);
            }
        }
        ClassPlan created = new ClassPlan(
                bools.toArray(new Field[0]), children.toArray(new Field[0]));
        planCache.put(c, created);
        return created;
    }

    private CachedField namedField(Class<?> c, String name) {
        Map<String, java.util.Optional<CachedField>> map = namedFieldCache.get(c);
        if (map == null) {
            map = new ConcurrentHashMap<>();
            Map<String, java.util.Optional<CachedField>> prev = namedFieldCache.putIfAbsent(c, map);
            if (prev != null) map = prev;
        }
        java.util.Optional<CachedField> cached = map.get(name);
        if (cached != null) return cached.orElse(null);

        CachedField cf;
        try {
            Field f = c.getField(name);
            f.setAccessible(true);
            Constructor<?> ctor = null;
            try {
                ctor = f.getType().getDeclaredConstructor();
                ctor.setAccessible(true);
            } catch (Throwable ignored) {
            }
            cf = new CachedField(f, ctor);
        } catch (Throwable t) {
            cf = null;
        }
        java.util.Optional<CachedField> wrapped = java.util.Optional.ofNullable(cf);
        java.util.Optional<CachedField> prev = map.putIfAbsent(name, wrapped);
        if (prev != null) return prev.orElse(null);
        return cf;
    }

    private Object getOrCreate(Object parent, String name) {
        if (parent == null) return null;
        CachedField cf = namedField(parent.getClass(), name);
        if (cf == null) return null;
        try {
            Object value = cf.field.get(parent);
            if (value == null && cf.ctor != null) {
                value = cf.ctor.newInstance();
                cf.field.set(parent, value);
            }
            return value;
        } catch (Throwable t) {
            return null;
        }
    }

    private int setFalse(Object obj, String name) {
        if (obj == null) return 0;
        CachedField cf = namedField(obj.getClass(), name);
        if (cf == null || cf.field.getType() != boolean.class) return 0;
        try {
            if (cf.field.getBoolean(obj)) {
                cf.field.setBoolean(obj, false);
                return 1;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }
}
