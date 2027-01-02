package com.dsfish.bilitv.ui;

import android.content.Context;

import com.dsfish.bilitv.R;

/**
 * 全局统一文案：登录引导、加载失败、UP 主空间、直播角标、设置项编码与未改变提示。
 * 纯 Java 拼装部分不依赖 Android Context，可直接跑 JVM 单元测试。
 */
public final class UiTexts {

    /** 直播角标与入口描述统一使用「直播中」，与卡片 badge 一致，不再混用「正在直播」。 */
    public static final String LIVE_BADGE_TEXT = "直播中";

    /** 编解码选项共用说明：两边都是「只用所选编码，无轨道才自动换另一种」，不再出现「优先」字样误导。 */
    public static final String CODEC_NOTE =
            "选哪种编码就只用哪种；该编码没有可用轨道/流时才会自动换另一种。";

    private UiTexts() {
    }

    /** 未登录空态：<功能>需要登录，按确定键登录 */
    public static String loginRequired(String feature) {
        return feature + "需要登录，按确定键登录";
    }

    /** 加载失败空态：第一行统一重试提示，第二行给接口原因 */
    public static String loadFailed(Context context, String message) {
        return context.getString(R.string.load_failed) + "\n" + message;
    }

    /** 首页设置与播放器设置共用的解码方式选项；返回新数组避免调用方改串共享常量 */
    public static String[] codecOptions() {
        return new String[]{"HEVC / H.265（硬解）", "AVC / H.264（硬解）"};
    }

    public static String liveEntryContentDescription() {
        return LIVE_BADGE_TEXT + "，按确定进入直播间";
    }

    public static String noUpVideos() {
        return "该 UP 主暂无投稿视频";
    }

    public static String collectionEmptyText(boolean season) {
        return "该" + (season ? "合集" : "系列") + "暂无视频";
    }

    public static String followButtonText(boolean followed) {
        return followed ? "取关" : "关注";
    }

    public static String followContentDescription(boolean followed) {
        return followed ? "已关注，按确定键取消关注" : "未关注，按确定键关注";
    }

    public static String followToastText(boolean target) {
        return target ? "已关注" : "已取消关注";
    }

    /** 设置子面板点确定但未改任何选项时的统一提示 */
    public static String unchangedHint(String label) {
        return label + "未改变";
    }
}
