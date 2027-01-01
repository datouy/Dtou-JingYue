package com.dtou.nonroot;

import java.util.regex.Pattern;

/**
 * 红果广告提示文案识别（严格防误判：只匹配广告专属话术，绝不匹配正片剧情或“下一集”提示）。
 *
 * <p>性能：热路径使用零正则、零回溯的手写字符扫描器。只有在文本包含正则换行终止符
 * （如 \n、\r、NEL \u0085）时才回退到原始 Pattern，以保证边界行为与历史版本 100% 一致。
 */
public final class AdPromptMatcher {

    public enum Prompt {
        NONE,
        SHORT,       // 立即上滑继续观看短剧（无强制倒计时或倒计时已到）
        COUNTDOWN    // 倒计时 X 秒后可继续（到时立即上滑）
    }

    private static final Pattern COUNTDOWN = Pattern.compile(
            ".*?(\\d{1,3})\\s*(?:秒|[sS])\\s*后.{0,16}(?:上滑|继续|关闭|跳过|观看|下一|返回).*");
    private static final Pattern COUNTDOWN_SHORT = Pattern.compile(
            ".*?(\\d{1,3})\\s*(?:秒|[sS])\\s*后.*");
    private static final Pattern SHORT_FORWARD = Pattern.compile(
            ".*(?:上滑|向上滑|向上滑动|滑动).{0,4}(?:继续|返回)?.{0,4}(?:看|观看|浏览)?.{0,4}(?:短剧|正片|视频|剧集|剧情).*");
    private static final Pattern SHORT_CONTINUE_FIRST = Pattern.compile(
            ".*(?:继续|可继续).{0,4}(?:上滑|滑动|向上滑).{0,6}(?:看|观看)?(?:短剧|正片)?.*");
    private static final Pattern SKIP_TEXT = Pattern.compile(
            "^(?:跳过(?:广告)?|广告跳过|\\d{1,2}(?:秒|s)?\\s*\\|?\\s*跳过(?:广告)?|跳过\\s*\\|?\\s*\\d{1,2}(?:秒|s)?)$");
    private static final Pattern CLOSE_COUNTDOWN = Pattern.compile(
            "^(\\d{1,3})\\s*(?:秒|[sS])\\s*(?:\\||后)?\\s*(?:关闭|跳过)$");
    private static final Pattern EXPLICIT_REWARD_FLOW = Pattern.compile(
            ".*(?:看广告解锁|观看广告解锁|看广告免费|观看广告免费|看广告得奖励|看广告领奖励|看完广告领|"
                    + "看完广告可|看完本视频|看完视频领|广告看完即可|观看完成后|再观看.{0,8}秒.{0,8}(?:奖励|领取|解锁)|"
                    + "恭喜获得|奖励已到账|领取成功|已发放到账户).*");

    private static final String[] REWARD_LITERALS = {
            "看广告解锁", "观看广告解锁", "看广告免费", "观看广告免费",
            "看广告得奖励", "看广告领奖励", "看完广告领", "看完广告可",
            "看完本视频", "看完视频领", "广告看完即可", "观看完成后",
            "恭喜获得", "奖励已到账", "领取成功", "已发放到账户"
    };

    private static final String[] CLOSE_KEYWORDS = {"上滑", "继续", "关闭", "跳过", "观看", "下一", "返回"};

    public static final class MatchResult {
        public final Prompt prompt;
        public final int countdownSeconds;

        MatchResult(Prompt prompt, int countdownSeconds) {
            this.prompt = prompt;
            this.countdownSeconds = countdownSeconds;
        }
    }

    // Immutable shared NONE instances to avoid per-node heap allocations during 200-node scans.
    private static final MatchResult NONE_RESULT = new MatchResult(Prompt.NONE, 0);
    private static final MatchResult SHORT_RESULT = new MatchResult(Prompt.SHORT, 0);
    private static final MatchResult[] COUNTDOWN_RESULTS = new MatchResult[91];
    static {
        for (int i = 0; i < COUNTDOWN_RESULTS.length; i++) {
            COUNTDOWN_RESULTS[i] = new MatchResult(Prompt.COUNTDOWN, i);
        }
    }

