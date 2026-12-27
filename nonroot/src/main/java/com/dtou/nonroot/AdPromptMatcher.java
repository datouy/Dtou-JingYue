package com.dtou.nonroot;

import java.util.regex.Pattern;

/** Pure text matcher for Red Fruit's swipe-to-continue short-drama ad prompts. */
final class AdPromptMatcher {

    enum Prompt {
        NONE,
        SHORT,
        COUNTDOWN
    }

    private static final Pattern COUNTDOWN = Pattern.compile(
            ".*[0-9]+(?:秒|[sS])后.{0,12}上滑.*");
    private static final Pattern SHORT_FORWARD = Pattern.compile(
            ".*上滑.{0,3}继续.{0,3}观看.{0,3}短剧.*");
    private static final Pattern SHORT_CONTINUE_FIRST = Pattern.compile(
            ".*继续.{0,3}上滑.{0,3}观看.{0,3}短剧.*");

    private AdPromptMatcher() {
    }

    static Prompt match(CharSequence value) {
        if (value == null) return Prompt.NONE;
        String normalized = value.toString().replaceAll("\\s+", "");
        if (normalized.isEmpty()) return Prompt.NONE;
        if (COUNTDOWN.matcher(normalized).matches()) return Prompt.COUNTDOWN;
        if (SHORT_FORWARD.matcher(normalized).matches()
                || SHORT_CONTINUE_FIRST.matcher(normalized).matches()) {
            return Prompt.SHORT;
        }
        return Prompt.NONE;
    }
}
