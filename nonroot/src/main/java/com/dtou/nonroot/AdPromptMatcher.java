package com.dtou.nonroot;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 红果广告提示文案识别（严格防误判：只匹配广告专属话术，绝不匹配正片剧情或“下一集”提示）。
 */
public final class AdPromptMatcher {

    public enum Prompt {
        NONE,
        SHORT,       // 立即上滑继续观看短剧（无强制倒计时或倒计时已到）
        COUNTDOWN    // 倒计时 X 秒后可继续（到时立即上滑）
    }

    // 如 “15秒后可继续上滑观看短剧” / “5s后可继续观看” / “3秒后自动关闭广告”
    private static final Pattern COUNTDOWN = Pattern.compile(
            ".*?(\\d{1,3})\\s*(?:秒|[sS])\\s*后.{0,16}(?:上滑|继续|关闭|跳过|观看|下一|返回).*");
    private static final Pattern COUNTDOWN_SHORT = Pattern.compile(
            ".*?(\\d{1,3})\\s*(?:秒|[sS])\\s*后.*");

    // “上滑继续观看短剧” / “上滑继续看短剧” / “向上滑动继续观看短剧” / “滑动继续观看”
    private static final Pattern SHORT_FORWARD = Pattern.compile(
            ".*(?:上滑|向上滑|向上滑动|滑动).{0,4}(?:继续|返回)?.{0,4}(?:看|观看|浏览)?.{0,4}(?:短剧|正片|视频|剧集|剧情).*");
    private static final Pattern SHORT_CONTINUE_FIRST = Pattern.compile(
            ".*(?:继续|可继续).{0,4}(?:上滑|滑动|向上滑).{0,6}(?:看|观看)?(?:短剧|正片)?.*");

    // 顶部跳过按钮文案：跳过、跳过广告、5秒跳过、5s | 跳过、5 | 跳过 等
    private static final Pattern SKIP_TEXT = Pattern.compile(
            "^(?:跳过(?:广告)?|广告跳过|\\d{1,2}(?:秒|s)?\\s*\\|?\\s*跳过(?:广告)?|跳过\\s*\\|?\\s*\\d{1,2}(?:秒|s)?)$");

    // 倒计时关闭标签：如 “12秒 | 关闭”、“12s后关闭”、“5秒后自动关闭”
    private static final Pattern CLOSE_COUNTDOWN = Pattern.compile(
            "^(\\d{1,3})\\s*(?:秒|[sS])\\s*(?:\\||后)?\\s*(?:关闭|跳过)$");

    /** 真正的「用户主动激励流程」文案：解锁剧集、看广告得奖励、奖励结算页等。 */
    private static final Pattern EXPLICIT_REWARD_FLOW = Pattern.compile(
            ".*(?:看广告解锁|观看广告解锁|看广告免费|观看广告免费|看广告得奖励|看广告领奖励|看完广告领|"
                    + "看完广告可|看完本视频|看完视频领|广告看完即可|观看完成后|再观看.{0,8}秒.{0,8}(?:奖励|领取|解锁)|"
                    + "恭喜获得|奖励已到账|领取成功|已发放到账户).*");

    public static final class MatchResult {
        public final Prompt prompt;
        public final int countdownSeconds;

        MatchResult(Prompt prompt, int countdownSeconds) {
            this.prompt = prompt;
            this.countdownSeconds = countdownSeconds;
        }
    }

    private AdPromptMatcher() {
    }

    public static Prompt match(CharSequence value) {
        return matchDetail(value).prompt;
    }

    public static MatchResult matchDetail(CharSequence value) {
        if (value == null) return new MatchResult(Prompt.NONE, 0);
        String normalized = stripWhitespace(value);
        if (normalized.isEmpty() || normalized.length() > 80) {
            return new MatchResult(Prompt.NONE, 0);
        }
        // 排除正片自身的“X秒后播放下一集 / X秒后自动预约 / 倍速”等正常提示
        if (normalized.contains("倍速") || normalized.contains("预约")
                || normalized.contains("播放下一") || normalized.contains("播放下部")
                || normalized.contains("领取") || normalized.contains("领奖励")
                || normalized.contains("领金币")) {
            return new MatchResult(Prompt.NONE, 0);
        }

        Matcher closeM = CLOSE_COUNTDOWN.matcher(normalized);
        if (closeM.matches()) {
            return new MatchResult(Prompt.COUNTDOWN, parseSec(closeM.group(1)));
        }

        Matcher m = COUNTDOWN.matcher(normalized);
        if (m.matches()) {
            // 必须包含广告场景关键词之一，防止正片字幕误匹配
            if (containsAdContext(normalized)) {
                return new MatchResult(Prompt.COUNTDOWN, parseSec(m.group(1)));
            }
        }
        m = COUNTDOWN_SHORT.matcher(normalized);
        if (m.matches() && normalized.contains("上滑")) {
            return new MatchResult(Prompt.COUNTDOWN, parseSec(m.group(1)));
        }
        if (SHORT_FORWARD.matcher(normalized).matches()
                || SHORT_CONTINUE_FIRST.matcher(normalized).matches()) {
            // 必须包含“短剧/正片/剧集/剧情”或明确“继续观看”，避免把普通上滑引导误判
            if (normalized.contains("短剧") || normalized.contains("正片")
                    || normalized.contains("继续观看") || normalized.contains("剧集")
                    || normalized.contains("剧情") || normalized.contains("返回")) {
                return new MatchResult(Prompt.SHORT, 0);
            }
        }
        return new MatchResult(Prompt.NONE, 0);
    }

    private static boolean containsAdContext(String s) {
        return s.contains("上滑") || s.contains("关闭") || s.contains("跳过")
                || s.contains("短剧") || s.contains("正片") || s.contains("广告");
    }

    public static boolean isSkipLabel(CharSequence value) {
        if (value == null) return false;
        String s = stripWhitespace(value);
        if (s.length() > 14) return false;
        return s.equals("跳过") || s.equals("跳过广告") || s.equals("关闭广告")
                || s.equals("跳过片头广告") || SKIP_TEXT.matcher(s).matches();
    }

    /**
     * 是否是用户主动发起的激励任务流程文案。
     * 注意：「领金币」「领1776金币」「立即领取」「领奖励」这类角标在开屏广告页和正片右侧挂件上同样存在，
     * 不能单独作为激励保护凭证；只有「看广告解锁 / 看完广告领奖励 / 奖励已到账」等完整动作闭环才算。
     */
    public static boolean isExplicitRewardFlowText(CharSequence value) {
        if (value == null) return false;
        String s = stripWhitespace(value);
        if (s.isEmpty() || s.length() > 60) return false;
        return EXPLICIT_REWARD_FLOW.matcher(s).matches();
    }

    /** 强广告落地特征：广告页常出现的行动按钮文案。 */
    public static boolean isAdCtaText(CharSequence value) {
        if (value == null) return false;
        String s = stripWhitespace(value);
        if (s.length() > 12) return false;
        return s.equals("立即下载") || s.equals("立即安装") || s.equals("查看详情")
                || s.equals("了解详情") || s.equals("立即抢购") || s.equals("立即购买")
                || s.equals("去逛逛") || s.equals("去微信看看") || s.equals("打开应用");
    }

    /** 快速去空白（避免 String.replaceAll 每次匹配都编译正则导致主线程卡顿）。 */
    private static String stripWhitespace(CharSequence value) {
        int len = value.length();
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (!Character.isWhitespace(c) && c != '\u00a0') sb.append(c);
        }
        return sb.toString();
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