    private AdPromptMatcher() {
    }

    /**
     * Single-pass, zero-allocation text inspection for accessibility node scans.
     * All fields of {@code out} are overwritten; the returned reference is {@code out} itself.
     * Guaranteed to produce identical outcomes to calling matchDetail(), isExplicitRewardFlowText(),
     * isSkipLabel() and isAdCtaText() separately on the same input.
     */
    // Attribute bits per UTF-16 char (int[] avoids signed byte widening).
    private static final int A_SHORT = 1;      // 滑
    private static final int A_UNIT = 2;       // 秒 s S
    private static final int A_HOU = 4;        // 后
    private static final int A_TIAO = 8;       // 跳 / 关 / 过
    private static final int A_REWARD = 16;    // rare reward first-chars
    private static final int A_CTA = 32;       // CTA first-chars
    private static final int A_DIGIT = 64;     // 0-9
    private static final int A_SPACE = 128;    // whitespace
    private static final int A_EXCL1 = 256;    // 倍 预 播 (need next char(s))
    private static final int A_EXCL2 = 512;    // 领 (need next char)

    private static final int[] CHAR_CLASS = buildCharClass();

    private static int[] buildCharClass() {
        int[] t = new int[65536];
        t['\u6ed1'] |= A_SHORT;
        t['\u79d2'] |= A_UNIT; t['s'] |= A_UNIT; t['S'] |= A_UNIT;
        t['\u540e'] |= A_HOU;
        t['\u8df3'] |= A_TIAO; t['\u5173'] |= A_TIAO;
        t['\u8fc7'] |= A_TIAO | A_HOU; // 过: skip anchor; also countdown close uses 跳过
        t['\u5e7f'] |= A_REWARD; t['\u5b8c'] |= A_REWARD; t['\u672c'] |= A_REWARD; t['\u9891'] |= A_REWARD;
        t['\u606d'] |= A_REWARD; t['\u5230'] |= A_REWARD; t['\u6210'] |= A_REWARD; t['\u8d26'] |= A_REWARD;
        t['\u518d'] |= A_REWARD;
        t['\u4e0b'] |= A_CTA; t['\u88c5'] |= A_CTA; t['\u60c5'] |= A_CTA; t['\u8d2d'] |= A_CTA;
        t['\u4e70'] |= A_CTA; t['\u901b'] |= A_CTA; t['\u5fae'] |= A_CTA; t['\u5f00'] |= A_CTA;
        for (int c = '0'; c <= '9'; c++) t[c] |= A_DIGIT;
        t['\u500d'] |= A_EXCL1; t['\u9884'] |= A_EXCL1; t['\u64ad'] |= A_EXCL1;
        t['\u9886'] |= A_EXCL2;
        for (int c = 0; c < 32; c++) t[c] |= A_SPACE;
        t[' '] |= A_SPACE;
        t['\u00a0'] |= A_SPACE;
        t['\u0085'] |= A_SPACE;
        for (int c = 128; c < 65536; c++) {
            if ((t[c] & A_SPACE) == 0 && Character.isWhitespace((char) c)) t[c] |= A_SPACE;
        }
        return t;
    }

    public static MatchResult inspect(CharSequence value, TextSignals out) {
        out.reset();
        if (value == null) return NONE_RESULT;
        String s = value instanceof String ? (String) value : value.toString();
        return inspectString(s, out);
    }

