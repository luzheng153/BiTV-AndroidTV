package com.dsfish.bilitv.api;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DanmakuSegmentMergeTest {

    private static Danmaku.Item item(long t, int mode, String text) {
        Danmaku.Item it = new Danmaku.Item();
        it.timeMs = t;
        it.mode = mode;
        it.text = text;
        it.color = 0xFFFFFF;
        return it;
    }

    private static int countAtOrBefore(List<Danmaku.Item> list, long pos) {
        int n = 0;
        for (Danmaku.Item it : list) if (it.timeMs <= pos) n++;
        return n;
    }

    private static int firstGreaterThan(List<Danmaku.Item> list, long pos) {
        int lo = 0, hi = list.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (list.get(mid).timeMs <= pos) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    @Test
    public void mergeSortedItemsPreservesOrderDedupsAndDoesNotMutateInputs() {
        List<Danmaku.Item> base = new ArrayList<>();
        base.add(item(100, 1, "a"));
        base.add(item(300, 1, "b"));
        base.add(item(500, 1, "c"));

        List<Danmaku.Item> extra = new ArrayList<>();
        extra.add(item(200, 1, "x"));       // 插入到中间
        extra.add(item(300, 1, "b"));       // 完全重复 -> 去重
        extra.add(item(300, 4, "b-top"));   // 同时间不同 mode -> 保留
        extra.add(item(400, 1, "y"));

        List<Danmaku.Item> merged = Danmaku.mergeSortedItems(base, extra);
        assertEquals(6, merged.size());
        assertEquals(100L, merged.get(0).timeMs);
        assertEquals(200L, merged.get(1).timeMs);
        for (int i = 1; i < merged.size(); i++) {
            assertTrue(merged.get(i - 1).timeMs <= merged.get(i).timeMs);
        }
        // 入参未被修改
        assertEquals(3, base.size());
        assertEquals(4, extra.size());
    }

    @Test
    public void incrementalCursorSkipsPastItemsIncludingLateArrivingSegment() {
        // 模拟 DanmakuView：当前已播放到 370000ms（第 2 段刚开始），游标在第一条 timeMs > lastPos 的元素
        List<Danmaku.Item> base = new ArrayList<>();
        for (long t = 0; t <= 360000; t += 30000) base.add(item(t, 1, "seg1-" + t));

        long lastPos = 370000L;
        int oldProcessed = countAtOrBefore(base, lastPos);

        List<Danmaku.Item> seg2 = new ArrayList<>();
        // 段内包含部分早于当前播放点的弹幕（网络慢到达）和未来弹幕
        for (long t = 360000; t <= 720000; t += 60000) seg2.add(item(t, 1, "seg2-" + t));
        List<Danmaku.Item> combined = Danmaku.mergeSortedItems(base, seg2);
        // 等价于 DanmakuView 中的 lowerBound(lastPos + 1)：游标前必须恰好是所有已过去（<=lastPos）的弹幕
        int newNextIndex = firstGreaterThan(combined, lastPos);
        assertEquals(countAtOrBefore(combined, lastPos), newNextIndex);
        assertTrue(newNextIndex >= oldProcessed);
        assertTrue(newNextIndex >= 1 && combined.get(newNextIndex - 1).timeMs <= lastPos);
        if (newNextIndex < combined.size()) {
            assertTrue(combined.get(newNextIndex).timeMs > lastPos);
        }
    }

    @Test
    public void handlesNullAndEmpty() {
        List<Danmaku.Item> base = new ArrayList<>();
        base.add(item(1, 1, "only"));
        assertEquals(1, Danmaku.mergeSortedItems(base, null).size());
        assertEquals(1, Danmaku.mergeSortedItems(base, new ArrayList<Danmaku.Item>()).size());
        assertEquals(1, Danmaku.mergeSortedItems(null, base).size());
        assertEquals(0, Danmaku.mergeSortedItems(null, null).size());
    }
}
