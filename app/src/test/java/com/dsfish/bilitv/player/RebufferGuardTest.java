package com.dsfish.bilitv.player;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RebufferGuardTest {

    private static void pushEvent(RebufferGuard g, long start, long dur, boolean[] hit) {
        hit[0] = g.onRebufferEnd(start, start + dur);
    }

    @Test
    public void triggersOnceWhenCountAndDurationThresholdsMet() {
        RebufferGuard g = new RebufferGuard();
        boolean[] hit = new boolean[1];
        pushEvent(g, 10_000, 3_000, hit); assertFalse(hit[0]);
        pushEvent(g, 20_000, 3_000, hit); assertFalse(hit[0]);
        pushEvent(g, 30_000, 3_000, hit); assertFalse(hit[0]);
        // 第 4 次：总卡顿 12s，达到 10s 阈值
        pushEvent(g, 40_000, 3_000, hit);
        assertTrue(hit[0]);
        assertTrue(g.hasLowered());
        // 同一条流不再连续降档
        pushEvent(g, 50_000, 5_000, hit);
        assertFalse(hit[0]);
    }

    @Test
    public void ignoresShortBlipsAndLowTotalDuration() {
        RebufferGuard g = new RebufferGuard();
        // 5 次微抖动，每次 400ms：都不到 MIN_REBUFFER_MS
        for (int i = 0; i < 5; i++) assertFalse(g.onRebufferEnd(10_000 + i * 2_000L, 10_400 + i * 2_000L));
        // 4 次但累计不到 10s
        for (int i = 0; i < 4; i++) {
            assertFalse(g.onRebufferEnd(30_000 + i * 3_000L, 31_800 + i * 3_000L));
        }
        // 再来一次较长的才凑够总时长
        assertTrue(g.onRebufferEnd(45_000, 50_000));
    }

    @Test
    public void slidingWindowPrunesOldEvents() {
        RebufferGuard g = new RebufferGuard();
        // 第 1 次在 t=1s（持续 4s），第 2 次在 30s；到 t=61s 结束时，t=1s 已滑出 60s 窗口，窗口内不足 4 次
        assertFalse(g.onRebufferEnd(1, 4_001));
        assertFalse(g.onRebufferEnd(30_000, 34_000));
        assertFalse(g.onRebufferEnd(61_000, 66_000));
        assertFalse(g.onRebufferEnd(70_000, 75_000));
        // 窗口内新发生的事件累计够 4 次后触发
        assertTrue(g.onRebufferEnd(80_000, 86_000));
    }

    @Test
    public void eventsInsideSeekGraceAreIgnored() {
        RebufferGuard g = new RebufferGuard();
        g.noteSeek(100_000);
        // seek 后 1s / 3s 内的两次长卡顿都在宽限期内，不计入次数
        assertFalse(g.onRebufferEnd(101_000, 108_000));
        assertFalse(g.onRebufferEnd(102_000, 109_000));
        // 宽限期外连续 3 次，累计 11s 仍因只有 3 次而不触发，第 4 次触发
        assertFalse(g.onRebufferEnd(105_000, 109_000));
        assertFalse(g.onRebufferEnd(112_000, 116_000));
        assertFalse(g.onRebufferEnd(120_000, 124_000));
        assertTrue(g.onRebufferEnd(130_000, 134_000));
    }

    @Test
    public void seekGraceBoundaryAndResetAreExact() {
        RebufferGuard g = new RebufferGuard();
        g.noteSeek(100_000);
        assertFalse(g.onRebufferEnd(103_999, 110_000));   // 差 3.999s，仍在宽限期
        // 宽限期外三次每次 3.2s，还差一点到 10s
        assertFalse(g.onRebufferEnd(104_000, 107_200));
        assertFalse(g.onRebufferEnd(110_000, 113_200));
        assertFalse(g.onRebufferEnd(116_000, 119_200));
        assertTrue(g.onRebufferEnd(122_000, 125_500));

        g.reset();
        assertTrue(!g.hasLowered());
        assertFalse(g.onRebufferEnd(200_000, 204_000));
    }
}