    private static MatchResult inspectString(String s, TextSignals out) {
        int len = s.length();
        if (len == 0) return NONE_RESULT;
        int[] table = CHAR_CLASS;
        int flags = table[s.charAt(0)] & A_DIGIT;
        boolean excluded = false;

        for (int i = 0; i < len; i++) {
            int bits = table[s.charAt(i)];
            if ((bits & (A_SPACE | A_EXCL1 | A_EXCL2)) == 0) {
                flags |= bits;
                continue;
            }
            flags |= bits & 0xff;
            if ((bits & A_SPACE) != 0) {
                // Continue scanning for anchors? Space never creates anchors, so stop here:
                // Only proceed to heavy path if any anchor was already seen.
                return inspectCleanedHeavy(s, out);
            }
            char c = s.charAt(i);
            if ((bits & A_EXCL2) != 0) {
                if (i + 1 < len) {
                    char n1 = s.charAt(i + 1);
                    if (n1 == '\u53d6' || n1 == '\u5956' || n1 == '\u91d1') excluded = true;
                }
            } else if (i + 2 < len) {
                char n1 = s.charAt(i + 1);
                char n2 = s.charAt(i + 2);
                if ((c == '\u500d' && n1 == '\u901f')
                        || (c == '\u9884' && n1 == '\u7ea6')
                        || (c == '\u64ad' && n1 == '\u4e0b' && (n2 == '\u4e00' || n2 == '\u90e8'))) {
                    excluded = true;
                }
            } else if (i + 1 < len && c == '\u500d' && s.charAt(i + 1) == '\u901f') {
                excluded = true;
            } else if (i + 1 < len && c == '\u9884' && s.charAt(i + 1) == '\u7ea6') {
                excluded = true;
            }
        }

        MatchResult mr = NONE_RESULT;
        if (!excluded && len <= 80) {
            boolean promptCandidate = ((flags & A_DIGIT) != 0 && (flags & A_UNIT) != 0 && (flags & (A_HOU | A_TIAO)) != 0)
                    || (flags & A_SHORT) != 0;
            if (promptCandidate) mr = matchDetailNormalized(s);
        }
        if (len <= 14 && (((flags & A_TIAO) != 0) || (flags & A_DIGIT) != 0 && (table[s.charAt(0)] & A_DIGIT) != 0)) {
            out.skipLabel = isSkipLabelNormalized(s);
        }
        if (len <= 60 && (flags & A_REWARD) != 0) {
            out.explicitRewardFlow = isExplicitRewardFlowNormalized(s);
        }
        if (len >= 3 && len <= 5 && (flags & A_CTA) != 0) {
            out.adCta = isAdCtaNormalized(s);
        }
        return mr;
    }

    private static MatchResult inspectCleanedHeavy(String s, TextSignals out) {
        // Strip whitespace once, then classify via cheap anchor flags (avoids 4 blind full scans).
        String norm = stripWhitespace(s);
        int nlen = norm.length();
        if (nlen == 0) return NONE_RESULT;
        int[] t = CHAR_CLASS;
        int fl = 0;
        boolean firstDigit = (t[norm.charAt(0)] & A_DIGIT) != 0;
        boolean excl = false;
        for (int i = 0; i < nlen; i++) {
            char c = norm.charAt(i);
            int b = t[c];
            fl |= b;
            if (b == 0) {
                if (c == '\u500d' && i + 1 < nlen && norm.charAt(i + 1) == '\u901f') excl = true;
                else if (c == '\u9884' && i + 1 < nlen && norm.charAt(i + 1) == '\u7ea6') excl = true;
                else if (c == '\u64ad' && i + 2 < nlen && norm.charAt(i + 1) == '\u4e0b'
                        && (norm.charAt(i + 2) == '\u4e00' || norm.charAt(i + 2) == '\u90e8')) excl = true;
                else if (c == '\u9886' && i + 1 < nlen) {
                    char n1 = norm.charAt(i + 1);
                    if (n1 == '\u53d6' || n1 == '\u5956' || n1 == '\u91d1') excl = true;
                }
            }
        }
        MatchResult m = NONE_RESULT;
        if (!excl && nlen <= 80) {
            boolean pc = ((fl & A_DIGIT) != 0 && (fl & A_UNIT) != 0 && (fl & (A_HOU | A_TIAO)) != 0)
                    || (fl & A_SHORT) != 0;
            if (pc) m = matchDetailNormalized(norm);
        }
        if (nlen <= 14 && (((fl & A_TIAO) != 0) || firstDigit)) out.skipLabel = isSkipLabelNormalized(norm);
        if (nlen <= 60 && (fl & A_REWARD) != 0) out.explicitRewardFlow = isExplicitRewardFlowNormalized(norm);
        if (nlen >= 3 && nlen <= 5 && (fl & A_CTA) != 0) out.adCta = isAdCtaNormalized(norm);
        return m;
    }
    public static final class TextSignals {
        public boolean skipLabel;
        public boolean explicitRewardFlow;
        public boolean adCta;
        void reset() {
            skipLabel = false;
            explicitRewardFlow = false;
            adCta = false;
        }
    }

