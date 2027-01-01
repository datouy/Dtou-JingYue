package com.dtou.hook;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.Chain;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedInterface.Hooker;
import io.github.libxposed.api.XposedModule;

/**
 * 统一的 hook 安装器：
 *  - 每条 hook 独立 try/catch，一条失败不会拖垮其它 hook；
 *  - 统一使用 ExceptionMode.PROTECTIVE，hook 内异常不会崩溃宿主；
 *  - 维护安装摘要（installed / skipped），用于宿主升级后的自查；
 *  - 支持热重载时整体卸载（unhookAll）。
 */
public final class HookManager {

    /** hook 逻辑。签名与 libxposed 的 Hooker 一致，方便直接写成 lambda。 */
    public interface Body {
        Object intercept(Chain chain) throws Throwable;
    }

    /** 返回 true 表示拦截本次调用（直接返回 false）。 */
    public interface BooleanFilter {
        boolean shouldBlock(List<Object> args);
    }

    /**
     * Zero-allocation boolean filter that reads arguments directly via {@link XposedInterface.Chain#getArg(int)}.
     * Vector's {@code chain.getArgs()} clones the argument array into a new MutableList + unmodifiable wrapper
     * on every call; avoiding it saves 3 heap objects and array copy per hooked call.
     */
    public interface ChainBooleanFilter {
        boolean shouldBlock(XposedInterface.Chain chain);
    }

    private static final int AUDIT_MAX_LOGS = 3;
    private static final int AUDIT_EVERY = 200;

    private final XposedModule module;
    private final ModuleLog log;
    private final boolean auditHits;

    private final List<HookHandle> installed = new ArrayList<>();
    private final List<String> installedIds = new ArrayList<>();
    private final List<String> skipped = new ArrayList<>();
    private final List<String> knownMissing = new ArrayList<>();
    private final Map<String, Integer> hitCounts = new ConcurrentHashMap<>();

    public HookManager(XposedModule module, ModuleLog log, boolean auditHits) {
        this.module = module;
        this.log = log;
        this.auditHits = auditHits;
    }

    public boolean auditEnabled() {
        return auditHits;
    }

    public int installedCount() {
        return installedIds.size();
    }

    public List<HookHandle> installedHandles() {
        return new ArrayList<>(installed);
    }

    /** 预期存在但本宿主/本版本确实没有的目标（例如红果专属类在番茄侧）。 */
    public void knownMissing(String id, String reason) {
        knownMissing.add(id);
        log.info("hook " + id + " n/a on this host: " + reason);
    }

    public void skip(String id, String reason) {
        skipped.add(id);
        log.warn("skip hook " + id + ": " + reason);
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append("hooks installed=").append(installedIds.size())
                .append(" skipped=").append(skipped.size());
        List<String> lost = new ArrayList<>();
        for (String s : skipped) if (!knownMissing.contains(s)) lost.add(s);
        if (!lost.isEmpty()) sb.append(" lost=").append(lost);
        if (!knownMissing.isEmpty()) sb.append(" known-missing=").append(knownMissing);
        return sb.toString();
    }

    public HookHandle install(String id, Method method, boolean deoptimize, Body body) {
        return install(id, method, deoptimize, false, body);
    }

    /**
     * 安装一条 hook。method 为 null 时记一次 skip 并返回 null。
     *
     * @param requireVoid 为 true 时要求目标返回 void（no-op 型 hook 必须）
     */
    public HookHandle install(String id, Method method, boolean deoptimize,
                              boolean requireVoid, Body body) {
        if (method == null) {
            skip(id, "method not found");
            return null;
        }
        if (requireVoid && method.getReturnType() != void.class) {
            skip(id, "expected void, got " + method.getReturnType().getName());
            return null;
        }
        return installExecutable(id, method, deoptimize, body);
    }

    /** 安装一条针对构造方法 / 任意 Executable 的 hook。 */
    public HookHandle installConstructor(String id, Constructor<?> ctor,
                                         boolean deoptimize, Body body) {
        if (ctor == null) {
            skip(id, "constructor not found");
            return null;
        }
        return installExecutable(id, ctor, deoptimize, body);
    }

