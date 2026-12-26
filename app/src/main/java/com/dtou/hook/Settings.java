package com.dtou.hook;

import android.content.SharedPreferences;

import io.github.libxposed.api.XposedModule;

/**
 * 模块设置读取（模块 App 的 SharedPreferences「jingyue_settings」，通过框架远程偏好读取）。
 *
 * 所有开关默认开启；模块 App 的开关界面写入同名 SharedPreferences。
 * 开关在 hook 安装阶段读取一次，修改开关后请强制停止目标应用再打开。
 */
public final class Settings {

    public static final String PREFS_NAME = "jingyue_settings";

    /** 广告位总闸：checkAdAvailable 等广告位判定入口。 */
    public static final String AD_GATE = "enable_ad_gate";
    /** 阅读器 / 短剧内广告：阅读流、TopView、暂停、Banner、中插。 */
    public static final String READER_AD = "enable_reader_ad";
    /** 开屏 / 全屏广告。 */
    public static final String SPLASH_AD = "enable_splash_ad";
    /** 听书 / 音频广告。 */
    public static final String AUDIO_AD = "enable_audio_ad";
    /** Gson 解析出的广告 SDK 配置模型字段归零。 */
    public static final String SDK_CONFIG = "enable_sdk_config";
    /** 隐藏营销 / 推广入口与搜索页 AI 入口（纯界面净化）。 */
    public static final String UI_PURIFY = "enable_ui_purify";
    /** 红果推荐流 / 底部 tab 的 View 层净化。 */
    public static final String VIEW_PURIFY = "enable_view_purify";
    /** 番茄畅听专属规则。 */
    public static final String XSFM = "enable_xsfm";
    /** 番茄畅听：畅听时长 / 免广告时长客户端放行。 */
    public static final String LISTEN_TIME = "enable_listen_time";
    /** 广告权益（免广告资格）客户端放行。 */
    public static final String AD_ENTITLEMENT = "enable_ad_entitlement";

    /** 界面展示顺序（key → 标题 + 说明）。 */
    public static final String[][] TOGGLES = {
            {AD_GATE, "广告位总闸", "统一拦截被动广告位判定；宿主新增广告位默认拦截，用户主动激励位放行"},
            {READER_AD, "阅读器 / 短剧内广告", "阅读流广告行、TopView、暂停广告、Banner、短剧中插与贴片"},
            {SPLASH_AD, "开屏 / 全屏广告", "热启动开屏、全屏福利广告与开屏品牌 TopView"},
            {AUDIO_AD, "听书 / 音频广告", "听书信息流、章节贴片、歌页贴片容器、语音广告让路"},
            {SDK_CONFIG, "SDK 广告配置归零", "在 Gson 解析出广告设置模型后把中插 / 横屏 / 信息流开关置 false"},
            {UI_PURIFY, "营销 / 推广入口净化", "隐藏 VIP 入口、搜索页 AI 入口、激励礼物入口与红果底栏福利/商城 tab"},
            {VIEW_PURIFY, "红果 View 层净化", "隐藏红果推荐流中的广告 item（按资源 id 解析）"},
            {AD_ENTITLEMENT, "广告权益放行", "广告免广告资格判定返回 true（客户端侧）"},
            {XSFM, "番茄畅听专属规则", "畅听 AdConfigManager 广告位、Lynx 场景、解锁时长弹窗与语音广告让路"},
            {LISTEN_TIME, "畅听时长 / 免广告时长放行", "番茄畅听：剩余畅听时长与全天畅听特权字段放行"},
    };

    private final SharedPreferences prefs;
    private final ModuleLog log;
    private final boolean available;

    public Settings(XposedModule module, ModuleLog log) {
        this.log = log;
        SharedPreferences p = null;
        try {
            p = module.getRemotePreferences(PREFS_NAME);
        } catch (Throwable t) {
            log.warn("remote preferences unavailable: " + t);
        }
        this.prefs = p;
        this.available = p != null;
    }

    public boolean enabled(String key) {
        if (!available) return true;
        try {
            return prefs.getBoolean(key, true);
        } catch (Throwable t) {
            return true;
        }
    }

    public boolean available() {
        return available;
    }
}
