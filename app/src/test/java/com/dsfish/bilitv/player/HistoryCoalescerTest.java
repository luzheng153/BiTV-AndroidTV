package com.dsfish.bilitv.player;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@SuppressWarnings("unchecked")
public class HistoryCoalescerTest {

    /** 手动驱动的 Executor：测试线程自己决定何时执行排队的任务，时序完全可控、不抖动 */
    private static final class ManualExecutor implements java.util.concurrent.Executor {
        final Queue<Runnable> tasks = new LinkedList<>();

        @Override
        public void execute(Runnable command) {
            tasks.offer(command);
        }

        boolean runNext() {
            Runnable r = tasks.poll();
            if (r == null) return false;
            r.run();
            return true;
        }

        void runAll() {
            int guard = 0;
            while (runNext()) {
                if (++guard > 1000) throw new AssertionError("drain loop never terminates");
            }
        }
    }

    @Test
    public void onlyOneTaskScheduledWhileInFlightAndCoalescesToLatest() {
        final ManualExecutor executor = new ManualExecutor();
        final List<Long> sent = new ArrayList<>();
        final HistoryCoalescer<Long>[] holder = new HistoryCoalescer[1];

        HistoryCoalescer<Long> coalescer = new HistoryCoalescer<>(executor, new HistoryCoalescer.Sender<Long>() {
            @Override
            public void send(Long sec) {
                sent.add(sec);
                // 第一次上报「在途」期间，连续来了多个新进度（模拟弱网 20 秒超时重试）
                if (sec == 10L) {
                    holder[0].submit(20L);
                    holder[0].submit(30L);
                    holder[0].submit(40L);
                    // 当前 drain 任务已从队列取出执行中：若 inFlight 生效未再提交新任务，队列应保持为空
                    assertEquals("在途期间不能重复排任务", 0, executor.tasks.size());
                }
            }
        });
        holder[0] = coalescer;

        coalescer.submit(10L);
        assertEquals(1, executor.tasks.size());
        executor.runAll();

        // 20/30 被合并丢弃，只补发最新的 40，绝不会把旧进度重放出去
        assertEquals(2, sent.size());
        assertEquals(Long.valueOf(10L), sent.get(0));
        assertEquals(Long.valueOf(40L), sent.get(1));
        assertTrue(executor.tasks.isEmpty());

        // 完成后 inFlight 复位，下一次提交仍能正常发送
        coalescer.submit(55L);
        executor.runAll();
        assertEquals(Long.valueOf(55L), sent.get(sent.size() - 1));
    }

    @Test
    public void senderFailureDoesNotStallFutureReports() {
        final ManualExecutor executor = new ManualExecutor();
        final List<Long> sent = new ArrayList<>();
        final int[] calls = {0};
        HistoryCoalescer<Long> coalescer = new HistoryCoalescer<>(executor, new HistoryCoalescer.Sender<Long>() {
            @Override
            public void send(Long sec) throws Exception {
                calls[0]++;
                if (calls[0] == 1) throw new java.io.IOException("timeout");
                sent.add(sec);
            }
        });

        coalescer.submit(100L);   // 第一条（100）发送时抛异常
        executor.runAll();
        assertEquals(1, calls[0]);
        assertEquals(0, sent.size());

        coalescer.submit(105L);   // 失败后 inFlight 必须已复位，新进度能继续发出
        executor.runAll();
        assertEquals(2, calls[0]);
        assertEquals(1, sent.size());
        assertEquals(Long.valueOf(105L), sent.get(0));

        coalescer.submit(200L);
        executor.runAll();
        assertEquals(Long.valueOf(200L), sent.get(1));
    }

    @Test
    public void discardPendingDropsQueuedOldProgressWhileKeepingInFlight() {
        final ManualExecutor executor = new ManualExecutor();
        final List<Long> sent = new ArrayList<>();
        final HistoryCoalescer<Long>[] holder = new HistoryCoalescer[1];
        HistoryCoalescer<Long> coalescer = new HistoryCoalescer<>(executor, new HistoryCoalescer.Sender<Long>() {
            @Override
            public void send(Long sec) {
                sent.add(sec);
                if (sec == 1800L) {
                    // 1800s 在途期间排入了旧视频的 1815s；此时用户切了新集并 stop()
                    holder[0].submit(1815L);
                    holder[0].discardPending();
                }
            }
        });
        holder[0] = coalescer;
        coalescer.submit(1800L);
        executor.runAll();

        // 只发出已开始处理的 1800，排队的 1815 被丢弃；新集随后上报 15s 正常发出
        assertEquals(1, sent.size());
        coalescer.submit(15L);
        executor.runAll();
        assertEquals(2, sent.size());
        assertEquals(Long.valueOf(15L), sent.get(1));
    }

