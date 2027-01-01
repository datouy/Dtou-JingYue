package com.dtou.hook;

import android.annotation.SuppressLint;
import android.os.Build;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.UsingType;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.InterfacesMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.query.matchers.MethodsMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.ClassDataList;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 按类名 / 方法名反射宿主类；必要时用 DexKit 解析宿主 APK 的 DEX，
 * 定位被混淆改名的接口实现类与「读取某稳定字段的无参 boolean getter」。
 *
 * 所有失败都只写日志并返回 null / 空列表，绝不抛出到宿主。
 */
public final class ClassResolver {

    private static final int CANDIDATE_LIMIT = 12;

    private final ClassLoader classLoader;
    private final ModuleLog log;
    private final String apkPath;
    private final String moduleApkPath;
    private final String hostDataDir;

    private DexKitBridge dexKitBridge;
    private boolean dexKitInitAttempted = false;
    private boolean nativeLibLoaded = false;
    private boolean nativeLibLoadAttempted = false;

    public ClassResolver(ClassLoader classLoader, ModuleLog log, String apkPath,
                         String moduleApkPath, String hostDataDir) {
        this.classLoader = classLoader;
        this.log = log;
        this.apkPath = apkPath;
        this.moduleApkPath = moduleApkPath;
        this.hostDataDir = hostDataDir;
    }

    public ClassLoader classLoader() {
        return classLoader;
    }

    public Class<?> findClass(String name) {
        try {
            return Class.forName(name, false, classLoader);
        } catch (ClassNotFoundException e) {
            return null;
        } catch (Throwable t) {
            log.warn("class lookup failed: " + name + " (" + t.getClass().getSimpleName()
                    + ": " + t.getMessage() + ")");
            return null;
        }
    }

    /** 无参方法。 */
    public Method findMethod(String className, String methodName) {
        Class<?> owner = findClass(className);
        if (owner == null) return null;
        return findMethodOn(owner, methodName, new Class<?>[0]);
    }

    /** 按名字 + 参数类型名（String/boolean/int/void/... 或全限定类名）查找方法。 */
    public Method findMethod(String className, String methodName, String... paramTypeNames) {
        Class<?> owner = findClass(className);
        if (owner == null) return null;
        Class<?>[] params = new Class<?>[paramTypeNames.length];
        for (int i = 0; i < paramTypeNames.length; i++) {
            Class<?> c = resolveType(paramTypeNames[i]);
            if (c == null) {
                log.warn("method resolution aborted: param type '" + paramTypeNames[i]
                        + "' not found (" + className + "#" + methodName + ")");
                return null;
            }
            params[i] = c;
        }
        return findMethodOn(owner, methodName, params);
    }

    public Method findMethod(String className, String methodName, Class<?>... paramTypes) {
        Class<?> owner = findClass(className);
        if (owner == null) return null;
        return findMethodOn(owner, methodName, paramTypes);
    }

    private Method findMethodOn(Class<?> owner, String methodName, Class<?>[] params) {
        try {
            Method m = owner.getDeclaredMethod(methodName, params);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            log.warn("method not found: " + owner.getName() + "#" + methodName + "("
                    + names(params) + ")" + describeCandidates(owner, methodName, params.length));
            return null;
        } catch (Throwable t) {
            log.warn("method lookup failed: " + owner.getName() + "#" + methodName
                    + " (" + t.getClass().getSimpleName() + ")");
            return null;
        }
    }

