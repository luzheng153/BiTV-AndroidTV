package com.dsfish.bilitv.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 回归测试：弹幕黑色描边宽度按字号固定比例缩放（12%），并有 2px 下限。
 */
public class DanmakuStrokeWidthTest {

    @Test
    public void strokeWidthScalesWithFontSizeAndKeepsMinimum() {
        // 小字号走 2px 下限
        assertEquals(2f, DanmakuView.baseStrokeWidthPx(10f), 0.001f);
        assertEquals(2f, DanmakuView.baseStrokeWidthPx(16f), 0.001f);
        // 24sp @ 320dpi = 48px 字号 -> 5.76px 描边
        assertEquals(5.76f, DanmakuView.baseStrokeWidthPx(48f), 0.001f);
        // 长弹幕缩字号后仍按同一比例缩放
        assertEquals(3.6f, DanmakuView.baseStrokeWidthPx(30f), 0.001f);
    }
}
