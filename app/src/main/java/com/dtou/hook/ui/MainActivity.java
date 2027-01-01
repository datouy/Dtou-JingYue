package com.dtou.hook.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.dtou.hook.Settings;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Dtou 静阅模块界面：模块状态、作用域应用安装情况、功能开关、日志排查说明。
 * 全部代码构建视图，不依赖 AndroidX。
 */
@SuppressLint("SetTextI18n") // Chinese-only, programmatic UI; literals are intentional.
public final class MainActivity extends Activity {

    private static final int COLOR_BG = 0xFFF4F6FB;
    private static final int COLOR_CARD = 0xFFFFFFFF;
    private static final int COLOR_STROKE = 0xFFE4E9F2;
    private static final int COLOR_TITLE = 0xFF111827;
    private static final int COLOR_TEXT = 0xFF4B5563;
    private static final int COLOR_SUBTLE = 0xFF8A94A6;
    private static final int COLOR_ACCENT = 0xFF2F6BFF;
    private static final int COLOR_GREEN = 0xFF12A150;

    private static final String[][] APPS = {
            {"番茄免费小说", "com.dragon.read"},
            {"番茄畅听", "com.xs.fm"},
            {"红果免费短剧", "com.phoenix.read"},
            {"红果免费漫剧", "com.kylin.read"},
    };

    /** 官方 LSPosed、社区分支以及 Vector 独立安装包的常见包名。 */
    private static final String[] MANAGER_PACKAGES = {
            "org.lsposed.manager",
            "io.github.lsposed.manager",
            "org.matrix.vector.manager",
            "org.lsposed.manager.debug",
    };

    /** Vector / JingMatrix 分支的寄生式管理器：管理器注入在 com.android.shell 中，靠这个 category 唤起。 */
    private static final String[] VECTOR_CATEGORIES = {
            "org.matrix.vector.manager.LAUNCH_MANAGER",
            "org.lsposed.manager.LAUNCH_MANAGER",
            "io.github.lsposed.manager.LAUNCH_MANAGER",
    };
    private static final String VECTOR_HOST = "com.android.shell";
    private static final String PREF_AUTO_OPENED_VERSION = "manager_auto_opened_version";

    private SharedPreferences prefs;
    private volatile boolean rootLaunchRunning;
    private final Handler lifecycleHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoOpenManagerTask = () -> {
        if (!isFinishing() && !isDestroyed()) openLsposed();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(Settings.PREFS_NAME, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);
        // targetSdk 35 enforces edge-to-edge on Android 15. Apply system-bar insets so
        // the title and last cards never sit underneath the status/navigation bars.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        scroll.requestApplyInsets();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildHeader(root);
        buildStatusCard(root);
        buildToggles(root);
        buildLogCard(root);
        buildFooter(root);

        setContentView(scroll);
        maybeAutoOpenManager();
    }

    @Override
    protected void onDestroy() {
        lifecycleHandler.removeCallbacks(autoOpenManagerTask);
        super.onDestroy();
    }

