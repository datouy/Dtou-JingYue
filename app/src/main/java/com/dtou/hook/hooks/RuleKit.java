package com.dtou.hook.hooks;

import com.dtou.hook.ClassResolver;
import com.dtou.hook.HookManager;

import java.lang.reflect.Method;

/**
 * 规则表辅助：按「类名 + 方法名」把类上所有 boolean / void 重载统一挂上。
 * 类或方法不存在时静默跳过（best-effort，适配宿主升级）。
 *
 * 每条 hook 的 id 带类全名 + 方法名 + 序号，保证唯一（libxposed 的 hook id 是唯一标识）。
 */
final class RuleKit {

    private RuleKit() {
    }

    /**
     * 把 className 上所有名为 methodName、返回 boolean 的声明方法替换为常量 value。
     *
     * @return 安装的数量；-1 表示类不存在
     */
    static int booleanRule(HookManager hooks, ClassResolver resolver,
                           String idPrefix, String className, String methodName, boolean value) {
        Class<?> c = resolver.findClass(className);
        if (c == null) return -1;
        int installed = 0;
        try {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(methodName) || m.isSynthetic()) continue;
                if (m.getReturnType() != boolean.class) continue;
                m.setAccessible(true);
                String id = idPrefix + ":" + c.getName() + "#" + methodName + "/" + installed;
                if (value) {
                    hooks.replaceBooleanTrue(id, m, true);
                } else {
                    hooks.replaceBooleanFalse(id, m, true);
                }
                installed++;
            }
        } catch (Throwable ignored) {
        }
        return installed;
    }

    /**
     * 把 className 上所有名为 methodName、返回 void 的声明方法变成 no-op。
     *
     * @return 安装的数量；-1 表示类不存在
     */
    static int voidRule(HookManager hooks, ClassResolver resolver,
                        String idPrefix, String className, String methodName) {
        Class<?> c = resolver.findClass(className);
        if (c == null) return -1;
        int installed = 0;
        try {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(methodName) || m.isSynthetic()) continue;
                if (m.getReturnType() != void.class) continue;
                m.setAccessible(true);
                String id = idPrefix + ":" + c.getName() + "#" + methodName + "/" + installed;
                hooks.installVoidNoop(id, m, true);
                installed++;
            }
        } catch (Throwable ignored) {
        }
        return installed;
    }

    /** rules: {className, methodName}；value 为要固定返回的 boolean。 */
    static void booleanTable(HookManager hooks, ClassResolver resolver,
                             String idPrefix, boolean value, String[][] rules) {
        for (String[] rule : rules) {
            if (rule.length < 2) continue;
            booleanRule(hooks, resolver, idPrefix, rule[0], rule[1], value);
        }
    }

    /** rules: {className, methodName}，全部按 void no-op 处理。 */
    static void voidTable(HookManager hooks, ClassResolver resolver,
                          String idPrefix, String[][] rules) {
        for (String[] rule : rules) {
            if (rule.length < 2) continue;
            voidRule(hooks, resolver, idPrefix, rule[0], rule[1]);
        }
    }
}
