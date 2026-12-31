package com.dtou.nonroot;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 免 Root 网络层广告判定规则（白名单绝对优先，绝不错杀正片与基础调度）。
 *
 * 规则来源（三者合并）：
 * 1. assets/blocklist-base.txt：内置基础广告域名（字节穿山甲/GDT/开屏广告域）。
 * 2. assets/blocklist-extended.txt：可选增强广告域名表（受「深度防绕过过滤」开关控制）。
 *    加载时会剔除 bytedance.com 等基础设施父域，避免误杀 tnc 网络调度。
 * 3. 代码内置精确标签规则：专门覆盖字节系的广告子域与广告图片 CDN（如 ads3-normal-*.zijieapi.com、
 *    p3-ad-sign.byteimg.com），同时放行同主域下的业务接口（如 api.fqnovel.com、i.snssdk.com）。
 *
 * 判定顺序：视频CDN/基础设施绝对放行 -> 字节业务主域内的精确广告标签 -> 独立广告后缀 -> 外部规则表后缀。
 */
public final class AdBlockRules {

    private static volatile DomainFilter baseFilter;
    private static volatile DomainFilter extendedFilter;
    private static volatile int loadedRuleCount;
    private static volatile boolean rulesInitialized;
    private static final Object LOAD_LOCK = new Object();

    /** 基础设施/网络调度域名：外部规则表即使收录也一律豁免。 */
    private static final String[] INFRA_WHITELIST_SUFFIXES = {
            "bdurl.net",              // 字节 HTTPDNS（dig.bdurl.net），正片解析也依赖它
            "bytedanceapi.com",       // vod-urls.bytedanceapi.com 视频地址接口等
            "bytednsdoc.com",         // 静态资源/配置
            "bytegecko.com",          // Lynx 离线包资源 CDN
            "toutiaoapi.com",         // 视频地址接口
            "connectivitycheck.gstatic.com",
            "connectivitycheck.android.com",
            "clients3.google.com",
            "captive.apple.com",
            "wifi.vivo.com.cn",
            "connect.rom.miui.com",
            "connectivitycheck.platform.hicloud.com",
    };

    /** 正片业务主域：默认放行，仅拦截明确命中的广告标签（ad/ads/adx/pangolin）。 */
    private static final String[] BUSINESS_ROOTS = {
            "fqnovel.com",
            "fqnovelpic.com",
            "fqnovelstatic.com",
            "novelfm.com",
            "dragonreader.com",
            "hongguoapp.com",
            "snssdk.com",
            "zijieapi.com",
            "isnssdk.com",
            "sgsnssdk.com",
            "byteimg.com",
            "pstatp.com",
    };

    /** 视频 CDN 根域：任何子域全部直接放行（包括外部列表匹配也豁免）。 */
    private static final String[] VIDEO_CDN_ROOTS = {
            "qznovelvod.com",
            "douyinvod.com",
            "toutiaovod.com",
            "volcvideo.com",
            "volccdn.com",
            "volces.com",
    };

    /** 明确属于独立广告平台的域名后缀（不依赖外部规则文件也生效）。 */
    private static final String[] AD_DOMAIN_SUFFIXES = {
            "pglstatp-toutiao.com",
            "pglstatp.com",
            "i18n-pglstatp.com",
            "pangle.io",
            "pangle-b.io",
            "pangle-ads.com",
            "pangolin-sdk-toutiao.com",
            "pangolin-sdk-toutiao-b.com",
            "pangolin-sdk-toutiao1.com",
            "pangolin-sdk-toutiao2.com",
            "pangolin-sdk-toutiao3.com",
            "pangolin-sdk-toutiao4.com",
            "tiktokpangle.us",
            "tiktokpangle-b.us",
            "tiktokpangle-cdn-us.com",
            "ad.oceanengine.com",
            "ads.oceanengine.com",
            "leads.oceanengine.com",
            "clue.oceanengine.com",
            "clue.zijieapi.com",
            "e.qq.com",
            "gdt.qq.com",
            "ad.qq.com",
            "ads.qq.com",
            "adsmind.gdtimg.com",
            "adsmind1.gdtimg.com",
            "adsmind2.gdtimg.com",
            "adsmind3.gdtimg.com",
            "qzs.gdtimg.com",
            "pgdt.ugdtimg.com",
            "mobads.baidu.com",
            "cpro.baidu.com",
            "adscdn.baidu.com",
            "baidu-adx.com",
            "e.ad.qiyi.com",
            "umengads.com",
            "ad.umeng.com",
            "ads.mob.com",
            "sdk.adxmi.com",
            "adx.adsdaq.com",
            "sax.sina.com.cn",
            "ad.xiaomi.com",
            "adx.oppo.com",
            "ads.oppomobile.com",
            "ads.heytapmobi.com",
    };