    private static MatchResult matchDetailNormalized(String normalized) {
        int len = normalized.length();
        if (normalized.indexOf("倍速") >= 0 || normalized.indexOf("预约") >= 0
                || normalized.indexOf("播放下一") >= 0 || normalized.indexOf("播放下部") >= 0
                || normalized.indexOf("领取") >= 0 || normalized.indexOf("领奖励") >= 0
                || normalized.indexOf("领金币") >= 0) {
            return NONE_RESULT;
        }
        if (!hasRegexLineTerminator(normalized)) {
            int closeSec = matchCloseCountdown(normalized, len);
            if (closeSec >= 0) return countdownResult(closeSec);
            int[] cdFull = matchFullCountdown(normalized, len);
            if (cdFull != null && containsAdContext(normalized)) {
                return countdownResult(clampSeconds(cdFull[0], cdFull[1], normalized));
            }
            int[] cdShort = matchShortCountdown(normalized, len);
            if (cdShort != null && normalized.indexOf("上滑") >= 0) {
                return countdownResult(clampSeconds(cdShort[0], cdShort[1], normalized));
            }
            if ((shortForwardMatches(normalized, len) || shortContinueFirstMatches(normalized, len))
                    && (normalized.indexOf("短剧") >= 0 || normalized.indexOf("正片") >= 0
                    || normalized.indexOf("继续观看") >= 0 || normalized.indexOf("剧集") >= 0
                    || normalized.indexOf("剧情") >= 0 || normalized.indexOf("返回") >= 0)) {
                return SHORT_RESULT;
            }
            return NONE_RESULT;
        }
        return matchDetailRegex(normalized);
    }

    private static boolean isSkipLabelNormalized(String s) {
        int len = s.length();
        if (s.equals("跳过") || s.equals("跳过广告") || s.equals("关闭广告") || s.equals("跳过片头广告")) return true;
        if (s.equals("广告跳过")) return true;
        if (!hasRegexLineTerminator(s) && matchSkipTextFast(s, len)) return true;
        return SKIP_TEXT.matcher(s).matches();
    }