    private HookHandle installExecutable(String id, Executable executable,
                                         boolean deoptimize, Body body) {
        try {
            // Why `deoptimize` on the hooked target itself is intentionally skipped:
            // 1. LSPlant's Hook() (DoHook) already marks the target ArtMethod NonCompilable,
            //    backs it up into a NonCompilable interpreter-method and redirects its entry point.
            // 2. libxposed's deoptimize(executable) maps to lsplant::Deoptimize -> SetEntryPointsToInterpreter,
            //    which only forces the TARGET's own body into the interpreter (slowing down Gson.fromJson,
            //    onMeasure, Activity methods by 10-50x). It does NOT deoptimize CALLERS, so it cannot prevent
            //    callers from inlining a hooked callee anyway.
            // Skipping it keeps original method bodies JIT-compiled at full speed while hooks still intercept.
            if (FORCE_DEOPTIMIZE_FOR_DEBUG && deoptimize) {
                try {
                    module.deoptimize(executable);
                } catch (Throwable t) {
                    log.warn("deoptimize failed for " + id + ": " + t.getClass().getSimpleName());
                }
            }
            HookHandle handle = module.hook(executable)
                    .setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept((Hooker) chain -> {
                        auditHit(id);
                        return body.intercept(chain);
                    });
            installed.add(handle);
            installedIds.add(id);
            log.info("hook installed: " + id + " -> " + describe(executable));
            return handle;
        } catch (Throwable t) {
            skipped.add(id);
            log.error("hook install failed: " + id + " (" + describe(executable) + ")", t);
            return null;
        }
    }

    private static String describe(Executable e) {
        if (e instanceof Method) {
            return e.getDeclaringClass().getName() + "#" + e.getName();
        }
        return e.getDeclaringClass().getName() + "#<init>";
    }

    /** 目标方法直接返回常量 boolean（不调用原方法）。 */
    public HookHandle replaceBooleanFalse(String id, Method method, boolean deoptimize) {
        return replaceBoolean(id, method, false, deoptimize);
    }

    public HookHandle replaceBooleanTrue(String id, Method method, boolean deoptimize) {
        return replaceBoolean(id, method, true, deoptimize);
    }

    private HookHandle replaceBoolean(String id, Method method, boolean value, boolean deoptimize) {
        if (method == null) {
            skip(id, "method not found");
            return null;
        }
        if (method.getReturnType() != boolean.class) {
            skip(id, "not a boolean primitive method (returnType="
                    + method.getReturnType().getSimpleName() + ")");
            return null;
        }
        return install(id, method, deoptimize, false, chain -> value);
    }

    /**
     * 过滤器式 hook：shouldBlock(args) 为 true 时直接返回 false，否则调用原方法。
     */
    public HookHandle installBooleanFilter(String id, Method method, boolean deoptimize,
                                           BooleanFilter filter) {
        if (method == null) {
            skip(id, "method not found");
            return null;
        }
        if (method.getReturnType() != boolean.class) {
            skip(id, "not a boolean primitive method");
            return null;
        }
        return install(id, method, deoptimize, false, chain -> {
            if (filter.shouldBlock(chain.getArgs())) return false;
            return chain.proceed();
        });
    }

    public HookHandle installChainBooleanFilter(String id, Method method, boolean deoptimize,
                                                ChainBooleanFilter filter) {
        if (method == null) {
            skip(id, "method not found");
            return null;
        }
        if (method.getReturnType() != boolean.class) {
            skip(id, "not a boolean primitive method");
            return null;
        }
        return install(id, method, deoptimize, false, chain -> {
            if (filter.shouldBlock(chain)) return false;
            return chain.proceed();
        });
    }

    private static final boolean FORCE_DEOPTIMIZE_FOR_DEBUG = false;

    /** 把 target 方法整个变成 no-op（不调用原方法，void 方法）。 */
    public HookHandle installVoidNoop(String id, Method method, boolean deoptimize) {
        return install(id, method, deoptimize, true, chain -> null);
    }

    private void auditHit(String id) {
        if (!auditHits) return;
        // Hooked methods can run concurrently. A get/put pair loses counts under load.
        int n = hitCounts.merge(id, 1, Integer::sum);
        if (n <= AUDIT_MAX_LOGS || n % AUDIT_EVERY == 0) {
            log.info("hook hit[" + n + "]: " + id);
        }
    }

    /** 热重载时卸载本代全部 hook。 */
    public void unhookAll() {
        for (HookHandle h : installed) {
            try {
                h.unhook();
            } catch (Throwable ignored) {
            }
        }
        installed.clear();
        installedIds.clear();
        skipped.clear();
        knownMissing.clear();
        hitCounts.clear();
    }
}
