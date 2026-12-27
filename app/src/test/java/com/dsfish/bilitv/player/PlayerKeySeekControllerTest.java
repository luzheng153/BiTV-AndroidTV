package com.dsfish.bilitv.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PlayerKeySeekControllerTest {

    @Test
    public void longVideoAcceleratesInThreeStages() {
        long dur = 60 * 60_000L; // 60 分钟长视频：满速 240 秒/秒
        // 极短按住保底单击步长 10 秒
        assertEquals(10_000L, PlayerKeySeekController.keySeekOffsetFor(0L, dur));
        assertEquals(10_000L, PlayerKeySeekController.keySeekOffsetFor(100L, dur));
        // 0~2 秒：60 秒/秒
        assertEquals(60_000L, PlayerKeySeekController.keySeekOffsetFor(1_000L, dur));
        assertEquals(120_000L, PlayerKeySeekController.keySeekOffsetFor(2_000L, dur));
        // 2~5 秒：120 秒/秒
        assertEquals(240_000L, PlayerKeySeekController.keySeekOffsetFor(3_000L, dur));
        assertEquals(480_000L, PlayerKeySeekController.keySeekOffsetFor(5_000L, dur));
        // 5 秒后：240 秒/秒
        assertEquals(1_680_000L, PlayerKeySeekController.keySeekOffsetFor(10_000L, dur));
    }

    @Test
    public void shortAndMediumVideosCapMaxRateSmoothly() {
        long shortDur = 8 * 60_000L; // 8 分钟：封顶 60 秒/秒，第 2、3 段同速连续
        assertEquals(60_000L, PlayerKeySeekController.keySeekOffsetFor(1_000L, shortDur));
        assertEquals(120_000L, PlayerKeySeekController.keySeekOffsetFor(2_000L, shortDur));
        assertEquals(180_000L, PlayerKeySeekController.keySeekOffsetFor(3_000L, shortDur));
        assertEquals(300_000L, PlayerKeySeekController.keySeekOffsetFor(5_000L, shortDur));
        assertEquals(600_000L, PlayerKeySeekController.keySeekOffsetFor(10_000L, shortDur));

        long midDur = 20 * 60_000L; // 20 分钟：封顶 120 秒/秒
        assertEquals(120_000L, PlayerKeySeekController.keySeekOffsetFor(2_000L, midDur));
        assertEquals(360_000L, PlayerKeySeekController.keySeekOffsetFor(4_000L, midDur));
        assertEquals(480_000L, PlayerKeySeekController.keySeekOffsetFor(5_000L, midDur));
        assertEquals(1_080_000L, PlayerKeySeekController.keySeekOffsetFor(10_000L, midDur));

        // 未知时长按长视频处理
        assertEquals(1_680_000L, PlayerKeySeekController.keySeekOffsetFor(10_000L, 0L));
        // 负按住时长兜底
        assertEquals(10_000L, PlayerKeySeekController.keySeekOffsetFor(-500L, midDur));
    }
}
