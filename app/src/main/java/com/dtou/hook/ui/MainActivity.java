package com.dtou.hook.ui;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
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

/**
 * Dtou 静阅模块界面：模块状态、作用域应用安装情况、功能开关、日志排查说明。
 * 全部代码构建视图，不依赖 AndroidX。
 */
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

    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(Settings.PREFS_NAME, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BG);
        scroll.setFillViewport(true);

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
        hint.setText("使用步骤：在 LSPosed 管理器中启用「Dtou 静阅」→ 确认上面的作用域已勾选 → 强制停止目标应用后重新打开。"
                + "开关默认全部开启，修改后需重启目标应用生效。这里的「已安装」只表示手机装没装对应 App，"
                + "模块有没有生效请以 LSPosed 管理器为准。");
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
        Intent intent = lsposedLaunchIntent();
        if (intent == null) {
            Toast.makeText(this, "未找到 LSPosed 管理器，请手动打开", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "打开失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 先走标准启动入口；部分 LSPosed 版本隐藏了 launcher 入口，再尝试显式组件。 */
    private Intent lsposedLaunchIntent() {
        PackageManager pm = getPackageManager();
        for (String pkg : new String[]{"org.lsposed.manager", "io.github.lsposed.manager"}) {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) return launch;
            Intent explicit = new Intent(Intent.ACTION_MAIN);
            explicit.addCategory(Intent.CATEGORY_LAUNCHER);
            explicit.setComponent(new ComponentName(pkg, pkg + ".ui.activity.MainActivity"));
            if (pm.resolveActivity(explicit, 0) != null) return explicit;
        }
        return null;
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
        String version = "1.0.0";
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
