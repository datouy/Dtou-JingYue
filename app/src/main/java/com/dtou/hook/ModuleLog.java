package com.dtou.hook;

import android.util.Log;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import io.github.libxposed.api.XposedModule;

/**
 * 统一日志门面。
 *
 * 每条日志最多走三个通道，因为不同设备/框架上没有一个通道能保证一定可用：
 *  1. XposedModule#log        —— LSPosed 模块日志（/data/adb/lspd/log/modules_*.log）
 *  2. android.util.Log       —— logcat（adb logcat -s JingYue）
 *  3. <宿主 dataDir>/cache/jingyue.log —— 宿主的私有缓存文件，adb shell su -c 'cat ...' 可见
 */
public final class ModuleLog {
    public static final String TAG = "JingYue";

    private static final int MAX_STATUS_BYTES = 256 * 1024;
    private static final int KEEP_STATUS_BYTES = 192 * 1024;

    private final XposedModule module;
    private final SimpleDateFormat timeFormat =
            new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    private final Object statusLock = new Object();

    /** 宿主 dataDir 确定后（onPackageReady）才赋值；此前只走通道 1/2。 */
    private volatile File statusFile;

    public ModuleLog(XposedModule module) {
        this.module = module;
    }

    public void setStatusFile(File file) {
        this.statusFile = file;
    }

    public void verbose(String message) {
        emit(Log.VERBOSE, "VERBOSE", message, null);
    }

    public void debug(String message) {
        emit(Log.DEBUG, "DEBUG", message, null);
    }

    public void info(String message) {
        emit(Log.INFO, "INFO", message, null);
    }

    public void warn(String message) {
        emit(Log.WARN, "WARN", message, null);
    }

    public void warn(String message, Throwable tr) {
        emit(Log.WARN, "WARN", message, tr);
    }

    public void error(String message) {
        emit(Log.ERROR, "ERROR", message, null);
    }

    public void error(String message, Throwable tr) {
        emit(Log.ERROR, "ERROR", message, tr);
    }

    private void emit(int priority, String level, String message, Throwable tr) {
        String line = "[" + level + "] " + message;
        try {
            module.log(priority, TAG, line, tr);
        } catch (Throwable ignored) {
        }
        try {
            Log.println(priority, TAG, line);
        } catch (Throwable ignored) {
        }
        appendStatus(level + " " + message);
    }

    private void appendStatus(String text) {
        File f = statusFile;
        if (f == null) return;
        try {
            synchronized (statusLock) {
                if (f.length() > MAX_STATUS_BYTES) trim(f);
                f.getParentFile().mkdirs();
                appendUtf8(f, timeFormat.format(new Date()) + " " + text + "\n");
            }
        } catch (Throwable ignored) {
            // 诊断通道永远不能反过来影响宿主。
        }
    }

    private static void appendUtf8(File f, String text) throws Exception {
        java.io.FileOutputStream fo = new java.io.FileOutputStream(f, true);
        try {
            fo.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            fo.close();
        }
    }

    private static void trim(File f) {
        try {
            String all = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            String tail = all.length() > KEEP_STATUS_BYTES
                    ? all.substring(all.length() - KEEP_STATUS_BYTES) : all;
            int cut = tail.indexOf('\n');
            String kept = (cut >= 0 && cut + 1 < tail.length()) ? tail.substring(cut + 1) : tail;
            String marker = "... older lines dropped (file exceeded "
                    + (MAX_STATUS_BYTES / 1024) + " KB) ...\n";
            java.nio.file.Files.write(f.toPath(),
                    (marker + kept).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            // 无法裁剪时保留原文件；下次追加继续受限。
        }
    }
}
