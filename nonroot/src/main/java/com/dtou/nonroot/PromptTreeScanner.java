package com.dtou.nonroot;

import java.util.ArrayDeque;

/**
 * Pure-Java accessibility tree scanner for ad prompts. Decoupled from Android framework types so the
 * exact traversal, text matching, coordinate rules and node-recycling behaviour can be unit-tested
 * and benchmarked deterministically on the JVM.
 *
 * Ownership contract: the scanner takes ownership of every child returned by getChild() and of the
 * root reference passed in; non-selected nodes are recycled once inspected, and selected button nodes
 * are recycled by the caller via {@link Result#releaseButtons()}.
 */
public final class PromptTreeScanner {

    public interface Node {
        boolean isVisibleToUser();
        CharSequence getText();
        CharSequence getContentDescription();
        /** Fills out[0]=top, out[1]=left, out[2]=right, out[3]=bottom. */
        void getBoundsInScreen(int[] out);
        int getChildCount();
        Node getChild(int index);
        void recycle();
    }

    public static final class Result {
        public AdPromptMatcher.Prompt prompt = AdPromptMatcher.Prompt.NONE;
        public int countdownSeconds = 0;
        public Node skipNode;
        public Node closeNode;
        public boolean hasAdBadge;
        public boolean hasAdCta;
        public boolean hasExplicitRewardFlow;
        public boolean hasMainHomeTabs;
        public boolean hasCloseableAd;
        public boolean hasStrongAdOverlay;

        public void releaseButtons() {
            Node s = skipNode;
            Node c = closeNode;
            skipNode = null;
            closeNode = null;
            if (s != null) s.recycle();
            if (c != null && c != s) c.recycle();
        }
    }

    private PromptTreeScanner() {
    }

