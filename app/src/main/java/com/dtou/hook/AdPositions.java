package com.dtou.hook;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 广告位 / 场景键清单。
 *
 * 设计原则：
 *  - 被动展示的广告位 → 拦截；
 *  - 用户主动触发的激励 / 金币位 → 放行（Dragon 基线默认拦截未登记位置，
 *    所以激励位必须显式登记在 PRESERVED 中；畅听基线只拦已登记黑名单）。
 */
public final class AdPositions {

    private AdPositions() {
    }

    /** Dragon 基线（番茄小说 / 红果短剧 / 红果漫剧）被动广告位。 */
    public static final Set<String> DRAGON_BLOCKED = unmodifiable(
            // 阅读器 / 主页
            "splash_ad",
            "page_front_ad",
            "page_middle_ad",
            "page_end_ad",
            "reader_banner",
            "reader_text_link_ad",
            "reader_disconnected_ad",
            "reader_ad_for_sati",
            "video_reader_ad",
            "series_pause_ad",
            // 评论 / 故事 / 创作者 / 短视频进度条
            "comment_list_ad",
            "series_comment_ad",
            "story_ad",
            "creator_ad",
            "processed_ad",
            // 横屏短剧 / 短剧信息流 / 听书
            "landscape_short_series_ad",
            "landscape_short_series_pause_ad",
            "short_series_ad",
            "short_series_banner",
            // 短剧一集播完、切下一集前的「完播贴片」广告（含互动游戏广告）。
            "play_end_patch_ad",
            "audio_info_flow_ad",
            "audio_patch_ad",
            // 红果推荐流
            "recommend_video"
    );

    /** Dragon 基线用户主动激励 / 金币位：广告位过滤器放行，原流程照常运行。 */
    public static final Set<String> DRAGON_PRESERVED = unmodifiable(
            "reader_gold_coin_popup",
            "video_tts_ad",
            "video_voice_ad",
            "video_reward_gift_ad",
            "video_reader_end_urge_update",
            "gold_coin_reward_box_other",
            "gold_coin_reward_box_welfare",
            "gold_coin_reward_dialog_ad_audio_page",
            "gold_coin_reward_dialog_ad_general",
            "gold_coin_reward_dialog_ad_open_treasure",
            "video_gold_coin_reward_dialog_audio_page",
            "video_gold_coin_reward_dialog_general",
            "video_gold_coin_reward_dialog_open_treasure",
            "listen_coin",
            "video_coin_ad",
            "video_chapter_front",
            "video_chapter_middle",
            "video_book_download",
            "video_comic_book_download",
            "video_reader_ad_free_dialog",
            "video_reader_auto_page_turn",
            "video_reader_offline_reading",
            "video_reading_latest_chapter",
            "video_short_story"
    );

    /**
     * 番茄畅听（com.xs.fm）被动广告位。
     * 注意：以下位置是「内容流可用性开关」，拦截会让页面整体空白，刻意不列入：
     * audio_patch_pre_ad / book_mall_feed_ad / music_feed_ad / music_immersive_ad。
     */
    public static final Set<String> XSFM_BLOCKED = unmodifiable(
            "splash_ad",
            "page_front_ad",
            "page_middle_ad",
            "reader_banner",
            "audio_patch_ad",
            "audio_info_flow",
            "mini_game_config",
            "free_ad_enter",
            "audio_info_flow_ad",
            "audio_patch_chapter_ad",
            "audio_patch_pause_ad",
            "audio_patch_wakeup_ad"
    );

    /** 番茄畅听 Lynx 广告场景键（AdLynxHelper.checkIfRitAvailable 拦截）。 */
    public static final Set<String> XSFM_LYNX_SCENES = unmodifiable(
            "reader_lynx_video_ad",
            "reading_video_ad",
            "series_lynx_video_ad",
            "landing_video_ad"
    );

    /** checkIfRitAvailable 的「校检不通过」返回值（宿主自己的失败分支常量）。 */
    public static final String LYNX_RIT_DISABLED = "ad_available_check_rit_disenable";

    /** 番茄畅听激励 / 金币类位置放行。 */
    public static final Set<String> XSFM_PRESERVED = unmodifiable(
            "reward_ad",
            "reward_video_ad",
            "video_reward_gift_ad",
            "gold_coin_reward_dialog_ad_general",
            "listen_coin"
    );

    private static Set<String> unmodifiable(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }
}