    @Test
    public void sequentialSubmitsSendEachValueOnceAndIgnoreNull() {
        ManualExecutor executor = new ManualExecutor();
        final List<Long> sent = new ArrayList<>();
        HistoryCoalescer<Long> coalescer = new HistoryCoalescer<>(executor, new HistoryCoalescer.Sender<Long>() {
            @Override
            public void send(Long sec) {
                sent.add(sec);
            }
        });
        coalescer.submit(null);
        executor.runAll();
        assertTrue(sent.isEmpty());
        coalescer.submit(0L);
        executor.runAll();
        coalescer.submit(12L);
        executor.runAll();
        coalescer.submit(27L);
        executor.runAll();

        assertEquals(3, sent.size());
        assertEquals(Long.valueOf(0L), sent.get(0));
        assertEquals(Long.valueOf(12L), sent.get(1));
        assertEquals(Long.valueOf(27L), sent.get(2));
    }

    /**
     * 回归 v4.3.4 修复：退出/暂停「先 reportProgress 再 stop」时最终进度不再被 discard 清掉，
     * 且后台发送的是提交瞬间捕获的 aid/cid/ep/sec 快照，不受切集后宿主状态变化影响。
     */
    @Test
    public void flushedSnapshotSurvivesLaterStopAndKeepsOriginalSessionIds() {
        ManualExecutor executor = new ManualExecutor();
        final List<String> sent = new ArrayList<>();
        HistoryCoalescer<PlayerHistoryReporter.Report> coalescer =
                new HistoryCoalescer<>(executor, new HistoryCoalescer.Sender<PlayerHistoryReporter.Report>() {
                    @Override
                    public void send(PlayerHistoryReporter.Report r) {
                        sent.add(r.aid + ":" + r.cid + ":" + r.ep + ":" + r.sec);
                    }
                });

        // 模拟旧集 pos=345s 提交 flush，尚未轮询执行前宿主切到了新集（id 已变），且之后没有 discard
        PlayerHistoryReporter.Report snapshot = new PlayerHistoryReporter.Report(111L, 222L, 333L, 345L);
        coalescer.submit(snapshot);
        coalescer.submit(snapshot);   // onPause 与 onPlayWhenReadyChanged(false) 重复 flush 合并成一条
        assertEquals("重复提交同一个 flush 不应重复排队执行任务", 1, executor.tasks.size());
        executor.runAll();

        assertEquals(1, sent.size());
        assertEquals("111:222:333:345", sent.get(0));
    }

    /**
     * 回归：暂停时第一次 flush 后，若用户未恢复播放而是直接拖动/按左右键 seek 再退出，
     * 新的位置秒数必须能再次 flush；而同一位置连发的重复 flush 仍合并为一次。
     */
    @Test
    public void lastFlushTrackerAllowsPausedSeekButDeduplicatesSamePosition() {
        PlayerHistoryReporter.LastFlushTracker tracker = new PlayerHistoryReporter.LastFlushTracker();
        PlayerHistoryReporter.Report paused12 = new PlayerHistoryReporter.Report(10L, 20L, 0L, 12L);

        assertTrue("第一次暂停 flush 通过", tracker.markIfChanged(paused12));
        org.junit.Assert.assertFalse("同一暂停位置 onPause + 暂停回调重复 flush 被合并",
                tracker.markIfChanged(new PlayerHistoryReporter.Report(10L, 20L, 0L, 12L)));

        // 保持暂停向右快进 30 秒到 42s 后退出：位置变了，允许再次 flush
        PlayerHistoryReporter.Report seeked42 = new PlayerHistoryReporter.Report(10L, 20L, 0L, 42L);
        assertTrue("暂停后 seek 到新秒数必须允许重新上报", tracker.markIfChanged(seeked42));
        org.junit.Assert.assertFalse("相同新位置重复 flush 仍去重", tracker.markIfChanged(seeked42));

        // 恢复播放（start 重置 tracker）后停在同一秒也应允许再次上报
        tracker.reset();
        assertTrue(tracker.markIfChanged(seeked42));

        // 切到另一 cid 但秒数恰好相同：归属变了不算重复
        assertTrue(tracker.markIfChanged(new PlayerHistoryReporter.Report(10L, 99L, 0L, 42L)));
    }
}
