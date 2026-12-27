package com.dtou.nonroot;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {

    private static final int REQUEST_VPN = 1001;
    private static final int REQUEST_NOTIFICATIONS = 1002;

    private static final int COLOR_BACKGROUND = 0xfff6f8fc;
    private static final int COLOR_CARD = 0xffffffff;
    private static final int COLOR_PRIMARY = 0xff2f6bff;
    private static final int COLOR_TEXT = 0xff172033;
    private static final int COLOR_SUBTEXT = 0xff63708a;
    private static final int COLOR_OK = 0xff12854a;
    private static final int COLOR_IDLE = 0xffc45c18;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private TextView statusView;
    private TextView detailView;
    private TextView statsView;
    private TextView recentView;
    private TextView skipStatusView;
    private Button toggleButton;
    private Button skipButton;
    private Switch enhancedSwitch;
    private boolean updatingSwitch;
    private int baseDomains;
    private int extendedDomains;

    private final Runnable periodicRefresh = new Runnable() {
        @Override
        public void run() {
            updateUi();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(DtouVpnService.PREFS_NAME, MODE_PRIVATE);
        baseDomains = countAsset("blocklist-base.txt");
        extendedDomains = countAsset("blocklist-extended.txt");
        getWindow().setStatusBarColor(COLOR_BACKGROUND);
        getWindow().setNavigationBarColor(COLOR_BACKGROUND);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        setContentView(buildContent());
        requestNotificationPermissionIfNeeded();
        updateUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(periodicRefresh);
        periodicRefresh.run();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(periodicRefresh);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private View buildContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(COLOR_BACKGROUND);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        root.addView(text("Dtou 静阅", 29, COLOR_TEXT, true));
        TextView subtitle = text("免 Root · 增强域名过滤 + 可选自动上滑", 15, COLOR_PRIMARY, true);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subtitleLp.topMargin = dp(4);
        root.addView(subtitle, subtitleLp);

        LinearLayout statusCard = card();
        statusView = text("过滤未开启", 20, COLOR_IDLE, true);
        statusCard.addView(statusView);
        detailView = text("", 13, COLOR_SUBTEXT, false);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = dp(8);
        statusCard.addView(detailView, detailLp);
        addCard(root, statusCard, dp(22));

        toggleButton = new Button(this);
        toggleButton.setAllCaps(false);
        toggleButton.setTextSize(17);
        toggleButton.setTextColor(0xffffffff);
        toggleButton.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        toggleButton.setStateListAnimator(null);
        toggleButton.setOnClickListener(v -> onToggleClicked());
        LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        buttonLp.topMargin = dp(18);
        root.addView(toggleButton, buttonLp);

        TextView firstTip = text(
                "首次开启时允许 Android 的 VPN 连接请求。状态栏出现 VPN 图标即表示过滤运行中；它只接管 DNS 规则涉及的本机查询。",
                13, COLOR_SUBTEXT, false);
        firstTip.setLineSpacing(0, 1.18f);
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tipLp.topMargin = dp(10);
        root.addView(firstTip, tipLp);

        LinearLayout statsCard = card();
        statsCard.addView(text("运行效果", 17, COLOR_TEXT, true));
        statsView = text("DNS 查询 0 次 · 已拦截 0 次", 14, COLOR_TEXT, true);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statsLp.topMargin = dp(10);
        statsCard.addView(statsView, statsLp);
        recentView = text("最近拦截：暂无", 13, COLOR_SUBTEXT, false);
        LinearLayout.LayoutParams recentLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        recentLp.topMargin = dp(6);
        statsCard.addView(recentView, recentLp);
        addCard(root, statsCard, dp(18));

        LinearLayout enhancedCard = card();
        enhancedCard.addView(text("规则强度", 17, COLOR_TEXT, true));
        enhancedSwitch = new Switch(this);
        enhancedSwitch.setAllCaps(false);
        enhancedSwitch.setText("启用增强规则（推荐）");
        enhancedSwitch.setTextSize(15);
        enhancedSwitch.setTextColor(COLOR_TEXT);
        enhancedSwitch.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        switchLp.topMargin = dp(8);
        enhancedCard.addView(enhancedSwitch, switchLp);
        enhancedCard.addView(sectionBody(
                "基础规则 " + baseDomains + " 条，专注番茄/红果常见广告域；增强规则额外 "
                        + extendedDomains + " 条，来自 AdGuard 移动/中文过滤列表，覆盖更多广告与跟踪域名。\n\n"
                        + "增强规则已默认开启。若遇到极少数 App 无法登录或加载，请先关闭增强规则；不需要卸载。"));
        updatingSwitch = true;
        enhancedSwitch.setChecked(prefs.getBoolean(DtouVpnService.PREF_ENHANCED, true));
        updatingSwitch = false;
        enhancedSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            if (updatingSwitch) return;
            prefs.edit().putBoolean(DtouVpnService.PREF_ENHANCED, checked).apply();
            if (DtouVpnService.isRunning()) {
                startService(new Intent(this, DtouVpnService.class)
                        .setAction(DtouVpnService.ACTION_RELOAD));
            }
            handler.postDelayed(this::updateUi, 400L);
        });
        addCard(root, enhancedCard, dp(14));

        LinearLayout autoSkip = card();
        autoSkip.addView(text("红果广告页自动上滑（可选辅助）", 17, COLOR_TEXT, true));
        skipStatusView = text("自动跳过未开启", 14, COLOR_IDLE, true);
        LinearLayout.LayoutParams skipStatusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        skipStatusLp.topMargin = dp(10);
        autoSkip.addView(skipStatusView, skipStatusLp);
        autoSkip.addView(sectionBody(
                "这一步只作为免 Root 的补充：红果短剧的站内广告出现后，识别「上滑继续观看短剧」或倒计时文案，"
                        + "在允许上滑后自动执行手势。它不能像 LSPosed 那样阻止广告创建，也不会截图或读取其他应用。\n\n"
                        + "需要手动开启一次系统无障碍权限。Android 13+ 若开关灰色，请先在应用信息右上角允许「受限设置」。"));
        skipButton = new Button(this);
        skipButton.setAllCaps(false);
        skipButton.setTextSize(15);
        skipButton.setTextColor(0xffffffff);
        skipButton.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        skipButton.setStateListAnimator(null);
        skipButton.setBackground(buttonBackground(COLOR_PRIMARY));
        skipButton.setOnClickListener(v -> openAccessibilitySettings());
        LinearLayout.LayoutParams skipButtonLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        skipButtonLp.topMargin = dp(13);
        autoSkip.addView(skipButton, skipButtonLp);
        addCard(root, autoSkip, dp(14));

        LinearLayout how = card();
        how.addView(text("它会做什么", 17, COLOR_TEXT, true));
        how.addView(sectionBody(
                "• 在本机建立只处理 DNS 的 VPN 分流\n"
                        + "• 显示实际 DNS 查询数和拦截次数\n"
                        + "• 放行正常域名，拦截独立广告/跟踪域名\n"
                        + "• 不把普通上网流量转发给外部 VPN 服务器"));
        addCard(root, how, dp(14));

        LinearLayout limits = card();
        limits.addView(text("能力边界", 17, COLOR_TEXT, true));
        limits.addView(sectionBody(
                "免 Root 方案无法可靠移除宿主自营推荐和主业务接口下发的站内广告。\n\n"
                        + "• 「红果优选 / 剧同款好物」等商品卡通常仍会显示\n"
                        + "• 主业务接口下发的广告需要 root + LSPosed 才能渲染前拦截\n"
                        + "• 自动上滑需广告先出现，因此不是完全无感\n"
                        + "• 浏览器 DoH、系统私人 DNS、DNS-over-TCP 可能绕过或失败\n"
                        + "• 如登录、图片、选集或播放异常，请关闭过滤或增强规则"));
        addCard(root, limits, dp(14));

        LinearLayout privacy = card();
        privacy.addView(text("网络与隐私", 17, COLOR_TEXT, true));
        privacy.addView(sectionBody(
                "未命中规则的 DNS 查询转发到阿里公共 DNS 223.5.5.5，失败时回退腾讯公共 DNS 119.29.29.29。"
                        + "过滤不读取 HTTPS 内容，也不上传 DNS 日志；最近拦截只显示在本次应用内存中。"));
        addCard(root, privacy, dp(14));

        TextView footer = text("Dtou 静阅免 Root v1.0.4 · 仅提供免 Root 可达能力", 12, COLOR_SUBTEXT, false);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = dp(22);
        root.addView(footer, footerLp);
        return scroll;
    }

    private TextView sectionBody(String value) {
        TextView body = text(value, 14, COLOR_SUBTEXT, false);
        body.setLineSpacing(0, 1.22f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        body.setLayoutParams(lp);
        return body;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(17), dp(18), dp(18));
        GradientDrawable background = new GradientDrawable();
        background.setColor(COLOR_CARD);
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), 0xffe8edf6);
        card.setBackground(background);
        return card;
    }

    private void addCard(LinearLayout root, LinearLayout card, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        root.addView(card, lp);
    }

    private void updateUi() {
        boolean running = DtouVpnService.isRunning();
        boolean enhanced = prefs.getBoolean(DtouVpnService.PREF_ENHANCED, true);
        int expectedRules = baseDomains + (enhanced ? extendedDomains : 0);
        if (statusView != null) {
            if (running) {
                int activeRules = DtouVpnService.getActiveRuleCount();
                statusView.setText("过滤运行中");
                statusView.setTextColor(COLOR_OK);
                detailView.setText("已加载 " + activeRules + " 条域名规则；增强规则"
                        + (enhanced ? "已开启" : "已关闭") + "。");
                toggleButton.setText("停止过滤");
                toggleButton.setBackground(buttonBackground(0xffd34a4a));
            } else {
                statusView.setText("过滤未开启");
                statusView.setTextColor(COLOR_IDLE);
                detailView.setText("点击下方按钮并允许 VPN 授权。当前配置将加载 "
                        + expectedRules + " 条域名规则。");
                toggleButton.setText("开启过滤");
                toggleButton.setBackground(buttonBackground(COLOR_PRIMARY));
            }
        }
        if (statsView != null) {
            statsView.setText("DNS 查询 " + DtouVpnService.getTotalQueries()
                    + " 次 · 已拦截 " + DtouVpnService.getBlockedQueries() + " 次");
            List<String> recent = DtouVpnService.getRecentBlocked();
            if (recent.isEmpty()) {
                recentView.setText("最近拦截：暂无");
            } else {
                int count = Math.min(4, recent.size());
                StringBuilder value = new StringBuilder("最近拦截：");
                for (int i = 0; i < count; i++) {
                    if (i > 0) value.append("、");
                    value.append(recent.get(i));
                }
                recentView.setText(value);
            }
        }
        updateSkipUi();
    }

    private void updateSkipUi() {
        if (skipStatusView == null || skipButton == null) return;
        if (AdSkipAccessibilityService.isEnabled()) {
            skipStatusView.setText("自动跳过已开启 · 已自动上滑 "
                    + AdSkipAccessibilityService.getSkipCount() + " 次");
            skipStatusView.setTextColor(COLOR_OK);
            skipButton.setText("已开启，打开系统无障碍设置");
        } else {
            skipStatusView.setText("自动跳过未开启（可选，需系统无障碍授权）");
            skipStatusView.setTextColor(COLOR_IDLE);
            skipButton.setText("开启自动上滑（去无障碍设置）");
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable ignored) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignoredAgain) {
            }
        }
    }

    private GradientDrawable buttonBackground(int color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(14));
        return background;
    }

    private void onToggleClicked() {
        if (DtouVpnService.isRunning()) {
            startService(new Intent(this, DtouVpnService.class)
                    .setAction(DtouVpnService.ACTION_STOP));
            handler.postDelayed(this::updateUi, 250L);
            return;
        }
        Intent consent = VpnService.prepare(this);
        if (consent != null) {
            startActivityForResult(consent, REQUEST_VPN);
        } else {
            startFilterService();
        }
    }

    private void startFilterService() {
        startForegroundService(new Intent(this, DtouVpnService.class));
        handler.postDelayed(this::updateUi, 350L);
        handler.postDelayed(this::updateUi, 1200L);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VPN && resultCode == RESULT_OK) {
            startFilterService();
        } else {
            updateUi();
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private int countAsset(String name) {
        List<String> lines = new ArrayList<>();
        try (InputStream raw = getAssets().open(name);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) lines.add(line);
        } catch (Throwable ignored) {
            return 0;
        }
        return DomainFilter.fromLines(lines).size();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
