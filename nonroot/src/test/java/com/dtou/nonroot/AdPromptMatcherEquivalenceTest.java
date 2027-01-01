package com.dtou.nonroot;

import org.junit.Test;

import java.util.Random;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Guards the allocation-free scanner against semantic drift from the documented regexes. */
public class AdPromptMatcherEquivalenceTest {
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
    private static final Pattern REWARD = Pattern.compile(
            ".*(?:看广告解锁|观看广告解锁|看广告免费|观看广告免费|看广告得奖励|看广告领奖励|看完广告领|"
                    + "看完广告可|看完本视频|看完视频领|广告看完即可|观看完成后|再观看.{0,8}秒.{0,8}(?:奖励|领取|解锁)|"
                    + "恭喜获得|奖励已到账|领取成功|已发放到账户).*");

    @Test
    public void whitespacePathStillAppliesExclusionTerms() {
        String text = "5 秒后可继续上滑观看短剧 预约下一季";
        AdPromptMatcher.TextSignals signals = new AdPromptMatcher.TextSignals();
        AdPromptMatcher.MatchResult fast = AdPromptMatcher.inspect(text, signals);
        AdPromptMatcher.MatchResult reference = reference(text);

        assertEquals(reference.prompt, fast.prompt);
        assertEquals(reference.countdownSeconds, fast.countdownSeconds);
        assertFalse(signals.explicitRewardFlow);
    }

    @Test
    public void optimizedInspectionMatchesOriginalRulesAcrossGeneratedLabels() {
        String[] tokens = {
                " ", "\t", "1", "12", "120", "秒", "s", "S", "后", "|", "倍速", "预约",
                "播放下一", "播放下部", "领取", "领奖励", "领金币", "跳过", "广告", "关闭", "上滑",
                "滑动", "向上滑", "继续", "观看", "看", "短剧", "正片", "视频", "剧集", "剧情",
                "返回", "下一", "看广告解锁", "恭喜获得", "奖励已到账", "领取成功", "立即下载",
                "去微信看看", "x", "。"
        };
        Random random = new Random(0x44544f55L);
        AdPromptMatcher.TextSignals signals = new AdPromptMatcher.TextSignals();
        for (int sample = 0; sample < 20000; sample++) {
            StringBuilder value = new StringBuilder();
            int count = 1 + random.nextInt(9);
            for (int i = 0; i < count; i++) value.append(tokens[random.nextInt(tokens.length)]);
            String text = value.toString();

            AdPromptMatcher.MatchResult expected = reference(text);
            AdPromptMatcher.MatchResult actual = AdPromptMatcher.inspect(text, signals);
            String message = "label=" + text;
            assertEquals(message, expected.prompt, actual.prompt);
            assertEquals(message, expected.countdownSeconds, actual.countdownSeconds);
            assertEquals(message, expectedSkip(text), signals.skipLabel);
            assertEquals(message, expectedReward(text), signals.explicitRewardFlow);
            assertEquals(message, expectedCta(text), signals.adCta);
        }
    }

    private static AdPromptMatcher.MatchResult reference(String value) {
        String s = strip(value);
        if (s.isEmpty() || s.length() > 80 || s.contains("倍速") || s.contains("预约")
                || s.contains("播放下一") || s.contains("播放下部") || s.contains("领取")
                || s.contains("领奖励") || s.contains("领金币")) return result(AdPromptMatcher.Prompt.NONE, 0);
        java.util.regex.Matcher close = CLOSE_COUNTDOWN.matcher(s);
        if (close.matches()) return result(AdPromptMatcher.Prompt.COUNTDOWN, clamp(close.group(1)));
        java.util.regex.Matcher countdown = COUNTDOWN.matcher(s);
        if (countdown.matches() && (s.contains("上滑") || s.contains("关闭") || s.contains("跳过")
                || s.contains("短剧") || s.contains("正片") || s.contains("广告"))) {
            return result(AdPromptMatcher.Prompt.COUNTDOWN, clamp(countdown.group(1)));
        }
        java.util.regex.Matcher shortCountdown = COUNTDOWN_SHORT.matcher(s);
        if (shortCountdown.matches() && s.contains("上滑")) {
            return result(AdPromptMatcher.Prompt.COUNTDOWN, clamp(shortCountdown.group(1)));
        }
        if ((SHORT_FORWARD.matcher(s).matches() || SHORT_CONTINUE_FIRST.matcher(s).matches())
                && (s.contains("短剧") || s.contains("正片") || s.contains("继续观看")
                || s.contains("剧集") || s.contains("剧情") || s.contains("返回"))) {
            return result(AdPromptMatcher.Prompt.SHORT, 0);
        }
        return result(AdPromptMatcher.Prompt.NONE, 0);
    }

    private static boolean expectedSkip(String value) {
        String s = strip(value);
        if (s.length() > 14) return false;
        return s.equals("跳过") || s.equals("跳过广告") || s.equals("关闭广告")
                || s.equals("跳过片头广告") || SKIP_TEXT.matcher(s).matches();
    }

    private static boolean expectedReward(String value) {
        String s = strip(value);
        return !s.isEmpty() && s.length() <= 60 && REWARD.matcher(s).matches();
    }

    private static boolean expectedCta(String value) {
        String s = strip(value);
        if (s.length() > 12) return false;
        return s.equals("立即下载") || s.equals("立即安装") || s.equals("查看详情")
                || s.equals("了解详情") || s.equals("立即抢购") || s.equals("立即购买")
                || s.equals("去逛逛") || s.equals("去微信看看") || s.equals("打开应用");
    }

    private static String strip(String value) {
        int length = value.length();
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            if (!Character.isWhitespace(c) && c != '\u00a0') out.append(c);
        }
        return out.toString();
    }

    private static AdPromptMatcher.MatchResult result(AdPromptMatcher.Prompt prompt, int seconds) {
        return new AdPromptMatcher.MatchResult(prompt, seconds);
    }

    private static int clamp(String value) {
        return Math.max(0, Math.min(90, Integer.parseInt(value)));
    }
}