    private AdBlockRules() {
    }

    /** 从 APK assets 加载基础/增强规则表，可重复调用（切换深度过滤开关后重载）。 */
    public static void init(Context context, boolean enhanced) {
        synchronized (LOAD_LOCK) {
            DomainFilter base = loadAssetFilter(context, "blocklist-base.txt");
            DomainFilter ext = enhanced
                    ? loadAssetFilter(context, "blocklist-extended.txt") : null;
            baseFilter = base;
            extendedFilter = ext;
            loadedRuleCount = (base != null ? base.size() : 0)
                    + (ext != null ? ext.size() : 0)
                    + AD_DOMAIN_SUFFIXES.length + 18;
            rulesInitialized = true;
        }
    }

    private static DomainFilter loadAssetFilter(Context context, String assetName) {
        Set<String> clean = new HashSet<>();
        try (InputStream raw = context.getAssets().open(assetName);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String s = line.trim().toLowerCase(Locale.ROOT);
                if (s.isEmpty() || s.startsWith("#") || s.startsWith("!")) continue;
                if (s.startsWith("||")) s = s.substring(2);
                if (s.endsWith("^")) s = s.substring(0, s.length() - 1);
                int space = s.indexOf(' ');
                if (space > 0) continue; // 跳过非纯域名的复杂规则
                while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
                if (!s.contains(".") || s.indexOf('*') >= 0 || s.indexOf('/') >= 0) continue;
                // 剔除字节基础设施父域（防止 tnc 网络配置下发被误杀）
                if ("bytedance.com".equals(s) || "bytedance.net".equals(s)) continue;
                if (isInfraWhitelisted(s)) continue;
                clean.add(s);
            }
        } catch (Throwable t) {
            android.util.Log.w("JingYueRules", "load asset failed: " + assetName + " " + t);
        }
        return DomainFilter.fromLines(clean);
    }

    public static int getLoadedRuleCount() {
        return loadedRuleCount;
    }

    public static boolean isRulesInitialized() {
        return rulesInitialized;
    }

    /** 判断域名是否命中广告（含白名单豁免逻辑）。 */
    public static boolean isBlockedDomain(String host) {
        if (host == null) return false;
        String h = normalize(host);
        if (h.isEmpty()) return false;

        // 1. 视频 CDN 与基础设施域名：绝对放行
        for (String cdn : VIDEO_CDN_ROOTS) {
            if (isUnderDomain(h, cdn)) return false;
        }
        if (isInfraWhitelisted(h)) return false;
        if (isSafeTncHost(h)) return false;

        // 2. 字节业务主域内的精确广告子域标签（ad / ads3-* / adx / pangolin*）
        for (String root : BUSINESS_ROOTS) {
            if (isUnderDomain(h, root)) {
                return isBusinessAdSubdomain(h, root);
            }
        }

        // 3. 明确的独立广告域后缀
        for (String suffix : AD_DOMAIN_SUFFIXES) {
            if (isUnderDomain(h, suffix)) return true;
        }

        // 4. 外部规则表（基础 + 可选增强）后缀匹配
        DomainFilter base = baseFilter;
        if (base != null && base.isBlocked(h)) return true;
        DomainFilter ext = extendedFilter;
        return ext != null && ext.isBlocked(h);
    }

    /** 正片/主站白名单判断（外部规则表不得拦截这些域名）。 */
    public static boolean isWhitelisted(String host) {
        if (host == null) return false;
        String h = normalize(host);
        if (isInfraWhitelisted(h) || isSafeTncHost(h)) return true;
        for (String cdn : VIDEO_CDN_ROOTS) {
            if (isUnderDomain(h, cdn)) return true;
        }
        for (String root : BUSINESS_ROOTS) {
            if (isUnderDomain(h, root)) return !isBusinessAdSubdomain(h, root);
        }
        return false;
    }

    /** 针对明文 HTTP 请求进一步检查 URL 路径（HTTPS 无法看路径，只查域名）。 */
    public static boolean isBlockedHttpPath(String host, String path) {
        if (isBlockedDomain(host)) return true;
        if (host == null || path == null) return false;
        String h = normalize(host);
        String p = path.toLowerCase(Locale.ROOT);

        // 关闭个性化广告开关等用户设置接口必须放行
        if (p.startsWith("/api/ad/personality_switch")) return false;

        if (isUnderDomain(h, "zijieapi.com") || isUnderDomain(h, "snssdk.com")
                || isUnderDomain(h, "isnssdk.com") || isUnderDomain(h, "fqnovel.com")) {
            if (p.startsWith("/api/ad/") || p.startsWith("/service/14/app_ad/")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBusinessAdSubdomain(String h, String root) {
        if (h.equals(root)) return false;
        String label = firstLabel(h, root);
        if (label.isEmpty()) return false;
        // 图片 CDN 广告签名桶：p3-ad-sign / p1-ads 等（保护 p3-novel-sign / p1-reading / p3-piu）
        if ("byteimg.com".equals(root) || "pstatp.com".equals(root)) {
            return isImageAdLabel(label);
        }
        if ("fqnovelpic.com".equals(root) || "fqnovelstatic.com".equals(root)) {
            return false;
        }
        if (label.startsWith("pangolin")) return true;
        return isAdLabel(label);
    }

    private static boolean isAdLabel(String label) {
        if (label.equals("ad") || label.equals("ads") || label.equals("adx")) return true;
        if (label.matches("^ads?\\d+([-.].*)?$")) return true;
        if (label.matches("^adx([-.].*)?$")) return true;
        return false;
    }

    private static boolean isImageAdLabel(String label) {
        if (label.startsWith("novel") || label.startsWith("reading") || label.startsWith("piu")) {
            return false;
        }
        return label.matches("^(p\\d+-)?ads?(-sign)?$");
    }

    private static boolean isInfraWhitelisted(String h) {
        for (String suffix : INFRA_WHITELIST_SUFFIXES) {
            if (isUnderDomain(h, suffix)) return true;
        }
        return false;
    }

    /** 字节 TNC 网络调度域（tnc3-alisc1.bytedance.com / tnc16-*.isnssdk.com 等），封了会导致正片网络异常。 */
    private static boolean isSafeTncHost(String h) {
        if (!h.endsWith(".bytedance.com") && !h.endsWith(".isnssdk.com")
                && !h.endsWith(".snssdk.com") && !h.endsWith(".zijieapi.com")) {
            return false;
        }
        return h.startsWith("tnc");
    }

    private static String normalize(String host) {
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[")) {
            int end = h.indexOf(']');
            if (end > 0) h = h.substring(1, end);
        }
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        int colon = h.lastIndexOf(':');
        if (colon > 0 && h.indexOf(':') == colon) h = h.substring(0, colon);
        return h;
    }

    private static boolean isUnderDomain(String h, String domain) {
        return h.equals(domain) || h.endsWith("." + domain);
    }

    private static String firstLabel(String h, String rootDomain) {
        if (h.equals(rootDomain)) return "";
        String prefix = h.substring(0, h.length() - rootDomain.length() - 1);
        int dot = prefix.indexOf('.');
        return dot >= 0 ? prefix.substring(0, dot) : prefix;
    }
}
