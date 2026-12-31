package com.dsfish.bilitv.player;

import com.dsfish.bilitv.api.Danmaku;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 回归测试：同文弹幕合并后仍只显示原文字，不再在末尾拼接「×重复次数」。
 */
public class DanmakuDisplayTextTest {

    @Test
    public void mergedDanmakuDoesNotShowRepeatSuffix() {
        Danmaku.Item item = new Danmaku.Item();
        item.text = "前方高能";
        item.repeat = 23;
        assertEquals("前方高能", DanmakuView.displayText(item));

        item.repeat = 1;
        assertEquals("前方高能", DanmakuView.displayText(item));
    }
}