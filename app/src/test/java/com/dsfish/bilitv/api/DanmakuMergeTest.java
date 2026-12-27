package com.dsfish.bilitv.api;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DanmakuMergeTest {

    private static Danmaku.Item item(long timeMs, int mode, String text) {
        Danmaku.Item it = new Danmaku.Item();
        it.timeMs = timeMs;
        it.mode = mode;
        it.color = 0xFFFFFF;
        it.text = text;
        return it;
    }

    @Test
    public void mergesSameTextWithinWindowKeepingFirstTimestamp() {
        List<Danmaku.Item> src = new ArrayList<>();
        src.add(item(1000, 1, "前方高能"));
        src.add(item(1500, 1, "好耶"));
        src.add(item(2000, 1, "前方高能"));
        src.add(item(3000, 1, "前方高能"));
        src.add(item(8000, 1, "普通弹幕"));

        List<Danmaku.Item> out = Danmaku.mergeDuplicates(src, 8000L);
        assertEquals(3, out.size());
        // 首条时间轴不变、repeat=3
        assertEquals(1000L, out.get(0).timeMs);
        assertEquals("前方高能", out.get(0).text);
        assertEquals(3, out.get(0).repeat);
        // 列表仍按时间严格升序（供 lowerBound 二分）
        assertTrue(out.get(0).timeMs < out.get(1).timeMs && out.get(1).timeMs < out.get(2).timeMs);
        assertEquals(1, out.get(1).repeat);

        // 不修改入参，重复合并幂等
        assertEquals(1, src.get(0).repeat);
        List<Danmaku.Item> out2 = Danmaku.mergeDuplicates(src, 8000L);
        assertEquals(3, out2.size());
        assertEquals(3, out2.get(0).repeat);
    }

    @Test
    public void separatesModesAndTimeWindowsAndCapsAt99() {
        List<Danmaku.Item> src = new ArrayList<>();
        src.add(item(0, 1, "1"));          // 滚动
        src.add(item(500, 5, "1"));        // 顶部（不同模式，不合并）
        src.add(item(1000, 4, "1"));       // 底部（不同模式，不合并）
        src.add(item(20000, 1, "1"));      // 超过 8 秒窗口，另起一组
        assertEquals(4, Danmaku.mergeDuplicates(src, 8000L).size());

        List<Danmaku.Item> many = new ArrayList<>();
        for (int i = 0; i < 120; i++) many.add(item(i * 100L, 1, "刷屏"));
        List<Danmaku.Item> merged = Danmaku.mergeDuplicates(many, 8000L);
        assertEquals(2, merged.size());   // 99 + 21
        assertEquals(99, merged.get(0).repeat);
        assertEquals(21, merged.get(1).repeat);
    }
}