    private static boolean isExplicitRewardFlowNormalized(String s) {
        if (hasRegexLineTerminator(s)) return EXPLICIT_REWARD_FLOW.matcher(s).matches();
        // Group 1 (11 literals): all contain "广告" - checked with a single SIMD indexOf.
        if (s.indexOf("\u5e7f\u544a") >= 0) {
            if (s.indexOf("\u770b\u5e7f\u544a\u89e3\u9501") >= 0 || s.indexOf("\u89c2\u770b\u5e7f\u544a\u89e3\u9501") >= 0
                    || s.indexOf("\u770b\u5e7f\u544a\u514d\u8d39") >= 0 || s.indexOf("\u89c2\u770b\u5e7f\u544a\u514d\u8d39") >= 0
                    || s.indexOf("\u770b\u5e7f\u544a\u5f97\u5956\u52b1") >= 0 || s.indexOf("\u770b\u5e7f\u544a\u9886\u5956\u52b1") >= 0
                    || s.indexOf("\u770b\u5b8c\u5e7f\u544a\u9886") >= 0 || s.indexOf("\u770b\u5b8c\u5e7f\u544a\u53ef") >= 0
                    || s.indexOf("\u5e7f\u544a\u770b\u5b8c\u5373\u53ef") >= 0) {
                return true;
            }
        }
        // Group 2 (remaining literals + 再观看): rare two-char anchors
        if (s.indexOf("\u672c\u89c6\u9891") >= 0 && s.indexOf("\u770b\u5b8c\u672c\u89c6\u9891") >= 0) return true;   // 本视频
        if (s.indexOf("\u89c6\u9891\u9886") >= 0 && s.indexOf("\u770b\u5b8c\u89c6\u9891\u9886") >= 0) return true; // 视频领
        if (s.indexOf("\u5b8c\u6210\u540e") >= 0 && s.indexOf("\u89c2\u770b\u5b8c\u6210\u540e") >= 0) return true; // 完成后
        if (s.indexOf("\u606d\u559c\u83b7\u5f97") >= 0) return true;                                         // 恭喜获得
        if (s.indexOf("\u5956\u52b1\u5df2\u5230\u8d26") >= 0) return true;                                     // 奖励已到账
        if (s.indexOf("\u9886\u53d6\u6210\u529f") >= 0) return true;                                         // 领取成功
        if (s.indexOf("\u5df2\u53d1\u653e\u5230\u8d26\u6237") >= 0) return true;                                 // 已发放到账户
        // 再观看.{0,8}秒.{0,8}(?:奖励|领取|解锁)
        int from = 0;
        int len = s.length();
        while (from < len) {
            int idx = s.indexOf("\u518d\u89c2\u770b", from); // 再观看
            if (idx < 0) break;
            int secStartMin = idx + 3;
            int secEndMax = Math.min(len, secStartMin + 8);
            for (int secPos = secStartMin; secPos <= secEndMax && secPos < len; secPos++) {
                if (s.charAt(secPos) != '\u79d2') continue;
                int tailLimit = Math.min(len - 2, secPos + 1 + 8);
                for (int t = secPos + 1; t <= tailLimit; t++) {
                    char c0 = s.charAt(t);
                    char c1 = s.charAt(t + 1);
                    if ((c0 == '\u5956' && c1 == '\u52b1') || (c0 == '\u9886' && c1 == '\u53d6')
                            || (c0 == '\u89e3' && c1 == '\u9501')) return true;
                }
            }
            from = idx + 1;
        }
        return false;
    }
    private static boolean isAdCtaNormalized(String s) {
        return s.equals("立即下载") || s.equals("立即安装") || s.equals("查看详情")
                || s.equals("了解详情") || s.equals("立即抢购") || s.equals("立即购买")
                || s.equals("去逛逛") || s.equals("去微信看看") || s.equals("打开应用");
    }

    public static Prompt match(CharSequence value) {
        return matchDetail(value).prompt;
    }

    public static MatchResult matchDetail(CharSequence value) {
        if (value == null) return NONE_RESULT;
        String normalized = stripWhitespace(value);
        if (normalized.isEmpty() || normalized.length() > 80) return NONE_RESULT;
        return matchDetailNormalized(normalized);
    }