    /** 首次安装或升级后自动尝试打开管理器；之后仍可随时点按钮打开。 */
    private void maybeAutoOpenManager() {
        String tag = "unknown";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            long code = android.os.Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : pi.versionCode;
            tag = pi.versionName + ":" + code;
        } catch (Throwable ignored) {
        }
        if (tag.equals(prefs.getString(PREF_AUTO_OPENED_VERSION, ""))) return;
        prefs.edit().putString(PREF_AUTO_OPENED_VERSION, tag).apply();
        lifecycleHandler.postDelayed(autoOpenManagerTask, 500);
    }

    // ───────────────────────── Header ─────────────────────────

    private void buildHeader(LinearLayout root) {
        TextView title = new TextView(this);
        title.setText("Dtou 静阅");
        title.setTextSize(34);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(COLOR_TITLE);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("番茄小说 · 番茄畅听 · 红果短剧 · 红果漫剧 去广告");
        subtitle.setTextSize(14);
        subtitle.setTextColor(COLOR_TEXT);
        subtitle.setPadding(0, dp(4), 0, dp(16));
        root.addView(subtitle);
    }

    // ───────────────────────── 状态卡片 ─────────────────────────

    private void buildStatusCard(LinearLayout root) {
        LinearLayout card = card();

        TextView head = new TextView(this);
        head.setText("LSPosed 模块 · Modern API 102");
        head.setTextSize(16);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(COLOR_TITLE);
        card.addView(head);

        TextView scope = new TextView(this);
        scope.setText("作用域：com.dragon.read · com.xs.fm · com.phoenix.read · com.kylin.read");
        scope.setTextSize(12);
        scope.setTextColor(COLOR_SUBTLE);
        scope.setPadding(0, dp(4), 0, dp(12));
        card.addView(scope);

        for (String[] app : APPS) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView name = new TextView(this);
            name.setText(app[0]);
            name.setTextSize(15);
            name.setTextColor(COLOR_TITLE);
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            boolean installed = isInstalled(app[1]);
            TextView state = new TextView(this);
            state.setText(installed ? "已安装" : "未安装");
            state.setTextSize(13);
            state.setTextColor(installed ? COLOR_GREEN : COLOR_SUBTLE);
            row.addView(state);

            card.addView(row);
        }

        TextView hint = new TextView(this);
        hint.setText("首次打开会自动尝试进入 LSPosed / Vector 管理器（需要 root 授权时请允许），也可以随时点下面的按钮。"
                + "在管理器中启用「Dtou 静阅」→ 确认上面的作用域已勾选 → 强制停止目标应用后重新打开。"
                + "开关默认全部开启，修改后需重启目标应用生效。这里的「已安装」只表示手机装没装对应 App，"
                + "模块有没有生效请以管理器为准。");
        hint.setTextSize(12);
        hint.setTextColor(COLOR_TEXT);
        hint.setLineSpacing(0, 1.25f);
        hint.setPadding(0, dp(12), 0, dp(12));
        card.addView(hint);

        Button open = new Button(this);
        open.setText("打开 LSPosed 管理器");
        open.setAllCaps(false);
        open.setTextColor(Color.WHITE);
        open.setTextSize(15);
        open.setBackground(rounded(COLOR_ACCENT, 0, 12));
        open.setOnClickListener(v -> openLsposed());
        card.addView(open, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        root.addView(card);
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openLsposed() {
        Intent installed = lsposedLaunchIntent();
        if (installed != null) {
            try {
                startActivity(installed);
                return;
            } catch (Throwable ignored) {
            }
        }
        // Vector / JingMatrix：管理器不安装成独立 App，而是寄生在 com.android.shell 里。
        Intent vector = vectorManagerIntent();
        if (vector != null) {
            try {
                startActivity(vector);
                return;
            } catch (Throwable ignored) {
                // 非导出 Activity，普通 App 直接启动会被系统拦截，交给 root 兜底。
            }
        }
        launchManagerViaRoot();
    }

    /** 先走标准启动入口；部分 LSPosed 版本隐藏了 launcher 入口，再尝试显式组件。 */
    private Intent lsposedLaunchIntent() {
        PackageManager pm = getPackageManager();
        for (String pkg : MANAGER_PACKAGES) {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                return launch;
            }
            for (String activity : new String[]{
                    ".ui.activity.MainActivity", ".ui.MainActivity", ".MainActivity"}) {
                Intent explicit = new Intent(Intent.ACTION_MAIN);
                explicit.addCategory(Intent.CATEGORY_LAUNCHER);
                explicit.setComponent(new ComponentName(pkg, pkg + activity));
                if (pm.resolveActivity(explicit, 0) != null) {
                    explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    return explicit;
                }
            }
        }
        return null;
    }

    /**
     * Vector 的寄生式管理器入口。Intent 形状与 Vector 自身的 ManagerService#getManagerIntent 一致：
     * 指向 com.android.shell 的一个 Activity，并带上 <managerPackage>.LAUNCH_MANAGER。
     * Vector 在 system_server 里拦截 resolveActivity，把这次启动重定向到管理器代码。
     */
    private Intent vectorManagerIntent() {
        PackageManager pm = getPackageManager();
        List<String> activities = vectorHostActivities(pm);
        for (String category : VECTOR_CATEGORIES) {
            for (String activity : activities) {
                Intent intent = new Intent(Intent.ACTION_MAIN);
                intent.setComponent(new ComponentName(VECTOR_HOST, activity));
                intent.addCategory(category);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (pm.resolveActivity(intent, 0) != null) return intent;
            }
        }
        return null;
    }

    private List<String> vectorHostActivities(PackageManager pm) {
        List<String> out = new ArrayList<>();
        try {
            PackageInfo info = pm.getPackageInfo(VECTOR_HOST, PackageManager.GET_ACTIVITIES);
            if (info.activities != null) {
                for (ActivityInfo ai : info.activities) {
                    if (ai != null && ai.name != null
                            && (ai.processName == null || VECTOR_HOST.equals(ai.processName))) {
                        if (!out.contains(ai.name)) out.add(ai.name);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 不同 Android 版本上 shell 的 Activity 列表可能被裁掉，保留 AOSP 里一直存在的两个兜底。
        for (String fallback : new String[]{
                VECTOR_HOST + ".BugreportWarningActivity",
                VECTOR_HOST + ".HeapDumpActivity"}) {
            if (!out.contains(fallback)) out.add(fallback);
        }
        return out;
    }

    /**
     * 管理器入口不在本 App 内，也无法被普通 App 启动（Vector 寄生在 shell 里、非导出）。
     * 设备已经有 root（LSPosed 的前提），用一次 su 让系统以 root 身份拉起管理器。
     */
    private void launchManagerViaRoot() {
        if (rootLaunchRunning) return;
        rootLaunchRunning = true;
        Toast.makeText(this, "正在通过 root 打开 LSPosed / Vector 管理器…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok = false;
            Process process = null;
            try {
                process = new ProcessBuilder("su", "-c", buildRootLaunchScript())
                        .redirectErrorStream(true).start();
                final Process launched = process;
                // Drain the pipe concurrently. Reading synchronously before waitFor made the
                // 45-second timeout ineffective when su waited for a prompt or never exited.
                Thread drain = new Thread(() -> {
                    try (InputStream output = launched.getInputStream()) {
                        byte[] buffer = new byte[1024];
                        while (output.read(buffer) >= 0) {
                            // Discard command output; the process exit status carries the result.
                        }
                    } catch (Throwable ignored) {
                    }
                }, "dtou-lsposed-output");
                drain.setDaemon(true);
                drain.start();
                ok = process.waitFor(45, TimeUnit.SECONDS) && process.exitValue() == 0;
            } catch (Throwable ignored) {
            } finally {
                if (process != null && process.isAlive()) process.destroyForcibly();
            }
            final boolean opened = ok;
            rootLaunchRunning = false;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!opened) {
                    Toast.makeText(MainActivity.this,
                            "未能自动打开：请下拉通知栏点 LSPosed / Vector 通知，或授予本应用 root 后重试",
                            Toast.LENGTH_LONG).show();
                }
            });
        }, "dtou-open-lsposed").start();
    }

    private String buildRootLaunchScript() {
        StringBuilder sb = new StringBuilder();
        List<String> activities = vectorHostActivities(getPackageManager());
        // Vector / JingMatrix 寄生式管理器（当前及历史包名/分类）。
        // 只在确实装了 Vector 模块时尝试：否则 root 启动非导出的 shell Activity 会误开
        // 系统「提交错误报告」界面，并挡住后面真正的管理器启动。
        sb.append("if [ -d /data/adb/modules/zygisk_vector ]; then\n");
        for (String category : VECTOR_CATEGORIES) {
            for (String activity : activities) {
                sb.append("  am start -a android.intent.action.MAIN -c ").append(category)
                        .append(" -n ").append(VECTOR_HOST).append('/').append(activity)
                        .append(" >/dev/null 2>&1 && exit 0\n");
            }
        }
        sb.append("fi\n");
        // 独立安装的 LSPosed / Vector 管理器（包括桌面图标被隐藏的情况）。
        for (String pkg : MANAGER_PACKAGES) {
            sb.append("pm path ").append(pkg).append(" >/dev/null 2>&1 && monkey -p ").append(pkg)
                    .append(" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 && exit 0\n");
            sb.append("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ")
                    .append(pkg).append('/').append(pkg).append(".ui.activity.MainActivity")
                    .append(" >/dev/null 2>&1 && exit 0\n");
            sb.append("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ")
                    .append(pkg).append('/').append(pkg).append(".ui.MainActivity")
                    .append(" >/dev/null 2>&1 && exit 0\n");
        }
        // 其他命名变体：在 root 可见的包列表里按关键字兜底。
        sb.append("for p in $(pm list packages 2>/dev/null | sed 's/^package://' | grep -Ei 'lsposed|matrix[.]vector'); do\n")
                .append("  monkey -p \"$p\" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 && exit 0\n")
                .append("done\n")
                .append("exit 1\n");
        return sb.toString();
    }

    // ───────────────────────── 功能开关 ─────────────────────────

    private void buildToggles(LinearLayout root) {
        TextView section = new TextView(this);
        section.setText("功能开关");
        section.setTextSize(17);
        section.setTypeface(Typeface.DEFAULT_BOLD);
        section.setTextColor(COLOR_TITLE);
        section.setPadding(dp(4), dp(22), 0, dp(10));
        root.addView(section);

        for (String[] toggle : Settings.TOGGLES) {
            final String key = toggle[0];
            LinearLayout card = card();

            Switch sw = new Switch(this);
            sw.setText(toggle[1]);
            sw.setTextSize(15);
            sw.setTextColor(COLOR_TITLE);
            sw.setChecked(prefs.getBoolean(key, true));
            sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
                prefs.edit().putBoolean(key, isChecked).apply();
                Toast.makeText(this, "已保存，重启目标应用后生效", Toast.LENGTH_SHORT).show();
            });
            card.addView(sw);

            TextView desc = new TextView(this);
            desc.setText(toggle[2]);
            desc.setTextSize(12);
            desc.setTextColor(COLOR_SUBTLE);
            desc.setLineSpacing(0, 1.2f);
            desc.setPadding(0, dp(2), 0, 0);
            card.addView(desc);

            root.addView(card);
        }
    }

    // ───────────────────────── 日志说明 ─────────────────────────

    private void buildLogCard(LinearLayout root) {
        TextView section = new TextView(this);
        section.setText("日志与排查");
        section.setTextSize(17);
        section.setTypeface(Typeface.DEFAULT_BOLD);
        section.setTextColor(COLOR_TITLE);
        section.setPadding(dp(4), dp(22), 0, dp(10));
        root.addView(section);

        LinearLayout card = card();

        TextView text = new TextView(this);
        text.setText("模块日志三路输出：\n"
                + "· LSPosed 日志（模块日志）\n"
                + "· logcat：adb logcat -s JingYue\n"
                + "· 宿主缓存：/data/data/<包名>/cache/jingyue.log\n\n"
                + "安装摘要：\n"
                + "adb shell su -c 'grep \"install summary\" /data/data/com.dragon.read/cache/jingyue.log'\n\n"
                + "命中审计（可选）：\n"
                + "adb shell su -c 'echo audit.hits=1 > /data/data/com.dragon.read/cache/jingyue.flags'\n"
                + "打开后每条 hook 被调用会写日志；删除该文件即关闭。\n\n"
                + "广告位观测（可选）：\n"
                + "echo trace.positions=1 写进同一个 jingyue.flags，可看到宿主实际查询过的广告位。");
        text.setTextSize(12);
        text.setTextColor(COLOR_TEXT);
        text.setTypeface(Typeface.MONOSPACE);
        text.setLineSpacing(0, 1.25f);
        card.addView(text);

        root.addView(card);
    }

    private void buildFooter(LinearLayout root) {
        TextView footer = new TextView(this);
        String version = "?";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = pi.versionName;
        } catch (Throwable ignored) {
        }
        footer.setText("Dtou 静阅 v" + version + " · LSPosed API 102 · MIT License");
        footer.setTextSize(12);
        footer.setTextColor(COLOR_SUBTLE);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(24), 0, 0);
        root.addView(footer);
    }

    // ───────────────────────── 视图工具 ─────────────────────────

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(rounded(COLOR_CARD, COLOR_STROKE, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
