package com.dtou.hook;

import android.content.pm.ApplicationInfo;

import com.dtou.hook.hooks.DragonAdHooks;
import com.dtou.hook.hooks.GsonAdConfigHooks;
import com.dtou.hook.hooks.XsFmHooks;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam;
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam;

/**
 * Dtou 静阅（JingYue）—— 番茄免费小说 / 番茄畅听 / 红果短剧 / 红果漫剧 去广告模块入口。
 * 内部包名与入口类名保留 Dtou，保证可从 1.0.0 直接覆盖升级。
 *
 * 现代 libxposed API 102 生命周期：
 *   1. onModuleLoaded  —— 模块加载到进程
 *   2. onPackageLoaded —— 包解析完成，默认 classloader 可用
 *   3. onPackageReady  —— AppComponentFactory 已创建，宿主 classloader 可用（在这里挂 hook）
 *   4. onHotReloading / onHotReloaded —— 热重载，先卸载旧 hook 再由新代重新挂
 *
 * 安全闸门：
 *   - 只处理 4 个目标包名；
 *   - 只处理主进程（processName == packageName），不碰 :push / :widgetProvider 等子进程；
 *   - 每条 hook 独立 try/catch，宿主升级后逐条自动降级。
 */
public final class DtouModule extends XposedModule {

    public static final String PKG_FANQIE = "com.dragon.read";   // 番茄免费小说
    public static final String PKG_XSFM = "com.xs.fm";           // 番茄畅听
    public static final String PKG_HONGGUO = "com.phoenix.read"; // 红果免费短剧
    public static final String PKG_KYLIN = "com.kylin.read";     // 红果免费漫剧

    public static final Set<String> TARGET_PACKAGES = new HashSet<>(Arrays.asList(
            PKG_FANQIE, PKG_XSFM, PKG_HONGGUO, PKG_KYLIN));

    private final ModuleLog log = new ModuleLog(this);

    private volatile String processName = "<unknown>";
    private volatile HookManager hookManager;
    private volatile ClassResolver classResolver;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
        log.info("module loaded: process=" + processName + " api=" + getApiVersion()
                + " framework=" + getFrameworkName() + " v" + getFrameworkVersion());
        try {
            ApplicationInfo moduleInfo = getModuleApplicationInfo();
            String moduleApk = moduleInfo != null ? moduleInfo.sourceDir : null;
            log.info("module build: " + ModuleMeta.describe(moduleApk));
        } catch (Throwable t) {
            log.warn("module meta unavailable: " + t.getClass().getSimpleName());
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (!TARGET_PACKAGES.contains(param.getPackageName())) return;
        if (!param.isFirstPackage()) return;
        log.debug("package loaded: " + param.getPackageName() + " (process=" + processName + ")");
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (!TARGET_PACKAGES.contains(pkg)) {
            // scope 之外 / 非目标包：停止接收后续回调，减少无关开销。
            detachQuietly();
            return;
        }
        if (!pkg.equals(processName)) {
            log.info("skip non-main process: " + processName + " (package=" + pkg + ")");
            detachQuietly();
            return;
        }
        if (!param.isFirstPackage()) {
            log.debug("not first package: " + pkg + ", skip");
            return;
        }

        ApplicationInfo appInfo = param.getApplicationInfo();
        String dataDir = appInfo.dataDir;
        String apkPath = appInfo.sourceDir;
        String moduleApkPath = null;
        try {
            ApplicationInfo moduleInfo = getModuleApplicationInfo();
            if (moduleInfo != null) moduleApkPath = moduleInfo.sourceDir;
        } catch (Throwable ignored) {
        }

        // 状态文件：即使 LSPosed 模块日志 / logcat 在个别设备上不可用，这里仍能看到模块动作。
        log.setStatusFile(new File(dataDir, "cache/jingyue.log"));
        log.info("target ready: package=" + pkg + " process=" + processName
                + " uid=" + appInfo.uid + " hostApk=" + apkPath);

        Flags flags = new Flags(dataDir);
        boolean audit = flags.enabled(Flags.AUDIT_HITS, false);
        Settings settings = new Settings(this, log);
        log.info("settings: remotePrefs=" + settings.available() + " audit=" + audit);

        ClassResolver resolver = new ClassResolver(
                param.getClassLoader(), log, apkPath, moduleApkPath, dataDir);
        classResolver = resolver;

        HookManager manager = new HookManager(this, log, audit);
        hookManager = manager;

        try {
            // 所有宿主共用：Gson 解析广告设置模型后把开关字段置 false。
            new GsonAdConfigHooks(manager, resolver, log, settings).installAll();

            if (PKG_XSFM.equals(pkg)) {
                new XsFmHooks(manager, resolver, log, settings, flags, pkg).installAll();
            } else {
                // 番茄小说 / 红果短剧 / 红果漫剧 同一套 dragon 基线。
                new DragonAdHooks(manager, resolver, log, settings, flags, pkg).installAll();
            }
        } catch (Throwable t) {
            log.error("hook install aborted: " + t.getClass().getSimpleName(), t);
        }

        String summary = manager.summary();
        if (summary.contains("lost=")) {
            log.warn("install summary: " + summary);
        } else {
            log.info("install summary: " + summary);
        }
    }

    private void detachQuietly() {
        try {
            detach();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        HookManager manager = hookManager;
        log.info("hot reloading; releasing "
                + (manager != null ? manager.installedHandles().size() : 0) + " hook handles");
        if (manager != null) manager.unhookAll();
        hookManager = null;
        ClassResolver resolver = classResolver;
        if (resolver != null) resolver.closeBridge();
        classResolver = null;
        return true;
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        log.info("hot reload complete; new generation will re-hook via onPackageReady");
    }
}
