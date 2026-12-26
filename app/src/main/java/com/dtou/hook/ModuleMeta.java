package com.dtou.hook;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 从模块自己的 APK 里读 META-INF/xposed/module.prop，用于日志里自报版本。
 * 排查「装了但没效果」时，第一件事是确认进程里加载的模块构建版本。
 */
public final class ModuleMeta {

    private static final String ENTRY = "META-INF/xposed/module.prop";

    private ModuleMeta() {
    }

    public static String describe(String apkPath) {
        if (apkPath == null || apkPath.isEmpty()) {
            return "unknown (module APK path unavailable)";
        }
        try (ZipFile zf = new ZipFile(apkPath)) {
            ZipEntry entry = zf.getEntry(ENTRY);
            if (entry == null) return "unknown (" + ENTRY + " missing) apk=" + apkPath;
            Map<String, String> props = new HashMap<>();
            try (InputStream in = zf.getInputStream(entry)) {
                byte[] buf = new byte[4096];
                int n;
                StringBuilder sb = new StringBuilder();
                while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
                for (String line : sb.toString().split("\n")) {
                    int i = line.indexOf('=');
                    if (i > 0) {
                        props.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
                    }
                }
            }
            String version = props.containsKey("version") ? props.get("version") : "?";
            String code = props.containsKey("versionCode") ? props.get("versionCode") : "?";
            return version + " (versionCode=" + code + ") apk=" + apkPath;
        } catch (Throwable t) {
            return "unknown (" + t.getClass().getSimpleName() + ": " + t.getMessage()
                    + ") apk=" + apkPath;
        }
    }
}