    public static Result scan(Node root, int screenW, int screenH, long nowMs,
                              long timeBudgetMs, int maxNodes) {
        Result out = new Result();
        if (root == null) return out;
        ArrayDeque<Node> queue = new ArrayDeque<>();
        try {
            queue.add(root);
            int visited = 0;
            boolean shortFound = false;
            int maxCountdown = -1;
            int homeTabHits = 0;
            // Measure the budget against one monotonic clock. Callers supply nowMs from an
            // Android clock whose epoch need not match System.nanoTime(), especially under JVM
            // unit tests and on vendor kernels. Mixing those epochs made the budget ineffective.
            final long startedAtNs = System.nanoTime();
            final long budgetNs = timeBudgetMs <= 0L
                    ? 0L
                    : (timeBudgetMs >= Long.MAX_VALUE / 1_000_000L
                    ? Long.MAX_VALUE : timeBudgetMs * 1_000_000L);
            AdPromptMatcher.TextSignals sig = new AdPromptMatcher.TextSignals();
            int[] bounds = new int[4];

            while (!queue.isEmpty() && visited < maxNodes) {
                if ((visited & 63) == 0
                        && (budgetNs == 0L || System.nanoTime() - startedAtNs > budgetNs)) break;
                Node node = queue.removeFirst();
                if (node == null) continue;
                visited++;
                boolean keepNode = false;
                try {
                    if (node.isVisibleToUser()) {
                        CharSequence t = node.getText();
                        CharSequence d = node.getContentDescription();
                        if (t != null || d != null) {
                            String ts = trimJava(t);
                            String ds = trimJava(d);
                            if (!ts.isEmpty() || !ds.isEmpty()) {
                                AdPromptMatcher.MatchResult m1 = AdPromptMatcher.inspect(t, sig);
                                boolean reward = sig.explicitRewardFlow;
                                boolean skip = sig.skipLabel;
                                boolean cta = sig.adCta;

                                AdPromptMatcher.MatchResult m2 = AdPromptMatcher.inspect(d, sig);
                                if (sig.explicitRewardFlow) reward = true;
                                if (sig.skipLabel) skip = true;
                                if (sig.adCta) cta = true;

                                // Original matchAny(t, d): t wins when t has any prompt.
                                AdPromptMatcher.Prompt chosenPrompt =
                                        m1.prompt != AdPromptMatcher.Prompt.NONE ? m1.prompt : m2.prompt;
                                int chosenCd = m1.prompt != AdPromptMatcher.Prompt.NONE
                                        ? m1.countdownSeconds : m2.countdownSeconds;

                                if (chosenPrompt == AdPromptMatcher.Prompt.COUNTDOWN) {
                                    if (chosenCd > maxCountdown) maxCountdown = chosenCd;
                                } else if (chosenPrompt == AdPromptMatcher.Prompt.SHORT) {
                                    shortFound = true;
                                }
                                if (reward) out.hasExplicitRewardFlow = true;

                                if (homeTabHits < 2 && isHomeTab(ts, ds)) {
                                    node.getBoundsInScreen(bounds);
                                    if (bounds[0] > screenH * 0.80f) homeTabHits++;
                                }

                                if (ts.equals("广告") || ds.equals("广告")
                                        || ts.equals("广告·") || ds.equals("广告标识")) {
                                    node.getBoundsInScreen(bounds);
                                    if (bounds[0] < screenH * 0.75f) out.hasAdBadge = true;
                                }

                                if (cta) {
                                    node.getBoundsInScreen(bounds);
                                    if (bounds[0] > screenH * 0.18f) out.hasAdCta = true;
                                }

                                if (out.skipNode == null && skip) {
                                    node.getBoundsInScreen(bounds);
                                    if (bounds[0] < screenH * 0.45f) {
                                        out.skipNode = node;
                                        keepNode = true;
                                    }
                                }

                                if (out.closeNode == null) {
                                    boolean explicitCloseText = ts.equals("关闭") || ts.equals("关闭广告")
                                            || ts.equals("关闭贴片") || ds.equals("关闭") || ds.equals("关闭广告")
                                            || ds.equals("点击关闭") || ts.equals("关闭广告推荐");
                                    boolean xDesc = ds.equals("关闭") || ds.equals("关闭广告")
                                            || ds.equalsIgnoreCase("close");
                                    if (explicitCloseText || xDesc) {
                                        node.getBoundsInScreen(bounds);
                                        if ((explicitCloseText && bounds[0] < screenH * 0.65f)
                                                || (xDesc && (bounds[2] >= screenW * 0.70 || bounds[1] <= screenW * 0.12)
                                                && bounds[0] < screenH * 0.35f
                                                && bounds[2] - bounds[1] < screenW * 0.2f)) {
                                            out.closeNode = node;
                                            if (out.skipNode != node) keepNode = true;
                                        }
                                    }
                                }
                            }
                        }
                    }

                    int cc = node.getChildCount();
                    for (int i = 0; i < cc; i++) {
                        Node child = node.getChild(i);
                        if (child != null) queue.addLast(child);
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (node != root && !keepNode) {
                        try {
                            node.recycle();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }

            if (maxCountdown >= 0) {
                out.prompt = AdPromptMatcher.Prompt.COUNTDOWN;
                out.countdownSeconds = maxCountdown;
            } else if (shortFound) {
                out.prompt = AdPromptMatcher.Prompt.SHORT;
            }

            out.hasMainHomeTabs = homeTabHits >= 2;
            out.hasCloseableAd = out.closeNode != null
                    && (out.hasAdBadge || out.hasAdCta || out.prompt == AdPromptMatcher.Prompt.COUNTDOWN);
            out.hasStrongAdOverlay = out.hasAdBadge && out.hasAdCta;
            return out;
        } finally {
            for (Node queued : queue) {
                if (queued != root && queued != out.skipNode && queued != out.closeNode) {
                    try {
                        queued.recycle();
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (root != out.skipNode && root != out.closeNode) {
                try {
                    root.recycle();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean isHomeTab(String ts, String ds) {
        return ts.equals("首页") || ds.equals("首页")
                || ts.equals("剧场") || ds.equals("剧场")
                || ts.equals("我的") || ds.equals("我的");
    }

    private static String trimJava(CharSequence cs) {
        if (cs == null) return "";
        if (cs instanceof String) {
            String s = (String) cs;
            int n = s.length();
            if (n == 0 || (s.charAt(0) > ' ' && s.charAt(n - 1) > ' ')) return s;
            return s.trim();
        }
        return cs.toString().trim();
    }
}
