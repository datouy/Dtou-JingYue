package com.dtou.hook;

import java.io.File;

/**
 * 运行期调试开关：<宿主 dataDir>/cache/jingyue.flags，每行 key=1|0，支持 # 注释。
 *
 * 例如：
 *   adb shell "su -c 'echo audit.hits=1 > /data/data/com.dragon.read/cache/jingyue.flags'"
 *
 * 默认关闭审计，日志安静；打开后每条 hook 第一次被真实调用都会记一行。
 */
public final class Flags {

    /** 命中审计：每条 hook 被调用时写日志（前 3 次 + 每 200 次）。 */
    public static final String AUDIT_HITS = "audit.hits";
    /** 广告位观测：把出现过的广告位打一行日志（每个位置一次）。 */
    public static final String TRACE_POSITIONS = "trace.positions";

    private final File file;
    private volatile long loadedAt;
    private volatile java.util.Map<String, Boolean> values = java.util.Collections.emptyMap();

    public Flags(String hostDataDir) {
        this.file = hostDataDir == null ? null : new File(hostDataDir, "cache/jingyue.flags");
    }

    public boolean enabled(String key, boolean defaultValue) {
        long now = System.currentTimeMillis();
        if (now - loadedAt > 5000L || loadedAt == 0L) reload();
        Boolean v = values.get(key);
        return v != null ? v : defaultValue;
    }

    private synchronized void reload() {
        loadedAt = System.currentTimeMillis();
        File f = file;
        if (f == null || !f.exists()) {
            values = java.util.Collections.emptyMap();
            return;
        }
        try {
            java.util.Map<String, Boolean> map = new java.util.HashMap<>();
            java.nio.file.Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8)
                    .forEach(raw -> {
                        String line = raw;
                        int hash = line.indexOf('#');
                        if (hash >= 0) line = line.substring(0, hash);
                        line = line.trim();
                        int eq = line.indexOf('=');
                        if (eq <= 0) return;
                        String k = line.substring(0, eq).trim();
                        String v = line.substring(eq + 1).trim();
                        if (!k.isEmpty()) {
                            map.put(k, "1".equals(v) || "true".equalsIgnoreCase(v));
                        }
                    });
            values = java.util.Collections.unmodifiableMap(map);
        } catch (Throwable ignored) {
            values = java.util.Collections.emptyMap();
        }
    }
}
