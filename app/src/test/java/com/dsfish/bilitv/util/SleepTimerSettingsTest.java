package com.dsfish.bilitv.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SleepTimerSettingsTest {

    private static final long NOW = 1_800_000_000_000L;

    @Before
    public void setUp() throws Exception {
        TestPrefs.install();
    }

    @After
    public void tearDown() throws Exception {
        TestPrefs.clear();
    }

    @Test
    public void schedulesAndClearsPersistedDeadline() {
        assertEquals(0, SleepTimerSettings.indexAt(NOW));
        SleepTimerSettings.scheduleMinutes(15, NOW);
        assertEquals(NOW + 15 * 60_000L, SleepTimerSettings.deadlineMsAt(NOW));
        assertEquals(1, SleepTimerSettings.indexAt(NOW));
        assertEquals(15 * 60_000L, SleepTimerSettings.remainingMs(NOW));
        assertEquals("剩余约 15 分钟", SleepTimerSettings.remainingLabel(NOW));

        SleepTimerSettings.scheduleMinutes(0, NOW);
        assertEquals(0L, SleepTimerSettings.deadlineMs());
        assertEquals(0, SleepTimerSettings.index());
        assertFalse(SleepTimerSettings.isExpired(NOW));
        assertEquals("", SleepTimerSettings.remainingLabel(NOW));
    }

    @Test
    public void remainingLabelRoundsUpToAvoidZeroMinuteLie() {
        SleepTimerSettings.scheduleMinutes(30, NOW);
        long nearlyThirty = NOW + 1000; // 已过去 1 秒，剩 29 分 59 秒
        assertEquals("剩余约 30 分钟", SleepTimerSettings.remainingLabel(nearlyThirty));
        assertEquals("剩余约 1 分钟", SleepTimerSettings.remainingLabel(NOW + 30 * 60_000L - 1000));
    }

    @Test
    public void expiryBoundaryAndPauseResumeSurvival() {
        SleepTimerSettings.scheduleMinutes(90, NOW);
        long end = NOW + 90 * 60_000L;
        assertFalse(SleepTimerSettings.isExpired(end - 1));
        assertEquals(5, SleepTimerSettings.indexAt(end - 1));
        assertTrue(SleepTimerSettings.isExpired(end));
        // 到点后档位显示为关闭(0)，但 deadlineMs 仍保留原值直到控制器执行完退出清理，防止 tick 误走「无定时」分支不退出
        assertEquals(0, SleepTimerSettings.indexAt(end));
        assertEquals(0, SleepTimerSettings.indexAt(end + 5000));
        assertEquals(end, SleepTimerSettings.deadlineMsAt(end));
        assertEquals(0L, SleepTimerSettings.remainingMs(end + 5000));
        assertEquals(0L, SleepTimerSettings.remainingMs(end));
    }

    @Test
    public void homePendingScheduleStartsCountdownOnlyOnEnteringPlayer() {
        SleepTimerSettings.scheduleOnPlayerEnter(15);
        assertEquals(15, SleepTimerSettings.pendingMinutes());
        assertEquals(1, SleepTimerSettings.indexAt(NOW));
        assertEquals(0L, SleepTimerSettings.deadlineMsAt(NOW));   // 首页尚未写入截止时间
        assertEquals("", SleepTimerSettings.remainingLabel(NOW));

        // 在首页逛了 20 分钟：定时未开始走字，也没有被当作过期清掉
        long enterAt = NOW + 20 * 60_000L;
        assertEquals(1, SleepTimerSettings.indexAt(enterAt));
        assertEquals(0L, SleepTimerSettings.deadlineMsAt(enterAt));

        // 进播放器消费待生效档位：从进播放器这一刻重新拥有完整 15 分钟
        SleepTimerSettings.applyPendingOnPlayerStart(enterAt);
        assertEquals(0, SleepTimerSettings.pendingMinutes());
        assertEquals(enterAt + 15 * 60_000L, SleepTimerSettings.deadlineMsAt(enterAt));
        assertEquals(1, SleepTimerSettings.indexAt(enterAt));

        // 选择关闭同时清掉 pending 与活跃 deadline
        SleepTimerSettings.scheduleOnPlayerEnter(30);
        assertEquals(30, SleepTimerSettings.pendingMinutes());
        SleepTimerSettings.clear();
        assertEquals(0, SleepTimerSettings.pendingMinutes());
        assertEquals(0L, SleepTimerSettings.deadlineMsAt(enterAt));
    }

    @Test
    public void warningLevelsFireOncePerStage() {
        assertEquals(0, SleepTimerSettings.warningLevel(60_001, false, false));
        assertEquals(1, SleepTimerSettings.warningLevel(60_000, false, false));
        assertEquals(0, SleepTimerSettings.warningLevel(30_000, true, false));
        assertEquals(2, SleepTimerSettings.warningLevel(10_000, true, false));
        // 从 11 秒直接卡到 5 秒（跳过了 60 秒提醒）：直接给 10 秒级提醒而不是两条一起刷
        assertEquals(2, SleepTimerSettings.warningLevel(5_000, false, false));
        assertEquals(0, SleepTimerSettings.warningLevel(5_000, true, true));
    }

    @Test
    public void absurdFutureDeadlineRejectedAsCorrupt() {
        SleepTimerSettings.scheduleMinutes(15, NOW + 48 * 3600 * 1000L);
        assertEquals(0L, SleepTimerSettings.deadlineMs());
        assertEquals(0, SleepTimerSettings.index());
        assertFalse(SleepTimerSettings.isExpired(NOW));
    }

    @Test
    public void minutesAtOutOfRangeFallsBackToZero() {
        assertEquals(0, SleepTimerSettings.minutesAt(-1));
        assertEquals(0, SleepTimerSettings.minutesAt(99));
        assertEquals(45, SleepTimerSettings.minutesAt(3));
    }
}
