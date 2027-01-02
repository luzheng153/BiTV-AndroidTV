package com.dsfish.bilitv.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class UiTextsTest {

    @Test
    public void liveBadgeUnifiedEverywhere() {
        assertEquals("直播中", UiTexts.LIVE_BADGE_TEXT);
        assertEquals("直播中，按确定进入直播间", UiTexts.liveEntryContentDescription());
        assertFalse(UiTexts.liveEntryContentDescription().contains("正在直播"));
    }

    @Test
    public void codecOptionsAndNoteConsistent() {
        String[] opts = UiTexts.codecOptions();
        assertEquals(2, opts.length);
        assertEquals("HEVC / H.265（硬解）", opts[0]);
        assertEquals("AVC / H.264（硬解）", opts[1]);
        for (String o : opts) assertFalse(o.contains("优先"));
        assertFalse(UiTexts.CODEC_NOTE.contains("优先"));
        // 返回副本，外部修改不影响下一次调用
        opts[0] = "mutated";
        assertEquals("HEVC / H.265（硬解）", UiTexts.codecOptions()[0]);
    }

    @Test
    public void spaceAndLoginTextsExact() {
        assertEquals("投稿列表需要登录，按确定键登录", UiTexts.loginRequired("投稿列表"));
        assertEquals("该 UP 主暂无投稿视频", UiTexts.noUpVideos());
        assertEquals("该合集暂无视频", UiTexts.collectionEmptyText(true));
        assertEquals("该系列暂无视频", UiTexts.collectionEmptyText(false));
        assertEquals("取关", UiTexts.followButtonText(true));
        assertEquals("关注", UiTexts.followButtonText(false));
        assertEquals("已关注，按确定键取消关注", UiTexts.followContentDescription(true));
        assertEquals("未关注，按确定键关注", UiTexts.followContentDescription(false));
        assertEquals("已关注", UiTexts.followToastText(true));
        assertEquals("已取消关注", UiTexts.followToastText(false));
    }

    @Test
    public void unchangedHintsMatchLegacyStrings() {
        assertEquals("清晰度与解码未改变", UiTexts.unchangedHint("清晰度与解码"));
        assertEquals("画面比例未改变", UiTexts.unchangedHint("画面比例"));
        assertEquals("播放速度未改变", UiTexts.unchangedHint("播放速度"));
        assertEquals("循环模式未改变", UiTexts.unchangedHint("循环模式"));
        assertEquals("字幕轨道未改变", UiTexts.unchangedHint("字幕轨道"));
        assertEquals("字幕样式未改变", UiTexts.unchangedHint("字幕样式"));
        assertEquals("睡眠定时未改变", UiTexts.unchangedHint("睡眠定时"));
    }
}
