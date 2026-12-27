package com.dsfish.bilitv.player;

import java.util.concurrent.Executor;

/**
 * 观看历史上报单飞合并器（纯 Java、不依赖 Android，便于 JVM 单测）。
 *
 * 解决两个问题：
 * 1. 弱网下上报超时/重试超过心跳间隔时，旧任务在无界队列里无限积压；
 * 2. 网络恢复后把几分钟前的旧进度连续重放，把 B 站云端进度往回覆盖。
 *
 * 泛型 T 为提交时就绑定好全部上下文（如 aid/cid/ep/sec）的不可变快照：
 * 后台真正执行 send(T) 时绝不回头读播放器当前的 aid/cid，切集也不会串号。
 *
 * 规则：任何时刻最多只有 1 条上报在途；在途期间新进度只覆盖「待发送最新值」，
 * 中间值直接合并丢弃；发送失败也继续消费最新值，绝不卡死 inFlight 状态。
 */
final class HistoryCoalescer<T> {

    interface Sender<T> {
        void send(T item) throws Exception;
    }

    private final Executor executor;
    private final Sender<T> sender;

    private T nextItem;
    private boolean inFlight = false;

    HistoryCoalescer(Executor executor, Sender<T> sender) {
        this.executor = executor;
        this.sender = sender;
    }

    void submit(T item) {
        if (item == null) return;
        synchronized (this) {
            nextItem = item;
            if (!inFlight) {
                inFlight = true;
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        drainLoop();
                    }
                });
            }
        }
    }

    /**
     * 丢弃尚未开始发送的排队进度。
     * 注意：暂停 / 退出 / 播完 / 睡眠定时 / 切集前等「正常收尾」应走 flushAndStop（保留 nextItem 发完最后一次），
     * 只有同片原地重播等「旧位置已作废」场景才调用 discardPending()。
     */
    void discardPending() {
        synchronized (this) {
            nextItem = null;
        }
    }

    private void drainLoop() {
        for (;;) {
            final T item;
            synchronized (this) {
                if (nextItem == null) {
                    inFlight = false;
                    return;
                }
                item = nextItem;
                nextItem = null;
            }
            try {
                sender.send(item);
            } catch (Exception ignored) {
                // 单次上报失败静默跳过，继续发送后续最新进度，不影响后续循环
            }
        }
    }
}