    /**
     * 按名字 + 返回类型查找唯一方法，忽略参数列表（参数类型被混淆时用）。
     * 同名同返回类型有多个候选时拒绝猜测，返回 null。
     */
    public Method findMethodIgnoringParams(String className, String methodName,
                                           String returnTypeName) {
        Class<?> owner = findClass(className);
        if (owner == null) return null;
        try {
            List<Method> cands = new ArrayList<>();
            for (Method m : owner.getDeclaredMethods()) {
                if (m.getName().equals(methodName) && !m.isSynthetic()
                        && matchesReturnType(m.getReturnType(), returnTypeName)) {
                    cands.add(m);
                }
            }
            if (cands.size() > 1) {
                log.warn("method scan " + className + "#" + methodName + ": " + cands.size()
                        + " candidates, refusing to guess");
                return null;
            }
            if (cands.isEmpty()) {
                log.warn("method scan found no " + className + "#" + methodName
                        + " returning " + returnTypeName);
                return null;
            }
            Method hit = cands.get(0);
            hit.setAccessible(true);
            return hit;
        } catch (Throwable t) {
            log.warn("method scan failed: " + className + "#" + methodName
                    + " (" + t.getClass().getSimpleName() + ")");
            return null;
        }
    }

    /**
     * DexKit：找出读取指定字段的无参 boolean getter（字段名是稳定的业务名，
     * 混淆后的 getter 方法名会随版本变化）。
     */
    public Method findNoArgBooleanGetterReadingField(String className, String fieldName) {
        if (findClass(className) == null) return null;
        DexKitBridge bridge = bridge();
        if (bridge == null) {
            log.warn("field-scoped lookup aborted: DexKit bridge unavailable (" + className + ")");
            return null;
        }
        try {
            MethodMatcher matcher = new MethodMatcher()
                    .declaredClass(className)
                    .paramCount(0)
                    .returnType("boolean")
                    .addUsingField(new FieldMatcher().name(fieldName), UsingType.Read);
            MethodDataList hits = bridge.findMethod(new FindMethod().matcher(matcher));
            List<Method> resolved = new ArrayList<>();
            for (MethodData data : hits) {
                try {
                    Method m = data.getMethodInstance(classLoader);
                    if (m != null && m.getReturnType() == boolean.class) resolved.add(m);
                } catch (Throwable ignored) {
                }
            }
            if (resolved.size() == 1) {
                Method m = resolved.get(0);
                m.setAccessible(true);
                log.info("field-scoped lookup: " + className + "#" + fieldName + " -> "
                        + m.getDeclaringClass().getName() + "#" + m.getName());
                return m;
            }
            if (resolved.isEmpty()) {
                log.warn("field-scoped lookup found no getter reading " + className + "#"
                        + fieldName);
                return null;
            }
            Method uniqueStatic = null;
            int staticCount = 0;
            for (Method m : resolved) {
                if (Modifier.isStatic(m.getModifiers())) {
                    staticCount++;
                    uniqueStatic = m;
                }
            }
            if (staticCount == 1) {
                uniqueStatic.setAccessible(true);
                log.info("field-scoped lookup: " + className + "#" + fieldName + " -> "
                        + uniqueStatic.getDeclaringClass().getName() + "#" + uniqueStatic.getName()
                        + " (unique static of " + resolved.size() + " candidates)");
                return uniqueStatic;
            }
            log.warn("field-scoped lookup ambiguous for " + className + "#" + fieldName
                    + " (" + resolved.size() + " candidates) — refusing to guess");
            return null;
        } catch (Throwable t) {
            log.warn("field-scoped lookup failed for " + className + "#" + fieldName
                    + " (" + t.getClass().getSimpleName() + ": " + t.getMessage() + ")");
            return null;
        }
    }