    private static boolean hasRegexLineTerminator(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029') return true;
        }
        return false;
    }

    private static MatchResult matchDetailRegex(String normalized) {
        MatcherProxy m = new MatcherProxy(CLOSE_COUNTDOWN, normalized);
        if (m.matches()) {
            return countdownResult(parseSec(m.group(1)));
        }
        java.util.regex.Matcher cm = COUNTDOWN.matcher(normalized);
        if (cm.matches() && containsAdContext(normalized)) {
            return countdownResult(parseSec(cm.group(1)));
        }
        java.util.regex.Matcher sm = COUNTDOWN_SHORT.matcher(normalized);
        if (sm.matches() && normalized.indexOf("上滑") >= 0) {
            return countdownResult(parseSec(sm.group(1)));
        }
        if ((SHORT_FORWARD.matcher(normalized).matches()
                || SHORT_CONTINUE_FIRST.matcher(normalized).matches())
                && (normalized.indexOf("短剧") >= 0 || normalized.indexOf("正片") >= 0
                || normalized.indexOf("继续观看") >= 0 || normalized.indexOf("剧集") >= 0
                || normalized.indexOf("剧情") >= 0 || normalized.indexOf("返回") >= 0)) {
            return SHORT_RESULT;
        }
        return NONE_RESULT;
    }

    private static final class MatcherProxy {
        final java.util.regex.Matcher m;
        MatcherProxy(Pattern p, String s) { this.m = p.matcher(s); }
        boolean matches() { return m.matches(); }
        String group(int i) { return m.group(i); }
    }

    private static MatchResult countdownResult(int seconds) {
        int s = seconds < 0 ? 0 : (seconds > 90 ? 90 : seconds);
        return COUNTDOWN_RESULTS[s];
    }

    private static int clampSeconds(int start, int end, String s) {
        int v = 0;
        for (int i = start; i < end; i++) v = v * 10 + (s.charAt(i) - '0');
        return v > 90 ? 90 : v;
    }

    /** Matches ^(\d{1,3})(?:秒|[sS])(?:\||后)?(?:关闭|跳过)$ on whitespace-stripped s. */
    private static int matchCloseCountdown(String s, int len) {
        // Minimum length: 1 digit + 秒 + 关闭 = 4. Maximum: 3 digits + 秒 + 后 + 关闭 = 7.
        if (len < 4 || len > 7) return -1;
        int i = 0;
        while (i < len && i < 3 && isDigit(s.charAt(i))) i++;
        if (i == 0 || i >= len) return -1;
        int sec = 0;
        for (int k = 0; k < i; k++) sec = sec * 10 + (s.charAt(k) - '0');
        char unit = s.charAt(i++);
        if (unit != '秒' && unit != 's' && unit != 'S') return -1;
        if (i < len) {
            char sep = s.charAt(i);
            if (sep == '|' || sep == '后') i++;
        }
        if (i + 2 != len) return -1;
        char c0 = s.charAt(i);
        char c1 = s.charAt(i + 1);
        boolean ok = (c0 == '关' && c1 == '闭') || (c0 == '跳' && c1 == '过');
        return ok ? sec : -1;
    }

    /**
     * Simulates non-greedy `.*?(\d{1,3})(?:秒|[sS])后.{0,16}(KEYWORD).*` to extract group(1) range.
     * Returns int[]{digitStart, digitEnd} of the first match that satisfies the full regex tail,
     * or the first `\d{1,3}(秒|s)后` match when only prefix matching is needed. Here we return the
     * first full match for COUNTDOWN; for COUNTDOWN_SHORT the same leftmost group(1) prefix applies.
     * Note: Java's `m.matches()` after `m.matches()` on the same string resets, so the original code
     * re-runs COUNTDOWN then COUNTDOWN_SHORT from scratch. Both start with non-greedy `.*?`, so the
     * leftmost matching start wins in both.
     */
    private static int[] matchFullCountdown(String s, int len) {
        for (int p = 0; p < len; p++) {
            char c = s.charAt(p);
            if (!isDigit(c)) continue;
            int maxL = 0;
            while (maxL < 3 && p + maxL < len && isDigit(s.charAt(p + maxL))) maxL++;
            for (int l = maxL; l >= 1; l--) {
                int u = p + l;
                if (u + 1 >= len) continue;
                char unit = s.charAt(u);
                if ((unit == '秒' || unit == 's' || unit == 'S') && s.charAt(u + 1) == '后') {
                    int afterHou = u + 2;
                    if (hasCloseKeywordWithin16(s, afterHou)) {
                        return new int[]{p, u};
                    }
                }
            }
        }
        return null;
    }

    private static int[] matchShortCountdown(String s, int len) {
        for (int p = 0; p < len; p++) {
            char c = s.charAt(p);
            if (!isDigit(c)) continue;
            int maxL = 0;
            while (maxL < 3 && p + maxL < len && isDigit(s.charAt(p + maxL))) maxL++;
            for (int l = maxL; l >= 1; l--) {
                int u = p + l;
                if (u + 1 >= len) continue;
                char unit = s.charAt(u);
                if ((unit == '秒' || unit == 's' || unit == 'S') && s.charAt(u + 1) == '后') {
                    return new int[]{p, u};
                }
            }
        }
        return null;
    }

    private static boolean hasCloseKeywordWithin16(String s, int from) {
        int limit = Math.min(s.length(), from + 16);
        for (int pos = from; pos <= limit; pos++) {
            for (String kw : CLOSE_KEYWORDS) {
                if (pos + kw.length() <= s.length() && s.startsWith(kw, pos)) return true;
            }
        }
        return false;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** Existence check equivalent to SHORT_FORWARD (all quantifiers only constrain gaps). */
    private static boolean shortForwardMatches(String s, int len) {
        // 1. Find start alternation A: 上滑 / 向上滑 / 向上滑动 / 滑动
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            int aEnd = -1;
            if (c == '上') {
                if (i + 2 <= len && s.charAt(i + 1) == '滑') aEnd = i + 2;
                else if (i + 4 <= len && s.charAt(i + 1) == '向' && s.charAt(i + 2) == '上' && s.charAt(i + 3) == '滑') {
                    aEnd = i + 3; // also try prefix 向上滑; 向上滑动 covered by sliding forward below
                }
            } else if (c == '滑' && i + 2 <= len && s.charAt(i + 1) == '动') {
                aEnd = i + 2;
            }
            if (aEnd < 0) {
                // Also handle 向上滑动 explicitly
                if (c == '向' && i + 4 <= len && s.charAt(i + 1) == '上'
                        && s.charAt(i + 2) == '滑' && s.charAt(i + 3) == '动') {
                    if (checkForwardTail(s, len, i + 4)) return true;
                }
                continue;
            }
            if (checkForwardTail(s, len, aEnd)) return true;
            if (c == '上' && aEnd == i + 3 && i + 4 <= len && s.charAt(i + 3) == '动') {
                if (checkForwardTail(s, len, i + 4)) return true;
            }
        }
        return false;
    }

    private static boolean checkForwardTail(String s, int len, int aEnd) {
        int bLimit = Math.min(len, aEnd + 4);
        for (int bStart = aEnd; bStart <= bLimit; bStart++) {
            int bEnd = bStart;
            // Optional B: 继续 | 返回 (try both with and without B because greedy regex backtracks)
            int[] bCandidates;
            if (bStart + 2 <= len) {
                char c0 = s.charAt(bStart);
                char c1 = s.charAt(bStart + 1);
                if ((c0 == '继' && c1 == '续') || (c0 == '返' && c1 == '回')) {
                    bCandidates = new int[]{bStart + 2, bStart};
                } else {
                    bCandidates = new int[]{bStart};
                }
            } else {
                bCandidates = new int[]{bStart};
            }
            for (int be : bCandidates) {
                int cLimit = Math.min(len, be + 4);
                for (int cStart = be; cStart <= cLimit; cStart++) {
                    // Optional C: 看 | 观看 | 浏览
                    int clen = 0;
                    if (cStart < len) {
                        char c0 = s.charAt(cStart);
                        if (c0 == '看') clen = 1;
                        else if (cStart + 2 <= len) {
                            char c1 = s.charAt(cStart + 1);
                            if ((c0 == '观' && c1 == '看') || (c0 == '浏' && c1 == '览')) clen = 2;
                        }
                    }
                    int ceStart = cStart + clen;
                    int ceAlt = (clen > 0) ? cStart : -1;
                    for (int k = 0; k < (ceAlt >= 0 ? 2 : 1); k++) {
                        int ce = (k == 0) ? ceStart : ceAlt;
                        int dLimit = Math.min(len, ce + 4);
                        for (int dStart = ce; dStart <= dLimit; dStart++) {
                            if (matchesAnyD(s, dStart, len)) return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean matchesAnyD(String s, int pos, int len) {
        if (pos + 2 > len) return false;
        char c0 = s.charAt(pos);
        char c1 = s.charAt(pos + 1);
        if (c0 == '短' && c1 == '剧') return true;
        if (c0 == '正' && c1 == '片') return true;
        if (c0 == '视' && c1 == '频') return true;
        if (c0 == '剧' && c1 == '集') return true;
        if (c0 == '剧' && c1 == '情') return true;
        return false;
    }

    private static boolean shortContinueFirstMatches(String s, int len) {
        for (int i = 0; i < len; i++) {
            if (s.charAt(i) != '继' && s.charAt(i) != '可') continue;
            int aEnd = -1;
            if (s.charAt(i) == '继' && i + 2 <= len && s.charAt(i + 1) == '续') aEnd = i + 2;
            if (s.charAt(i) == '可' && i + 3 <= len && s.charAt(i + 1) == '继' && s.charAt(i + 2) == '续') aEnd = i + 3;
            if (aEnd < 0) continue;
            int bLimit = Math.min(len, aEnd + 4);
            for (int bStart = aEnd; bStart <= bLimit; bStart++) {
                if (bStart >= len) break;
                // B: 上滑 | 滑动 | 向上滑
                char c0 = s.charAt(bStart);
                if (c0 == '上' && bStart + 2 <= len && s.charAt(bStart + 1) == '滑') return true;
                if (c0 == '滑' && bStart + 2 <= len && s.charAt(bStart + 1) == '动') return true;
                if (c0 == '向' && bStart + 3 <= len && s.charAt(bStart + 1) == '上' && s.charAt(bStart + 2) == '滑') return true;
            }
        }
        return false;
    }

    private static boolean containsAdContext(String s) {
        return s.indexOf("上滑") >= 0 || s.indexOf("关闭") >= 0 || s.indexOf("跳过") >= 0
                || s.indexOf("短剧") >= 0 || s.indexOf("正片") >= 0 || s.indexOf("广告") >= 0;
    }

    public static boolean isSkipLabel(CharSequence value) {
        if (value == null) return false;
        String s = stripWhitespace(value);
        return !s.isEmpty() && s.length() <= 14 && isSkipLabelNormalized(s);
    }

    private static boolean matchSkipTextFast(String s, int len) {
        if (len < 3 || len > 10) return false;
        // Pattern A: \d{1,2}(秒|s)?\|?跳过(广告)?
        if (isDigit(s.charAt(0))) {
            int i = 1;
            if (i < len && isDigit(s.charAt(i))) i++;
            if (i < len && (s.charAt(i) == '秒' || s.charAt(i) == 's')) i++;
            if (i < len && s.charAt(i) == '|') i++;
            return endsWithSkipOptionalAd(s, i, len);
        }
        // Pattern B: 跳过\|?\d{1,2}(秒|s)?
        if (len >= 3 && s.charAt(0) == '跳' && s.charAt(1) == '过') {
            int i = 2;
            if (i < len && s.charAt(i) == '|') i++;
            if (i >= len || !isDigit(s.charAt(i))) return false;
            i++;
            if (i < len && isDigit(s.charAt(i))) i++;
            if (i < len && (s.charAt(i) == '秒' || s.charAt(i) == 's')) i++;
            return i == len;
        }
        return false;
    }

    private static boolean endsWithSkipOptionalAd(String s, int i, int len) {
        if (i + 2 != len && i + 4 != len) return false;
        if (s.charAt(i) != '跳' || s.charAt(i + 1) != '过') return false;
        return len - i == 2 || (s.charAt(i + 2) == '广' && s.charAt(i + 3) == '告');
    }

    public static boolean isExplicitRewardFlowText(CharSequence value) {
        if (value == null) return false;
        String s = stripWhitespace(value);
        return !s.isEmpty() && s.length() <= 60 && isExplicitRewardFlowNormalized(s);
    }

    public static boolean isAdCtaText(CharSequence value) {
        if (value == null) return false;
        String s = stripWhitespace(value);
        return !s.isEmpty() && s.length() <= 12 && isAdCtaNormalized(s);
    }

    /** Fast whitespace removal: returns the original String instance unchanged when no whitespace exists. */
    private static String stripWhitespace(CharSequence value) {
        int len = value.length();
        int firstDirty = -1;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || c == '\u00a0') {
                firstDirty = i;
                break;
            }
        }
        if (firstDirty < 0) {
            return value instanceof String ? (String) value : value.toString();
        }
        char[] out = new char[len];
        int w = 0;
        for (int i = 0; i < firstDirty; i++) out[w++] = value.charAt(i);
        for (int i = firstDirty; i < len; i++) {
            char c = value.charAt(i);
            if (!Character.isWhitespace(c) && c != '\u00a0') out[w++] = c;
        }
        return new String(out, 0, w);
    }

    private static int parseSec(String s) {
        try {
            int v = Integer.parseInt(s);
            return Math.max(0, Math.min(v, 90));
        } catch (Throwable t) {
            return 0;
        }
    }
}
