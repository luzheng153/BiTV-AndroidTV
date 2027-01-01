package com.dsfish.bilitv.player;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LiveBatchDrainTest {

    @Test
    public void drainBatchRespectsFrameBudgetAndClearsOutputEachRound() {
        ArrayBlockingQueue<String> queue = new ArrayBlockingQueue<>(300);
        for (int i = 0; i < 200; i++) queue.offer("msg-" + i);

        List<String> out = new ArrayList<>();
        out.add("stale");   // 验证 drainBatch 内部会先 clear
        assertEquals(60, PlayerDanmakuController.drainBatch(queue, out, 60));
        assertEquals(60, out.size());
        assertFalse(out.contains("stale"));
        assertEquals(140, queue.size());

        // 多次小批量直到清空
        int totalDrained = 60;
        while (true) {
            int n = PlayerDanmakuController.drainBatch(queue, out, 60);
            if (n == 0) break;
            totalDrained += n;
            assertTrue(n <= 60);
        }
        assertEquals(200, totalDrained);
        assertTrue(queue.isEmpty());
    }

    @Test
    public void liveDisplayTimeAddsPrefetchLeadAndClampsClock() {
        assertEquals(PlayerDanmakuController.LIVE_RENDER_LEAD_MS,
                PlayerDanmakuController.liveDisplayTime(1000L, 1000L));
        assertEquals(PlayerDanmakuController.LIVE_RENDER_LEAD_MS + 1200L,
                PlayerDanmakuController.liveDisplayTime(5000L, 3800L));
        assertEquals(PlayerDanmakuController.LIVE_RENDER_LEAD_MS,
                PlayerDanmakuController.liveDisplayTime(900L, 1000L));
    }

    @Test
    public void boundedOfferDropsOverflowWithoutBlockingAndDrainHandlesNull() {
        ArrayBlockingQueue<Integer> queue = new ArrayBlockingQueue<>(300);
        int accepted = 0;
        for (int i = 0; i < 500; i++) {
            if (queue.offer(i)) accepted++;
        }
        assertEquals(300, accepted);   // 超出部分非阻塞丢弃
        assertEquals(300, queue.size());

        assertEquals(0, PlayerDanmakuController.drainBatch(queue, new ArrayList<Integer>(), 0));
        assertEquals(300, queue.size()); // maxCount<=0 不消费队列
        List<String> nullOut = new ArrayList<>();
        assertEquals(0, PlayerDanmakuController.drainBatch(null, nullOut, 10));
    }
}
