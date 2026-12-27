package com.dsfish.bilitv.player;

import android.os.Handler;
import android.os.Looper;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

/**
 * B 站观看历史心跳与上报。
 * 直播不报；未登录不报；进入后先看 15 秒再报，避免点进去立刻退出留下记录。
 *
 * 收尾分两种：
 * - flushAndStop()：暂停 / 退出 / 播完 / 睡眠定时 / 切集前收尾——停止心跳，但把最后一次进度连同当前 aid/cid/ep
 *   快照提交进合并队列让它发出去（不再被随后的 stop/discard 立即清掉）；
 * - discardAndStop()：同一片原地从头重播等旧位置作废的场景——丢弃未发出的旧秒数，防止把进度往回写。
 */
final class PlayerHistoryReporter {

    interface Host {
        boolean isLive();

        long getAid();

        long getCid();

        long getEpId();

        /** 当前可上报的播放位置（毫秒）；播放器未就绪或为空时返回 -1。 */
        long getCurrentPositionMs();
    }

    /** 提交瞬间捕获的不可变快照：后台发送时不再读宿主字段，杜绝串 cid 或串新集。 */
    static final class Report {
        final long aid;
        final long cid;
        final long ep;
        final long sec;

        Report(long aid, long cid, long ep, long sec) {
            this.aid = aid;
            this.cid = cid;
            this.ep = ep;
            this.sec = Math.max(0L, sec);
        }

        /** 位置与归属是否完全一致（同秒同集才算重复收尾；暂停后 seek 到新位置时 sec 变化需允许再次 flush） */
        boolean samePositionAs(Report o) {
            return o != null && aid == o.aid && cid == o.cid && ep == o.ep && sec == o.sec;
        }
    }

    /**
     * 收尾去重器（纯 Java 无 Android 依赖，便于 JVM 单测）：
     * 只合并「同一位置」的重复 flush（如 onPause + onPlayWhenReadyChanged(false) 连发）；
     * 暂停后 seek 改变了秒数或切集改变了归属时，仍允许再次提交最终进度。
     */
    static final class LastFlushTracker {
        private Report lastFlushed;

        synchronized boolean markIfChanged(Report r) {
            if (r == null) return false;
            if (lastFlushed != null && lastFlushed.samePositionAs(r)) return false;
            lastFlushed = r;
            return true;
        }

        synchronized void reset() {
            lastFlushed = null;
        }
    }

    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HistoryCoalescer<Report> coalescer;
    private boolean on = false;
    private final LastFlushTracker flushTracker = new LastFlushTracker();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            reportProgress();
            if (on) handler.postDelayed(this, 15_000);
        }
    };

    PlayerHistoryReporter(Host host) {
        this.host = host;
        // 单飞合并执行器：底层仍走 Async.fire 不占前台 POOL，但同一时刻最多 1 条在途、最多 1 条待发送最新值
        this.coalescer = new HistoryCoalescer<>(new java.util.concurrent.Executor() {
            @Override
            public void execute(final Runnable command) {
                Async.fire(new Async.Task<Void>() {
                    @Override
                    public Void run() {
                        command.run();
                        return null;
                    }
                });
            }
        }, new HistoryCoalescer.Sender<Report>() {
            @Override
            public void send(Report r) throws Exception {
                // r 在 submit 时已完成快照，这里只发送快照本身
                if (r == null || (r.aid <= 0 && r.ep <= 0)) return;
                BiliApi.reportHistory(r.aid, r.cid, r.ep, r.sec);
            }
        });
    }

    /** 起播 / 继续播放时启动心跳；直播不报。 */
    void start() {
        if (host.isLive() || !Sp.isLogin()) return;
        if (on) return;   // 重复 STATE_READY（如缓冲恢复）不要把 15 秒首次上报计时反复清零
        on = true;
        flushTracker.reset();
        handler.removeCallbacks(tick);
        // 先看 15 秒再报，点进去立刻退出不会留下记录
        handler.postDelayed(tick, 15_000);
    }

    /** 仅停止心跳计时，不清除合并器里已经排队的最终上报（Activity 销毁时也走这里，保证退出前 flush 能发完）。 */
    void stop() {
        on = false;
        handler.removeCallbacks(tick);
    }

    /** 正常收尾：停心跳并提交最后一次进度快照，保留在合并队列里发送（仅位置未变的重复调用幂等）。 */
    void flushAndStop() {
        on = false;
        handler.removeCallbacks(tick);
        if (host.isLive() || !Sp.isLogin()) return;
        long posMs = host.getCurrentPositionMs();
        if (posMs <= 0) return;
        long aid = host.getAid();
        long cid = host.getCid();
        long ep = host.getEpId();
        if (aid <= 0 && ep <= 0) return;
        Report r = new Report(aid, cid, ep, posMs / 1000);
        if (!flushTracker.markIfChanged(r)) return;
        coalescer.submit(r);
    }

    /** 丢弃旧位置收尾：仅用于同一集原地 seek 回 0 重播等「旧进度作废」场景。 */
    void discardAndStop() {
        on = false;
        flushTracker.reset();
        handler.removeCallbacks(tick);
        coalescer.discardPending();
    }

    /** 把当前进度上报一次（提交时捕获 aid/cid/ep 快照）。 */
    void reportProgress() {
        long posMs = host.getCurrentPositionMs();
        if (posMs <= 0) return;
        reportSec(posMs / 1000);
    }

    /** 把指定秒数上报一次（单飞合并：弱网积压时只保留最新进度，不会重放旧进度）。 */
    void reportSec(long sec) {
        if (host.isLive() || !Sp.isLogin()) return;
        long aid = host.getAid();
        long cid = host.getCid();
        long ep = host.getEpId();
        if (aid <= 0 && ep <= 0) return;
        coalescer.submit(new Report(aid, cid, ep, sec));
    }

    void destroy() {
        stop();
        handler.removeCallbacksAndMessages(null);
    }
}
