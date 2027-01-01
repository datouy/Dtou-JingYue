package com.dtou.nonroot;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 免 Root 网络层广告判定规则（白名单绝对优先，绝不错杀正片与基础调度）。
 *
 * 规则来源（三者合并）：
 * 1. assets/blocklist-base.txt：内置基础广告域名。
 * 2. assets/blocklist-extended.txt：可选增强广告域名表（受「深度防绕过过滤」开关控制）。
 * 3. 代码内置精确标签规则：专门覆盖字节系的广告子域与广告图片 CDN。
 *
 * 性能说明：
 * - 白名单 / 业务主域 / 内置广告后缀合并成一张常驻 CPU L1 缓存的小型哈希分类表，命中即短路返回；
 * - 外部 2,000+ 域名表使用带 Bloom 位图预筛的扁平哈希表过滤，正常域名一次位图判定即可排除；
 * - ASCII 热路径零字符串分配、零正则编译，业务标签判断使用纯字符扫描替代 String.matches。
 */
public final class AdBlockRules {

    private static volatile DomainFilter baseFilter;
    private static volatile DomainFilter extendedFilter;
    private static volatile DomainFilter externalFilter = DomainFilter.fromLines(
            java.util.Collections.<String>emptyList());
    private static volatile int loadedRuleCount;
    private static volatile boolean rulesInitialized;
    private static volatile boolean enhancedEnabled = true;
    private static final Object LOAD_LOCK = new Object();

    private static final int BIT_VIDEO_CDN = 1 << 0;
    private static final int BIT_INFRA = 1 << 1;
    private static final int BIT_AD_SUFFIX = 1 << 2;
    // Business tag is encoded in bits 8..15 of the metadata value (bit 30 is presence, non-zero means matched).
    private static final int TAG_SHIFT = 8;

    private static final int TAG_NORMAL = 1;          // 普通字节业务域：ad / ads / adx / pangolin*
    private static final int TAG_IMAGE = 2;           // byteimg.com / pstatp.com
    private static final int TAG_ALWAYS_ALLOW = 3;    // fqnovelpic.com / fqnovelstatic.com

    /** 基础设施/网络调度域名：外部规则表即使收录也一律豁免。 */
    private static final String[] INFRA_LIST = {
            "bdurl.net",
            "bytedanceapi.com",
            "bytednsdoc.com",
            "bytegecko.com",
            "toutiaoapi.com",
            "connectivitycheck.gstatic.com",
            "connectivitycheck.android.com",
            "clients3.google.com",
            "captive.apple.com",
            "wifi.vivo.com.cn",
            "connect.rom.miui.com",
            "connectivitycheck.platform.hicloud.com",
    };
    private static final DomainFilter INFRA_WHITELIST = DomainFilter.fromLines(Arrays.asList(INFRA_LIST));

    /** 正片业务主域。 */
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

    /** 视频 CDN 根域。 */
    private static final String[] VIDEO_CDN_LIST = {
            "qznovelvod.com",
            "douyinvod.com",
            "toutiaovod.com",
            "volcvideo.com",
            "volccdn.com",
            "volces.com",
    };

