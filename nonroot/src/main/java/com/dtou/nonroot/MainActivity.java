package com.dtou.nonroot;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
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
    private String lastStatusText = "";
    private String lastDetailText = "";
    private String lastToggleText = "";
    private int lastToggleColor = 0;
    private String lastStatsText = "";
    private String lastRecentText = "";
    private String lastSkipStatusText = "";
    private String lastSkipButtonText = "";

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
        AdSkipAccessibilityService.isEnabledInSettings(this);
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
        // Android 15 (targetSdk 35) draws app content edge-to-edge. Keep the scroll
        // content clear of status/navigation bars on every supported OS version.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        scroll.requestApplyInsets();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        root.addView(text("Dtou 静阅", 29, COLOR_TEXT, true));
        TextView subtitle = text("免 Root · 深度广告拦截 + 零感自动看护", 15, COLOR_PRIMARY, true);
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
                "首次开启允许 VPN 授权即可。顶部出现钥匙/VPN 图标表示过滤正在工作；它只接管红果/番茄的流量，不影响微信等其他 App。",
                13, COLOR_SUBTEXT, false);
        firstTip.setLineSpacing(0, 1.18f);
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tipLp.topMargin = dp(10);
        root.addView(firstTip, tipLp);

        LinearLayout statsCard = card();
        statsCard.addView(text("实时拦截统计", 17, COLOR_TEXT, true));
        statsView = text("已拦截广告请求 0 次", 14, COLOR_TEXT, true);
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
        enhancedCard.addView(text("过滤模式", 17, COLOR_TEXT, true));
        enhancedSwitch = new Switch(this);
        enhancedSwitch.setAllCaps(false);
        enhancedSwitch.setText("深度防绕过过滤（推荐常开）");
        enhancedSwitch.setTextSize(15);
        enhancedSwitch.setTextColor(COLOR_TEXT);
        enhancedSwitch.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        switchLp.topMargin = dp(8);
        enhancedCard.addView(enhancedSwitch, switchLp);
        enhancedCard.addView(sectionBody(
                "只接管红果/番茄 App 的网络流量（不影响微信等其他应用），同时拦截广告域名请求和 TLS 广告直连（SNI 嗅探）。\n\n"
                        + "正片视频 CDN 与主站接口已内置白名单保护，优先保障视频秒开和流畅播放。"));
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
        autoSkip.addView(text("零感广告看护（强烈建议开启）", 17, COLOR_TEXT, true));
        skipStatusView = text("自动看护未开启", 14, COLOR_IDLE, true);
        LinearLayout.LayoutParams skipStatusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        skipStatusLp.topMargin = dp(10);
        autoSkip.addView(skipStatusView, skipStatusLp);
        autoSkip.addView(sectionBody(
                "双重保险：网络层没拦掉的站内广告，由看护引擎处理——上滑广告立即划走、倒计时广告卡点立即划走、"
                        + "开屏广告优先点「跳过」（被拦截成黑屏无跳过页时 1.2 秒内自动返回进正片）、广告落地页自动退回、"
                        + "误跳浏览器或商店时秒退回红果继续播放。\n\n"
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
        how.addView(text("三层防护协同工作", 17, COLOR_TEXT, true));
        how.addView(sectionBody(
                "• 第 1 层（广告源头拦截）：拦截穿山甲/字节广告域和 SNI 广告直连\n"
                        + "• 第 2 层（正片高速白名单）：qznovelvod 视频流与主站全速直通\n"
                        + "• 第 3 层（界面零感看护）：漏网广告立即上滑/点跳过/秒退回"));
        addCard(root, how, dp(14));

        LinearLayout limits = card();
        limits.addView(text("如实说明（免 Root 边界）", 17, COLOR_TEXT, true));
        limits.addView(sectionBody(
                "免 Root 不修改红果 App 本身，无法做到 Root+LSPosed 那种“广告位根本不存在”的效果。\n\n"
                        + "• 广告请求大多在网络层就被掐掉，不会出现在播放队列\n"
                        + "• 少数红果服务端直接下发的广告，会在出现后瞬间被自动划走（你可能只瞥见半秒）\n"
                        + "• 用户自己主动点的「看广告领金币/解锁」激励入口默认保留原流程\n"
                        + "• 同一时间只能启用一个 VPN，使用前请关闭其他 VPN"));
        addCard(root, limits, dp(14));

        LinearLayout privacy = card();
        privacy.addView(text("网络与隐私", 17, COLOR_TEXT, true));
        privacy.addView(sectionBody(
                "未命中规则的 DNS 查询优先使用当前网络 DNS，失败时依次回退阿里 223.5.5.5 与腾讯 119.29.29.29。"
                        + "过滤不读取 HTTPS 内容，也不上传 DNS 日志；最近拦截只显示在本次应用内存中。"));
        addCard(root, privacy, dp(14));

        TextView footer = text("Dtou 静阅免 Root v" + currentVersionName()
                + " · 仅提供免 Root 可达能力", 12, COLOR_SUBTEXT, false);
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
        if (statusView != null) {
            if (running) {
                int activeRules = DtouVpnService.getActiveRuleCount();
                if (!"过滤运行中".equals(lastStatusText)) { statusView.setText("过滤运行中"); lastStatusText = "过滤运行中"; }
                statusView.setTextColor(COLOR_OK);
                String detail = "已加载 " + activeRules + " 条广告规则，正片视频白名单保护中。";
                if (!detail.equals(lastDetailText)) { detailView.setText(detail); lastDetailText = detail; }
                if (!"停止过滤".equals(lastToggleText)) { toggleButton.setText("停止过滤"); lastToggleText = "停止过滤"; }
                if (lastToggleColor != 0xffd34a4a) { toggleButton.setBackground(buttonBackground(0xffd34a4a)); lastToggleColor = 0xffd34a4a; }
            } else {
                if (!"过滤未开启".equals(lastStatusText)) { statusView.setText("过滤未开启"); lastStatusText = "过滤未开启"; }
                statusView.setTextColor(COLOR_IDLE);
                String detail = "点击下方按钮并允许 VPN 授权，开启广告源头拦截。";
                if (!detail.equals(lastDetailText)) { detailView.setText(detail); lastDetailText = detail; }
                if (!"开启过滤".equals(lastToggleText)) { toggleButton.setText("开启过滤"); lastToggleText = "开启过滤"; }
                if (lastToggleColor != COLOR_PRIMARY) { toggleButton.setBackground(buttonBackground(COLOR_PRIMARY)); lastToggleColor = COLOR_PRIMARY; }
            }
        }
        if (statsView != null) {
            String statsText = "已拦截广告连接 " + DtouVpnService.getBlockedQueries()
                    + " 次 · 放行正常连接 " + DtouVpnService.getAllowedQueries() + " 次";
            if (!statsText.equals(lastStatsText)) { statsView.setText(statsText); lastStatsText = statsText; }
            List<String> recent = DtouVpnService.getRecentBlocked();
            String recentText;
            if (recent.isEmpty()) {
                recentText = "最近拦截：暂无";
            } else {
                int count = Math.min(4, recent.size());
                StringBuilder value = new StringBuilder("最近拦截：");
                for (int i = 0; i < count; i++) {
                    if (i > 0) value.append("、");
                    value.append(recent.get(i));
                }
                recentText = value.toString();
            }
            if (!recentText.equals(lastRecentText)) { recentView.setText(recentText); lastRecentText = recentText; }
        }
        updateSkipUi();
    }

    private void updateSkipUi() {
        if (skipStatusView == null || skipButton == null) return;
        if (AdSkipAccessibilityService.isEnabledCached()) {
            String s = "看护运行中 · 上滑 " + AdSkipAccessibilityService.getSkipCount()
                    + " · 关/跳 " + (AdSkipAccessibilityService.getSplashSkipCount()
                            + AdSkipAccessibilityService.getCloseAdCount())
                    + " · 退回 " + AdSkipAccessibilityService.getBounceBackCount();
            if (!s.equals(lastSkipStatusText)) { skipStatusView.setText(s); lastSkipStatusText = s; }
            skipStatusView.setTextColor(COLOR_OK);
            if (!"已开启，打开系统无障碍设置".equals(lastSkipButtonText)) {
                skipButton.setText("已开启，打开系统无障碍设置");
                lastSkipButtonText = "已开启，打开系统无障碍设置";
            }
        } else {
            String s = "自动看护未开启（点此开启，效果翻倍）";
            if (!s.equals(lastSkipStatusText)) { skipStatusView.setText(s); lastSkipStatusText = s; }
            skipStatusView.setTextColor(COLOR_IDLE);
            if (!"开启无障碍看护（去设置）".equals(lastSkipButtonText)) {
                skipButton.setText("开启无障碍看护（去设置）");
                lastSkipButtonText = "开启无障碍看护（去设置）";
            }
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

    private String currentVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? "?" : info.versionName;
        } catch (Throwable ignored) {
            return "?";
        }
    }
}
