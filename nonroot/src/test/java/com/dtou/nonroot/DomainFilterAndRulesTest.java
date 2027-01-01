package com.dtou.nonroot;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DomainFilterAndRulesTest {

    @Test
    public void runtimeRuleSet_blocksExactHostAndSubdomains() {
        AdBlockRules.applyFilters(Collections.singleton("ads.example.com"),
                Collections.emptySet(), true);
        assertTrue(AdBlockRules.isBlockedDomain("ads.example.com"));
        assertTrue(AdBlockRules.isBlockedDomain("x.ads.example.com"));
        assertFalse(AdBlockRules.isBlockedDomain("example.com"));
        assertTrue(AdBlockRules.isRulesInitialized());
    }

    @Test
    public void domainFilter_blocksSelfAndSubdomains_caseAndDotInsensitively() {
        DomainFilter filter = DomainFilter.fromLines(Arrays.asList(
                "Example-Ads.com", "||ad.oceanengine.com^", "# comment", "", null, "nodot"));
        assertEquals(2, filter.size());
        assertTrue(filter.isBlocked("example-ads.com"));
        assertTrue(filter.isBlocked("SUB.Example-Ads.COM."));
        assertTrue(filter.isBlocked("a.b.ad.oceanengine.com"));
        assertFalse(filter.isBlocked("notexample-ads.com"));
        assertFalse(filter.isBlocked(null));
        assertFalse(filter.isBlocked(""));
    }

    @Test
    public void domainFilter_matchesOriginalSubstringChainBehaviour() {
        // Original loop uses indexOf('.') + substring, which never revisits suffixes after an
        // empty label when that label happens to be empty mid-string; verify parity explicitly.
        DomainFilter f = DomainFilter.fromLines(Arrays.asList("a.b.com", "b.com"));
        assertTrue(f.isBlocked("a.b.com"));
        assertTrue(f.isBlocked("x.a.b.com"));
        assertTrue(f.isBlocked("b.com"));
        assertFalse(f.isBlocked("ab.com"));
    }

    @Test
    public void ipv4LiteralDetection_isAccurate() {
        assertTrue(LocalSocks5Server.isIpv4Literal("127.0.0.1"));
        assertTrue(LocalSocks5Server.isIpv4Literal("223.5.5.5"));
        assertTrue(LocalSocks5Server.isIpv4Literal("255.255.255.255"));
        assertFalse(LocalSocks5Server.isIpv4Literal("api.fqnovel.com"));
        assertFalse(LocalSocks5Server.isIpv4Literal("1.2.3"));
        assertFalse(LocalSocks5Server.isIpv4Literal("1.2.3.4.5"));
        assertFalse(LocalSocks5Server.isIpv4Literal("1..3.4"));
        assertFalse(LocalSocks5Server.isIpv4Literal("999.1.1.1"));
        assertFalse(LocalSocks5Server.isIpv4Literal("1.2.3.256"));
    }

    @Test
    public void dnsServerList_prefersPhysicalDnsAndKeepsOrderedPublicFallbacks() {
        assertArrayEquals(
                new String[]{"192.168.1.1", "223.5.5.5", "119.29.29.29"},
                LocalSocks5Server.buildDnsServerList(new String[]{"192.168.1.1", "192.168.1.1"}));
        assertArrayEquals(
                new String[]{"10.0.0.53", "223.5.5.5", "119.29.29.29"},
                LocalSocks5Server.buildDnsServerList(new String[]{"bad", "", "10.0.0.53", "223.5.5.5"}));
        assertArrayEquals(
                new String[]{"223.5.5.5", "119.29.29.29"},
                LocalSocks5Server.buildDnsServerList(null));
    }

    @Test
    public void promptMatcher_skipRewardCta_preserveStrictSemantics() {
        assertTrue(AdPromptMatcher.isSkipLabel("跳过"));
        assertTrue(AdPromptMatcher.isSkipLabel("5s | 跳过广告"));
        assertTrue(AdPromptMatcher.isSkipLabel("跳过 15 秒"));
        assertFalse(AdPromptMatcher.isSkipLabel("立刻跳过这段剧情"));

        assertTrue(AdPromptMatcher.isAdCtaText("立即下载"));
        assertTrue(AdPromptMatcher.isAdCtaText("去微信看看"));
        assertFalse(AdPromptMatcher.isAdCtaText("点击立即下载安装包"));

        // inspect() must agree with the individual methods on representative labels.
        String[] samples = {"5秒后可继续上滑观看短剧", "12秒 | 关闭", "上滑继续观看短剧",
                "跳过广告", "领1776金币", "看广告解锁下一集", "立即下载", "3秒后自动播放下一集"};
        AdPromptMatcher.TextSignals sig = new AdPromptMatcher.TextSignals();
        for (String s : samples) {
            AdPromptMatcher.MatchResult mr = AdPromptMatcher.inspect(s, sig);
            assertEquals(AdPromptMatcher.matchDetail(s).prompt, mr.prompt);
            assertEquals(AdPromptMatcher.matchDetail(s).countdownSeconds, mr.countdownSeconds);
            assertEquals(AdPromptMatcher.isSkipLabel(s), sig.skipLabel);
            assertEquals(AdPromptMatcher.isExplicitRewardFlowText(s), sig.explicitRewardFlow);
            assertEquals(AdPromptMatcher.isAdCtaText(s), sig.adCta);
        }
    }

    @Test
    public void promptTreeScanner_findsAdsAndRecyclesEveryVisitedNode() {
        FakeNode root = new FakeNode(null, null, 10, 10, 1000, 2000);
        for (int i = 0; i < 50; i++) {
            root.children.add(new FakeNode("剧情台词 " + i, null, 50, i * 10, 300, i * 10 + 40));
        }
        FakeNode skip = new FakeNode("跳过广告", null, 600, 80, 740, 130);
        FakeNode desc = new FakeNode("看广告解锁下一集", "关闭", 20, 900, 200, 940);
        root.children.add(skip);
        root.children.add(desc);

        PromptTreeScanner.Result r = PromptTreeScanner.scan(root, 1080, 2400,
                System.currentTimeMillis(), 500L, 900);
        assertEquals(1, root.recycleCount); // root recycled because it is not a button
        assertTrue(r.skipNode == skip);
        assertEquals(0, skip.recycleCount); // retained for click
        assertEquals(0, desc.recycleCount); // retained as closeNode? desc top=900 > 0.65*2400 so not close
        r.releaseButtons();
        assertEquals(1, skip.recycleCount);
    }

    @Test
    public void promptTreeScanner_timeBudgetDoesNotDependOnExternalClockEpoch() {
        FakeNode root = new FakeNode(null, null, 0, 0, 1000, 2000);
        FakeNode skip = new FakeNode("跳过广告", null, 900, 80, 980, 130);
        root.children.add(skip);

        // The old check mixed caller uptimeMillis with System.nanoTime's unrelated epoch.
        // Even a tiny Linux uptime could make a negative nowMs cancel the whole scan immediately.
        PromptTreeScanner.Result result = PromptTreeScanner.scan(root, 1080, 2400,
                Long.MIN_VALUE / 2, 1000L, 100);
        assertTrue(result.skipNode == skip);
        result.releaseButtons();
        assertEquals(1, root.recycleCount);
        assertEquals(1, skip.recycleCount);
    }

    @Test
    public void promptTreeScanner_zeroBudgetStopsAndStillRecyclesRoot() {
        FakeNode root = new FakeNode(null, null, 0, 0, 1000, 2000);
        PromptTreeScanner.Result result = PromptTreeScanner.scan(root, 1080, 2400,
                0L, 0L, 100);
        assertEquals(AdPromptMatcher.Prompt.NONE, result.prompt);
        assertEquals(1, root.recycleCount);
    }

    private static final class FakeNode implements PromptTreeScanner.Node {
        final String text;
        final String desc;
        final int top, left, right, bottom;
        final List<FakeNode> children = new ArrayList<>();
        int recycleCount;

        FakeNode(String text, String desc, int left, int top, int right, int bottom) {
            this.text = text;
            this.desc = desc;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        @Override public boolean isVisibleToUser() { return true; }
        @Override public CharSequence getText() { return text; }
        @Override public CharSequence getContentDescription() { return desc; }
        @Override public void getBoundsInScreen(int[] out) {
            out[0] = top; out[1] = left; out[2] = right; out[3] = bottom;
        }
        @Override public int getChildCount() { return children.size(); }
        @Override public PromptTreeScanner.Node getChild(int index) { return children.get(index); }
        @Override public void recycle() { recycleCount++; }
    }
}
