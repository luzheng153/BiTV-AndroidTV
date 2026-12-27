package com.dsfish.bilitv.player;

import java.util.ArrayList;
import java.util.List;

/**
 * 弱网频繁卡顿保护：统计 60 秒滑动窗口内的真实卡顿次数与累计卡顿时长。
 * 排除 seek 后 4 秒内的正常起播缓冲、小于 600ms 的瞬间缓冲抖动；
 * 每个视频条目最多自动降一次清晰度，避免一路降到 360P。
 * 纯 Java 实现，所有方法在播放器主线程调用，单测直接构造时间戳即可验证。
 */
final class RebufferGuard {

    static final long WINDOW_MS = 60_000L;
    static final int TRIGGER_COUNT = 4;
    static final long MIN_TOTAL_BUFFER_MS = 10_000L;
    static final long MIN_REBUFFER_MS = 600L;
    static final long SEEK_GRACE_MS = 4_000L;

    /** 元素为 long[]{startMs, durationMs} */
    private final List<long[]> events = new ArrayList<>();
    private long lastSeekAtMs = Long.MIN_VALUE;
    private boolean loweredOnce = false;

    void noteSeek(long nowMs) {
        lastSeekAtMs = nowMs;
    }

    void reset() {
        events.clear();
        lastSeekAtMs = Long.MIN_VALUE;
        loweredOnce = false;
    }

    boolean hasLowered() {
        return loweredOnce;
    }

    /**
     * 一次卡顿结束（重新进入 STATE_READY）时调用。
     *
     * @return true 表示达到阈值、本次应触发一次自动降档（同时把内部标记置为已触发）
     */
    boolean onRebufferEnd(long startMs, long endMs) {
        if (loweredOnce || startMs <= 0 || endMs <= startMs) return false;
        long dur = endMs - startMs;
        // seek 后紧接着的缓冲是正常重新填缓冲，不算弱网卡顿
        if (lastSeekAtMs != Long.MIN_VALUE
                && startMs >= lastSeekAtMs && startMs - lastSeekAtMs < SEEK_GRACE_MS) {
            return false;
        }
        if (dur < MIN_REBUFFER_MS) return false;

        pruneOlderThan(endMs - WINDOW_MS);
        events.add(new long[]{startMs, dur});
        if (events.size() < TRIGGER_COUNT) return false;

        long total = 0L;
        for (long[] e : events) total += e[1];
        if (total < MIN_TOTAL_BUFFER_MS) return false;

        loweredOnce = true;
        events.clear();
        return true;
    }

    private void pruneOlderThan(long cutoffMs) {
        for (int i = events.size() - 1; i >= 0; i--) {
            if (events.get(i)[0] < cutoffMs) events.remove(i);
        }
    }
}