    /** 明确属于独立广告平台的域名后缀。 */
    private static final String[] AD_DOMAIN_SUFFIX_LIST = {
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

    private static final DomainFilter BUILTIN_FILTER = buildBuiltinFilter();
    private static final int STOP_MASK = BIT_VIDEO_CDN | BIT_INFRA | (0xff << TAG_SHIFT);

    /** Applies pre-cleaned rule sets and rebuilds the unified classification tree atomically. */
    static void applyFilters(Set<String> baseClean, Set<String> extClean, boolean enhanced) {
        synchronized (LOAD_LOCK) {
            baseFilter = DomainFilter.fromLines(baseClean);
            extendedFilter = enhanced ? DomainFilter.fromLines(extClean) : null;
            Set<String> merged = new HashSet<>(baseClean);
            if (enhanced) merged.addAll(extClean);
            externalFilter = DomainFilter.fromLines(merged);
            enhancedEnabled = enhanced;
            loadedRuleCount = baseFilter.size()
                    + (extendedFilter != null ? extendedFilter.size() : 0)
                    + AD_DOMAIN_SUFFIX_LIST.length + 18;
            rulesInitialized = true;
        }
    }

    private static DomainFilter buildBuiltinFilter() {
        Map<String, Integer> map = new HashMap<>(128);
        for (String d : VIDEO_CDN_LIST) map.put(d, BIT_VIDEO_CDN);
        for (String d : INFRA_LIST) map.put(d, BIT_INFRA);
        for (String root : BUSINESS_ROOTS) {
            int tag = TAG_NORMAL;
            if ("byteimg.com".equals(root) || "pstatp.com".equals(root)) tag = TAG_IMAGE;
            else if ("fqnovelpic.com".equals(root) || "fqnovelstatic.com".equals(root)) tag = TAG_ALWAYS_ALLOW;
            map.put(root, tag << TAG_SHIFT);
        }
        for (String d : AD_DOMAIN_SUFFIX_LIST) {
            Integer prev = map.get(d);
            map.put(d, (prev != null ? prev : 0) | BIT_AD_SUFFIX);
        }
        // Business roots and AD_DOMAIN_SUFFIX_LIST overlap (e.g. ad.oceanengine.com is not a BUSINESS_ROOT;
        // clue.zijieapi.com IS under zijieapi.com). Overlap must keep the business tag so step 2 wins over step 3.
        return DomainFilter.fromMetaMap(map, 0);
    }

    /** 从 APK assets 加载基础/增强规则表，可重复调用（切换深度过滤开关后重载）。 */
    public static void init(Context context, boolean enhanced) {
        Set<String> baseClean = loadCleanDomains(context, "blocklist-base.txt");
        Set<String> extClean = enhanced
                ? loadCleanDomains(context, "blocklist-extended.txt")
                : java.util.Collections.<String>emptySet();
        applyFilters(baseClean, extClean, enhanced);
    }

    private static Set<String> loadCleanDomains(Context context, String assetName) {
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
                if (s.indexOf(' ') > 0) continue;
                while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
                if (!s.contains(".") || s.indexOf('*') >= 0 || s.indexOf('/') >= 0) continue;
                if ("bytedance.com".equals(s) || "bytedance.net".equals(s)) continue;
                if (INFRA_WHITELIST.isBlocked(s)) continue;
                clean.add(s);
            }
        } catch (Throwable t) {
            android.util.Log.w("JingYueRules", "load asset failed: " + assetName + " " + t);
        }
        return clean;
    }

    public static int getLoadedRuleCount() {
        return loadedRuleCount;
    }

    public static boolean isRulesInitialized() {
        return rulesInitialized;
    }

    /** 判断域名是否命中广告（含白名单豁免逻辑）。 */
    public static boolean isBlockedDomain(String host) {
        if (host == null || host.isEmpty()) return false;
        int len = host.length();
        int start = 0;
        int end = len;
        while (start < end && host.charAt(start) <= ' ') start++;
        while (end > start && host.charAt(end - 1) <= ' ') end--;
        if (start >= end) return false;

        // Zero-allocation fast path: plain ASCII host without brackets or trailing dot.
        char last = host.charAt(end - 1);
        if (last != '.' && last != ']' && host.charAt(start) != '[') {
            int colon = -1;
            boolean colonUnique = true;
            boolean ascii = true;
            for (int i = start; i < end; i++) {
                char c = host.charAt(i);
                if (c == ':') {
                    if (colon >= 0) { colonUnique = false; break; }
                    colon = i;
                } else if (c < 33 || c > 126) {
                    ascii = false;
                    break;
                }
            }
            if (ascii && (!colonUnique || colon <= start)) {
                int effEnd = colonUnique && colon > start ? colon : end;
                if (effEnd > start) {
                    return classify(host, start, effEnd);
                }
            }
        }

        String h = normalize(host);
        if (h.isEmpty()) return false;
        return classify(h, 0, h.length());
    }

    /** Zero-allocation entry point for pre-normalized lower-case hostnames without trailing dot or port. */
    public static boolean isBlockedNormalizedHost(String h) {
        if (h == null || h.isEmpty()) return false;
        return classify(h, 0, h.length());
    }

    /**
     * Exact original 4-stage priority:
     * 1. Whitelists (video CDN, infra, safe TNC)
     * 2. Business roots -> isBusinessAdSubdomain(h, root)
     * 3. Built-in ad suffixes
     * 4. External rule sets (base + optional enhanced)
     */
    private static boolean classify(CharSequence cs, int start, int end) {
        for (int i = start; i < end; i++) {
            if (cs.charAt(i) >= 128) {
                String lower = cs.subSequence(start, end).toString().toLowerCase(Locale.ROOT);
                return classifyUnicode(lower);
            }
        }

        // Note: for step 3 (built-in ad suffix) we cannot short-circuit solely on BIT_AD_SUFFIX during the
        // left-to-right scan because a longer more-specific host like clue.zijieapi.com has BOTH BIT_AD_SUFFIX
        // and TAG_NORMAL from its parent suffix, and business tag must win. So STOP_MASK only stops on
        // whitelists (BIT_VIDEO_CDN|BIT_INFRA) and business tags — which can never be outranked by any deeper suffix.
        int meta = BUILTIN_FILTER.findMetaOrSuffixChainShortCircuit(cs, start, end, STOP_MASK);
        int tag = (meta >>> TAG_SHIFT) & 0xff;
        int bits = meta & 0xff;

        if ((bits & (BIT_VIDEO_CDN | BIT_INFRA)) != 0) return false;
        if ((cs.charAt(start) == 't' || cs.charAt(start) == 'T') && isSafeTncRange(cs, start, end)) return false;
        int exactMeta = tag != 0 ? BUILTIN_FILTER.findExactMeta(cs, start, end) : 0;
        // Explicit ad endpoints under a business root (for example clue.zijieapi.com)
        // must still block. The suffix scan may stop at that parent before seeing the full host.
        if ((exactMeta & BIT_AD_SUFFIX) != 0) return true;
        // The base list is small and curated (not the broad extended feed). Explicit entries
        // such as frontier100-toutiao-lf.fqnovel.com are intentional exceptions under an
        // otherwise protected business root. Video/infra/safe-TNC whitelists already won above.
        DomainFilter curatedBase = baseFilter;
        if (curatedBase != null && curatedBase.isBlockedFastRange(cs, start, end)) return true;

        if (tag != 0) {
            int firstDot = end;
            for (int i = start; i < end; i++) {
                if (cs.charAt(i) == '.') { firstDot = i; break; }
            }
            int labelLen = firstDot - start;
            if (tag == TAG_ALWAYS_ALLOW || labelLen == 0) return false;
            if (tag == TAG_IMAGE) return isImageAdLabel(cs, start, labelLen);
            if (labelLen >= 8 && startsWithLowerAscii(cs, start, firstDot, "pangolin")) return true;
            return isAdLabel(cs, start, labelLen);
        }

        if ((bits & BIT_AD_SUFFIX) != 0) return true;

        // External rule sets
        int extEnd = end;
        while (extEnd > start && cs.charAt(extEnd - 1) == '.') extEnd--;
        DomainFilter extF = externalFilter;
        if (extF != null && extF.isBlockedFastRange(cs, start, extEnd)) return true;
        return false;
    }

    private static final DomainFilter VIDEO_CDN_FILTER = DomainFilter.fromLines(Arrays.asList(VIDEO_CDN_LIST));

    private static boolean classifyUnicode(String lower) {
        // For non-ASCII, normalize() already lowercased; original order applies.
        if (VIDEO_CDN_FILTER.isBlocked(lower)) return false;
        if (INFRA_WHITELIST.isBlocked(lower) || isSafeTncRange(lower, 0, lower.length())) return false;
        String root = matchingBusinessRoot(lower);
        if (root != null) return isBusinessAdSubdomain(lower, root);
        for (String s : AD_DOMAIN_SUFFIX_LIST) {
            if (isUnderDomain(lower, s)) return true;
        }
        DomainFilter base = baseFilter;
        if (base != null && base.isBlocked(lower)) return true;
        DomainFilter ext = extendedFilter;
        return enhancedEnabled && ext != null && ext.isBlocked(lower);
    }

    /** 正片/主站白名单判断（外部规则表不得拦截这些域名）。 */
    public static boolean isWhitelisted(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = normalize(host);
        if (h.isEmpty()) return false;
        if (classify(h, 0, h.length())) return false;
        if (INFRA_WHITELIST.matchesNormalizedSuffix(h)
                || VIDEO_CDN_FILTER.matchesNormalizedSuffix(h)
                || isSafeTncRange(h, 0, h.length())) {
            return true;
        }
        // Business roots: if matched, only non-ad subdomains count as whitelisted.
        String root = matchingBusinessRoot(h);
        if (root == null) return false;
        return !isBusinessAdSubdomain(h, root);
    }

    private static boolean hasAnySuffix(String h, String[] suffixes) {
        for (int i = 0; i < suffixes.length; i++) {
            if (isUnderDomain(h, suffixes[i])) return true;
        }
        return false;
    }

    /** 针对明文 HTTP 请求进一步检查 URL 路径（HTTPS 无法看路径，只查域名）。 */
    public static boolean isBlockedHttpPath(String host, String path) {
        if (isBlockedDomain(host)) return true;
        if (host == null || path == null) return false;
        String h = normalize(host);
        if (path.regionMatches(true, 0, "/api/ad/personality_switch", 0,
                "/api/ad/personality_switch".length())) {
            return false;
        }
        if (isUnderDomain(h, "zijieapi.com") || isUnderDomain(h, "snssdk.com")
                || isUnderDomain(h, "isnssdk.com") || isUnderDomain(h, "fqnovel.com")) {
            return path.regionMatches(true, 0, "/api/ad/", 0, "/api/ad/".length())
                    || path.regionMatches(true, 0, "/service/14/app_ad/", 0, "/service/14/app_ad/".length());
        }
        return false;
    }

    private static String matchingBusinessRoot(String h) {
        for (int i = 0; i < BUSINESS_ROOTS.length; i++) {
            String root = BUSINESS_ROOTS[i];
            if (isUnderDomain(h, root)) return root;
        }
        return null;
    }

    private static boolean isBusinessAdSubdomain(String h, String root) {
        int prefixLen = h.length() - root.length() - 1;
        if (prefixLen <= 0) return false;
        int labelEnd = prefixLen;
        for (int i = 0; i < prefixLen; i++) {
            if (h.charAt(i) == '.') {
                labelEnd = i;
                break;
            }
        }
        if (labelEnd <= 0) return false;
        if ("byteimg.com".equals(root) || "pstatp.com".equals(root)) {
            return isImageAdLabel(h, 0, labelEnd);
        }
        if ("fqnovelpic.com".equals(root) || "fqnovelstatic.com".equals(root)) return false;
        if (labelEnd >= 8 && startsWithLowerAscii(h, 0, labelEnd, "pangolin")) return true;
        return isAdLabel(h, 0, labelEnd);
    }

    private static boolean isAdLabel(CharSequence label, int start, int len) {
        int end = start + len;
        char c0 = lowerAscii(label.charAt(start));
        if (c0 != 'a') return false;
        if (len == 2) {
            return lowerAscii(label.charAt(start + 1)) == 'd';
        }
        char c1 = lowerAscii(label.charAt(start + 1));
        if (c1 != 'd') return false;
        if (len == 3) {
            char c = lowerAscii(label.charAt(start + 2));
            return c == 's' || c == 'x' || isAsciiDigit(c);
        }
        if (len < 4) return false;

        int i = start + 2;
        if (lowerAscii(label.charAt(i)) == 'x') {
            char sep = label.charAt(i + 1);
            return sep == '-' || sep == '.';
        }
        if (lowerAscii(label.charAt(i)) == 's') i++;
        int digitsStart = i;
        while (i < end && isAsciiDigit(label.charAt(i))) i++;
        if (i == digitsStart) return false;
        if (i == end) return true;
        char sep = label.charAt(i);
        return sep == '-' || sep == '.';
    }

    private static boolean isImageAdLabel(CharSequence label, int start, int len) {
        int end = start + len;
        if ((len >= 5 && startsWithLowerAscii(label, start, end, "novel"))
                || (len >= 7 && startsWithLowerAscii(label, start, end, "reading"))
                || (len >= 3 && startsWithLowerAscii(label, start, end, "piu"))) {
            return false;
        }
        int i = start;
        if (len > 3 && lowerAscii(label.charAt(start)) == 'p') {
            int j = start + 1;
            while (j < end && isAsciiDigit(label.charAt(j))) j++;
            if (j > start + 1 && j < end && label.charAt(j) == '-') i = j + 1;
        }
        if (i + 2 > end || lowerAscii(label.charAt(i)) != 'a'
                || lowerAscii(label.charAt(i + 1)) != 'd') return false;
        i += 2;
        if (i < end && lowerAscii(label.charAt(i)) == 's') i++;
        if (i == end) return true;
        return end - i == 5
                && label.charAt(i) == '-' && lowerAscii(label.charAt(i + 1)) == 's'
                && lowerAscii(label.charAt(i + 2)) == 'i' && lowerAscii(label.charAt(i + 3)) == 'g'
                && lowerAscii(label.charAt(i + 4)) == 'n';
    }

    private static boolean startsWithLowerAscii(CharSequence s, int start, int end, String prefix) {
        if (end - start < prefix.length()) return false;
        for (int i = 0; i < prefix.length(); i++) {
            if (lowerAscii(s.charAt(start + i)) != prefix.charAt(i)) return false;
        }
        return true;
    }

    private static char lowerAscii(char c) {
        return (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isSafeTncRange(CharSequence h, int start, int end) {
        if (end - start < 14 || !startsWithLowerAscii(h, start, end, "tnc")) return false;
        return regionEndsWith(h, start, end, ".bytedance.com")
                || regionEndsWith(h, start, end, ".isnssdk.com")
                || regionEndsWith(h, start, end, ".snssdk.com")
                || regionEndsWith(h, start, end, ".zijieapi.com");
    }

    private static boolean regionEndsWith(CharSequence cs, int start, int end, String suffix) {
        int off = end - suffix.length();
        if (off < start) return false;
        for (int i = 0; i < suffix.length(); i++) {
            char a = cs.charAt(off + i);
            char b = suffix.charAt(i);
            if (a >= 'A' && a <= 'Z') a = (char) (a + 32);
            if (a != b) return false;
        }
        return true;
    }

    private static boolean isUnderDomain(String h, String domain) {
        int n = h.length();
        int d = domain.length();
        if (n == d) return h.equals(domain);
        return n >= d + 1 && h.charAt(n - d - 1) == '.' && h.regionMatches(n - d, domain, 0, d);
    }

    private static String normalize(String host) {
        int start = 0;
        int end = host.length();
        while (start < end && host.charAt(start) <= ' ') start++;
        while (end > start && host.charAt(end - 1) <= ' ') end--;
        boolean clean = start < end && host.charAt(end - 1) != '.';
        boolean hasUpper = false;
        if (clean) {
            for (int i = start; i < end; i++) {
                char c = host.charAt(i);
                if (c >= 'A' && c <= 'Z') {
                    hasUpper = true;
                    continue;
                }
                if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '.' || c == '-') continue;
                clean = false;
                break;
            }
        }
        if (clean) {
            if (!hasUpper) return host.substring(start, end);
            char[] chars = host.toCharArray();
            for (int i = start; i < end; i++) {
                char c = chars[i];
                if (c >= 'A' && c <= 'Z') chars[i] = (char) (c + 32);
            }
            return new String(chars, start, end - start);
        }

        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[")) {
            int close = h.indexOf(']');
            if (close > 0) h = h.substring(1, close);
        }
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        int colon = h.lastIndexOf(':');
        if (colon > 0 && h.indexOf(':') == colon) h = h.substring(0, colon);
        return h;
    }

    /** Backwards-compatible helper kept package-visible for tests. */
    static boolean isSafeTncHost(String h) {
        return isSafeTncRange(h, 0, h.length());
    }
}
