package com.dtou.nonroot;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AdPromptMatcherTest {

    @Test
    public void coinBadgeOnSplash_isNotProtectedAsRewardFlow() {
        // 开屏广告页的金币红包角标：绝不能触发「用户激励保护」放行
        assertFalse(AdPromptMatcher.isExplicitRewardFlowText("领1776金币"));
        assertFalse(AdPromptMatcher.isExplicitRewardFlowText("领金币"));
        assertFalse(AdPromptMatcher.isExplicitRewardFlowText("立即领取"));
        assertFalse(AdPromptMatcher.isExplicitRewardFlowText("24440"));

        // 角标上的倒计时字样也不能被误判成上滑倒计时
        assertEquals(AdPromptMatcher.Prompt.NONE, AdPromptMatcher.match("领1776金币"));
        assertEquals(AdPromptMatcher.Prompt.NONE, AdPromptMatcher.match("领取金币后关闭"));
    }

    @Test
    public void realUserRewardFlow_isRecognized() {
        assertTrue(AdPromptMatcher.isExplicitRewardFlowText("看广告解锁下一集"));
        assertTrue(AdPromptMatcher.isExplicitRewardFlowText("观看广告解锁"));
        assertTrue(AdPromptMatcher.isExplicitRewardFlowText("看完广告领奖励"));
        assertTrue(AdPromptMatcher.isExplicitRewardFlowText("恭喜获得 50 金币"));
        assertTrue(AdPromptMatcher.isExplicitRewardFlowText("奖励已到账"));
    }

    @Test
    public void shortAdAndCountdownPrompts_work() {
        assertEquals(AdPromptMatcher.Prompt.SHORT, AdPromptMatcher.match("上滑继续观看短剧"));
        AdPromptMatcher.MatchResult cd = AdPromptMatcher.matchDetail("5秒后可继续上滑观看短剧");
        assertEquals(AdPromptMatcher.Prompt.COUNTDOWN, cd.prompt);
        assertEquals(5, cd.countdownSeconds);
        assertEquals(AdPromptMatcher.Prompt.COUNTDOWN, AdPromptMatcher.match("12秒 | 关闭"));
    }

    @Test
    public void normalDramaHints_areNotTreatedAsAds() {
        assertEquals(AdPromptMatcher.Prompt.NONE, AdPromptMatcher.match("3秒后自动播放下一集"));
        assertEquals(AdPromptMatcher.Prompt.NONE, AdPromptMatcher.match("预约下一季"));
        assertEquals(AdPromptMatcher.Prompt.NONE, AdPromptMatcher.match("1.0x 倍速"));
    }
}