    /** DexKit：找出实现了指定接口的所有类（可选要求声明了某方法名）。 */
    public List<Class<?>> findClassImplementingInterface(String interfaceName, String methodName) {
        List<Class<?>> out = new ArrayList<>();
        DexKitBridge bridge = bridge();
        if (bridge == null) return out;
        try {
            ClassMatcher matcher = new ClassMatcher()
                    .interfaces(new InterfacesMatcher().add(interfaceName));
            if (methodName != null) {
                matcher.methods(new MethodsMatcher().add(new MethodMatcher().name(methodName)));
            }
            ClassDataList hits = bridge.findClass(new FindClass().matcher(matcher));
            for (ClassData data : hits) {
                try {
                    Class<?> c = data.getInstance(classLoader);
                    if (c != null) out.add(c);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            log.warn("DexKit findClass implementing " + interfaceName + " failed: "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        return out;
    }

    /** DexKit 查询结果里取类（按需要惰性解析），供需要多次反射的场景使用。 */
    public List<Class<?>> findClasses(ClassMatcher matcher) {
        List<Class<?>> out = new ArrayList<>();
        DexKitBridge bridge = bridge();
        if (bridge == null) return out;
        try {
            ClassDataList hits = bridge.findClass(new FindClass().matcher(matcher));
            for (ClassData data : hits) {
                try {
                    Class<?> c = data.getInstance(classLoader);
                    if (c != null) out.add(c);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            log.warn("DexKit findClass failed: " + t.getClass().getSimpleName());
        }
        return out;
    }

    // ───────────────────────── DexKit native 加载 ─────────────────────────

    public synchronized void closeBridge() {
        try {
            if (dexKitBridge != null) dexKitBridge.close();
        } catch (Throwable ignored) {
        }
        dexKitBridge = null;
        dexKitInitAttempted = false;
    }

    private synchronized DexKitBridge bridge() {
        if (dexKitBridge != null) return dexKitBridge;
        if (dexKitInitAttempted) return null;
        dexKitInitAttempted = true;
        if (apkPath == null) {
            log.warn("DexKit unavailable: no apkPath supplied");
            return null;
        }
        if (!ensureNativeLoaded()) {
            log.warn("DexKit unavailable: native lib could not be loaded");
            return null;
        }
        try {
            dexKitBridge = DexKitBridge.create(apkPath);
        } catch (Throwable t) {
            log.warn("DexKit init failed: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            dexKitBridge = null;
        }
        return dexKitBridge;
    }

    @SuppressLint("UnsafeDynamicallyLoadedCode") // Fallback extracts the ABI-matched library bundled in the module APK.
    private synchronized boolean ensureNativeLoaded() {
        if (nativeLibLoaded) return true;
        if (nativeLibLoadAttempted) return false;
        nativeLibLoadAttempted = true;
        try {
            System.loadLibrary("dexkit");
            nativeLibLoaded = true;
            log.info("DexKit native lib loaded via System.loadLibrary");
            return true;
        } catch (Throwable first) {
            log.debug("System.loadLibrary(dexkit) unavailable ("
                    + first.getClass().getSimpleName() + "); falling back to module APK");
        }
        if (moduleApkPath == null || hostDataDir == null) {
            log.warn("DexKit native lib: module APK path or host data dir unavailable");
            return false;
        }
        File outDir = new File(hostDataDir, "cache/dtou");
        if (!outDir.mkdirs() && !outDir.isDirectory()) {
            log.warn("DexKit native lib: cannot create " + outDir);
            return false;
        }
        try (ZipFile zf = new ZipFile(moduleApkPath)) {
            String abi = null;
            for (String candidate : Build.SUPPORTED_ABIS) {
                if (zf.getEntry("lib/" + candidate + "/libdexkit.so") != null) {
                    abi = candidate;
                    break;
                }
            }
            if (abi == null) {
                log.warn("DexKit native lib: no libdexkit.so in module APK for "
                        + java.util.Arrays.toString(Build.SUPPORTED_ABIS));
                return false;
            }
            ZipEntry entry = zf.getEntry("lib/" + abi + "/libdexkit.so");
            if (entry == null) return false;
            // Name the cache by ZIP CRC. A module upgrade can change the native library
            // without changing its byte length; a length-only cache then loads stale code.
            File outFile = new File(outDir, "libdexkit-" + abi + "-"
                    + Long.toHexString(entry.getCrc()) + ".so");
            if (!fileMatchesEntry(outFile, entry)) {
                File temp = File.createTempFile("dexkit-", ".so.tmp", outDir);
                try (InputStream in = zf.getInputStream(entry);
                     FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (!fileMatchesEntry(temp, entry)) {
                    temp.delete();
                    throw new IOException("DexKit native lib failed CRC verification");
                }
                if (!temp.renameTo(outFile)) {
                    // Another extraction may have completed first. Verify that result before
                    // discarding our own temp file.
                    if (!fileMatchesEntry(outFile, entry)) {
                        temp.delete();
                        throw new IOException("cannot publish DexKit native lib: " + outFile);
                    }
                    temp.delete();
                }
            }
            System.load(outFile.getAbsolutePath());
            nativeLibLoaded = true;
            log.info("DexKit native lib loaded from " + outFile + " (abi=" + abi + ")");
            return true;
        } catch (UnsatisfiedLinkError ule) {
            if (ule.getMessage() != null
                    && ule.getMessage().toLowerCase(java.util.Locale.US).contains("already")) {
                nativeLibLoaded = true;
                return true;
            }
            log.warn("DexKit native lib load failed: " + ule.getMessage());
            return false;
        } catch (Throwable t) {
            log.warn("DexKit native lib extraction failed: " + t.getClass().getSimpleName()
                    + ": " + t.getMessage());
            return false;
        }
    }

    private static boolean fileMatchesEntry(File file, ZipEntry entry) {
        if (file == null || entry == null || !file.isFile() || file.length() != entry.getSize()) {
            return false;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            CRC32 crc = new CRC32();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
            return crc.getValue() == entry.getCrc();
        } catch (IOException ignored) {
            return false;
        }
    }

    // ───────────────────────── 类型解析 ─────────────────────────

    private Class<?> resolveType(String name) {
        switch (name) {
            case "void": return void.class;
            case "boolean": return boolean.class;
            case "byte": return byte.class;
            case "char": return char.class;
            case "short": return short.class;
            case "int": return int.class;
            case "long": return long.class;
            case "float": return float.class;
            case "double": return double.class;
            case "Boolean": return Boolean.class;
            case "Byte": return Byte.class;
            case "Char": return Character.class;
            case "Short": return Short.class;
            case "Integer": case "Int": return Integer.class;
            case "Long": return Long.class;
            case "Float": return Float.class;
            case "Double": return Double.class;
            case "String": return String.class;
            case "CharSequence": return CharSequence.class;
            case "Object": return Object.class;
            case "Throwable": return Throwable.class;
            default:
                break;
        }
        if (name.endsWith("[]")) {
            Class<?> component = resolveType(name.substring(0, name.length() - 2));
            if (component == null) return null;
            return java.lang.reflect.Array.newInstance(component, 0).getClass();
        }
        return findClass(name);
    }

    private static boolean matchesReturnType(Class<?> actual, String requested) {
        switch (requested) {
            case "boolean": return actual == boolean.class;
            case "void": return actual == void.class;
            case "int": return actual == int.class;
            case "long": return actual == long.class;
            case "Object": return actual == Object.class;
            default: return actual.getName().equals(requested);
        }
    }

    private static String names(Class<?>[] params) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < params.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(params[i].getSimpleName());
        }
        return sb.toString();
    }

    private static String describeCandidates(Class<?> owner, String methodName, int arity) {
        try {
            List<String> names = new ArrayList<>();
            for (Method m : owner.getDeclaredMethods()) {
                if (m.getParameterCount() == arity && !m.isSynthetic()
                        && !names.contains(m.getName())) {
                    names.add(m.getName());
                }
            }
            if (names.isEmpty()) return " (class has no " + arity + "-arg methods)";
            names.sort((a, b) -> {
                int c = Integer.compare(commonPrefix(b, methodName), commonPrefix(a, methodName));
                if (c != 0) return c;
                return a.compareTo(b);
            });
            if (names.size() > CANDIDATE_LIMIT) {
                return " — same-shape candidates on " + owner.getSimpleName() + ": "
                        + names.subList(0, CANDIDATE_LIMIT) + "…(+" + (names.size() - CANDIDATE_LIMIT)
                        + " more)";
            }
            return " — same-shape candidates on " + owner.getSimpleName() + ": " + names;
        } catch (Throwable t) {
            return "";
        }
    }

    private static int commonPrefix(String a, String b) {
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }
}
