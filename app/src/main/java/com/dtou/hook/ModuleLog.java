package com.dtou.hook;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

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
    private final ArrayBlockingQueue<String> pendingLines = new ArrayBlockingQueue<>(2048);
    private final AtomicLong droppedStatusLines = new AtomicLong(0);
    private volatile Thread writerThread;
    private volatile long lastTrimCheckMs;
    private long cachedFileLength = 0;

    /** 宿主 dataDir 确定后（onPackageReady）才赋值；此前只走通道 1/2。 */
    private volatile File statusFile;

    public ModuleLog(XposedModule module) {
        this.module = module;
    }

    public void setStatusFile(File file) {
        this.statusFile = file;
        ensureWriterStarted();
    }

    private void ensureWriterStarted() {
        if (writerThread != null) return;
        synchronized (statusLock) {
            if (writerThread != null) return;
            Thread t = new Thread(this::writerLoop, "dtou-module-log-writer");
            t.setDaemon(true);
            writerThread = t;
            t.start();
        }
    }

    private void writerLoop() {
        try {
            for (;;) {
                String text;
                try {
                    text = pendingLines.take();
                } catch (InterruptedException e) {
                    continue;
                }
                File f = statusFile;
                if (f == null) continue;
                try {
                    writeLineDirect(f, text);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void writeLineDirect(File f, String text) throws Exception {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        long now = System.currentTimeMillis();
        // Check file length every second instead of on every line to avoid stat() storms.
        if (now - lastTrimCheckMs > 1000L) {
            lastTrimCheckMs = now;
            cachedFileLength = f.exists() ? f.length() : 0L;
        }
        byte[] bytes = (timeFormat.format(new Date(now)) + " " + text + "\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        // Account in UTF-8 bytes. The old char-count estimate also added the line twice and made
        // Chinese-heavy logs rotate long before reaching the advertised limit.
        if (cachedFileLength + bytes.length > MAX_STATUS_BYTES) {
            trim(f);
            cachedFileLength = f.length();
        }
        FileOutputStream fos = new FileOutputStream(f, true);
        try {
            fos.write(bytes);
        } finally {
            fos.close();
        }
        cachedFileLength += bytes.length;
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
        ensureWriterStarted();
        // Non-blocking enqueue on caller thread; disk I/O happens on the dedicated daemon writer.
        if (!pendingLines.offer(text)) {
            droppedStatusLines.incrementAndGet();
        }
    }

    private static void trim(File f) {
        try {
            byte[] all = java.nio.file.Files.readAllBytes(f.toPath());
            int start = Math.max(0, all.length - KEEP_STATUS_BYTES);
            // Never begin in the middle of a UTF-8 code point.
            while (start < all.length && (all[start] & 0xc0) == 0x80) start++;
            int newline = start;
            while (newline < all.length && all[newline] != '\n') newline++;
            if (newline < all.length) start = newline + 1;
            byte[] marker = ("... older lines dropped (file exceeded "
                    + (MAX_STATUS_BYTES / 1024) + " KB) ...\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] kept = new byte[marker.length + all.length - start];
            System.arraycopy(marker, 0, kept, 0, marker.length);
            System.arraycopy(all, start, kept, marker.length, all.length - start);
            java.nio.file.Files.write(f.toPath(), kept);
        } catch (Throwable ignored) {
            // 无法裁剪时保留原文件；下次追加继续受限。
        }
    }
}
