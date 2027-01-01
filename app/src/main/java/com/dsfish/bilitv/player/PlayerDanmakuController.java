package com.dsfish.bilitv.player;

import android.app.Activity;

import com.dsfish.bilitv.api.Danmaku;
import com.dsfish.bilitv.api.LiveDanmaku;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.DanmakuBlockSettings;
import com.dsfish.bilitv.util.DmSettings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * 弹幕会话：
 * - 普通视频/番剧：优先按 6 分钟分段接口（seg.so，WBI 签名）懒加载当前段 + 预取下一段，失败自动回退 list.so 全池；
 * - 直播：WebSocket 实时弹幕进入有界后台队列，在逐帧回调里按帧合批消费，避免热门房间每条弹幕 post 主线程。
 */
final class PlayerDanmakuController {

    interface Host {
        boolean isLive();

        long getRoomId();

        boolean isForeground();

        boolean isDestroyed();

        boolean isFinishing();

        /** 每帧回调：弹幕位置 + 底部进度条刷新 */
        void onFrame(long frameTimeNanos);
    }

    /** 直播待上屏队列上限：超出直接丢弃（弹幕丢几条无所谓，不能拖垮主线程和内存） */
    private static final int LIVE_QUEUE_CAPACITY = 300;
    /** 每帧最多消费的直播弹幕条数 */
    private static final int LIVE_BATCH_PER_FRAME = 60;
    /**
     * 直播弹幕入队后预留的预渲染提前量：给后台贴图线程留出栅格化时间，
     * 到点上屏时直接命中 LRU，避免直播高峰每条弹幕都在 UI 线程同步光栅化。
     */
    static final long LIVE_RENDER_LEAD_MS = 350L;
    /** 分段模式普通进度推进时的段检查间隔（seek 跳变时立即检查，不受此限） */
    private static final long SEG_CHECK_INTERVAL_MS = 1500L;
    /** 预取链最多连续跨过多少个空段继续预取（防止片尾超长真空一路请求到结束，又不在常规空段处断链） */
    private static final int MAX_CONSEC_EMPTY_SEGMENTS = 3;

    private final Activity activity;
    private final DanmakuView view;
    private final Host host;

    private boolean loopRunning = false;
    private final android.view.Choreographer.FrameCallback frameCallback =
            new android.view.Choreographer.FrameCallback() {
                @Override
                public void doFrame(long frameTimeNanos) {
                    host.onFrame(frameTimeNanos);
                    if (loopRunning) {
                        android.view.Choreographer.getInstance().postFrameCallback(this);
                    }
                }
            };

    private volatile LiveDanmaku liveDanmaku;
    private Async.Job dmFallbackJob;
    private final Map<Integer, Async.Job> segJobs = new HashMap<>();
    private final Set<Integer> dmSegDone = new HashSet<>();
    private final Set<Integer> dmSegLoading = new HashSet<>();
    private final Set<Integer> dmSegEmpty = new HashSet<>();
    private boolean segMode = false;
    /** 直播后台线程写、主线程按帧读取的有界阻塞队列 */
    private final BlockingQueue<Danmaku.Item> liveQueue = new ArrayBlockingQueue<>(LIVE_QUEUE_CAPACITY);
    private final List<Danmaku.Item> liveDrainBuffer = new ArrayList<>();

    private long liveClockStart = 0;
    private long dmOid = 0;
    private boolean dmLoaded = false;
    private long lastSegCheckAt = 0;
    private long lastDmPos = -1;

    PlayerDanmakuController(Activity activity, DanmakuView view, Host host) {
        this.activity = activity;
        this.view = view;
        this.host = host;
    }

    void startLoop() {
        if (loopRunning) return;
        loopRunning = true;
        android.view.Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    void stopLoop() {
        loopRunning = false;
        android.view.Choreographer.getInstance().removeFrameCallback(frameCallback);
    }

    void applySettings(boolean on, int sizeSp, int alpha, int max) {
        if (view != null) view.applySettings(on, sizeSp, alpha, max);
    }

    void refreshBlockFilter() {
        if (view != null) view.refreshBlockFilter();
    }

    void update(long pos) {
        if (view == null) return;
        if (host.isLive()) {
            // 直播：每帧先合批消费一小撮实时弹幕（最多 60 条），多余积压在下帧或丢弃
            drainBatch(liveQueue, liveDrainBuffer, LIVE_BATCH_PER_FRAME);
            if (!liveDrainBuffer.isEmpty()) {
                view.addItemsBatch(liveDrainBuffer);
                liveDrainBuffer.clear();
            }
            view.update(pos);
            return;
        }

        view.update(pos);

        // 点播分段懒加载：仅在主线程调用（seg 集合无需加锁）
        if (segMode && dmLoaded && !host.isDestroyed()) {
            long now = android.os.SystemClock.elapsedRealtime();
            boolean seekJump = lastDmPos >= 0 && Math.abs(pos - lastDmPos) > 4000L;
            lastDmPos = pos;
            if (!seekJump && now - lastSegCheckAt < SEG_CHECK_INTERVAL_MS) return;
            lastSegCheckAt = now;
            final long oid = dmOid;
            int curSeg = (int) (Math.max(0L, pos) / Danmaku.SEGMENT_MS) + 1;
            if (!dmSegDone.contains(curSeg)) {
                requestSegment(oid, curSeg);
            } else {
                maybePrefetchNext(oid, curSeg);
            }
        }
    }

    /**
     * 纯函数：是否在当前已就位段 curSeg 之后预取 curSeg+1。
     * - curSeg+1 已加载或正在加载则不重复请求；
     * - 允许跨过连续空段继续预取（否则空段后的那一段只能等播放跨界后冷拉，段首弹幕空窗），
     *   但连续空段数达到 maxConsecEmpty 后暂停链式预取，避免片尾超长无弹幕区间空跑网络。
     */
    static boolean shouldPrefetchNext(Set<Integer> done, Set<Integer> loading, Set<Integer> empty,
                                      int curSeg, int maxConsecEmpty) {
        int next = curSeg + 1;
        if (done.contains(next) || loading.contains(next)) return false;
        int emptyRun = 0;
        for (int s = curSeg; s >= 1 && emptyRun < maxConsecEmpty; s--) {
            if (!empty.contains(s)) break;
            emptyRun++;
        }
        return emptyRun < maxConsecEmpty;
    }

    private void maybePrefetchNext(long oid, int curSeg) {
        if (shouldPrefetchNext(dmSegDone, dmSegLoading, dmSegEmpty, curSeg, MAX_CONSEC_EMPTY_SEGMENTS)) {
            requestSegment(oid, curSeg + 1);
        }
    }

    /** 有界队列按帧限量消费（纯 JDK 操作，便于 JVM 单测）：返回实际取出的条数。 */
    static <T> int drainBatch(BlockingQueue<T> queue, List<T> out, int maxCount) {
        out.clear();
        if (queue == null || maxCount <= 0) return 0;
        for (int i = 0; i < maxCount; i++) {
            T item = queue.poll();
            if (item == null) break;
            out.add(item);
        }
        return out.size();
    }

    /** 直播弹幕上屏时间 = 收到时刻 + 预渲染提前量（纯函数，便于单测）。 */
    static long liveDisplayTime(long nowElapsedMs, long clockStartMs) {
        return Math.max(0L, nowElapsedMs - clockStartMs) + LIVE_RENDER_LEAD_MS;
    }

    void resetVideoState() {
        cancelSegmentJobs();
        liveQueue.clear();
        dmOid = 0;
        dmLoaded = false;
        segMode = false;
        lastDmPos = -1;
        lastSegCheckAt = 0;
        if (view != null) view.clear();
    }

    long getLiveClockStart() {
        return liveClockStart;
    }

    /** 视频 / 番剧弹幕：先尝试 seg.so 第 1 段（≤6 分钟短片一段即全量），失败回退 list.so。 */
    void loadVideo(final long oid) {
        if (view == null || oid <= 0 || host.isLive()) return;
        if (oid == dmOid && dmLoaded) return;      // 同一集只是换清晰度，不用重拉
        cancelSegmentJobs();
        dmOid = oid;
        dmLoaded = false;
        segMode = false;
        lastDmPos = -1;
        lastSegCheckAt = 0;
        view.clear();
        requestSegment(oid, 1);
    }

    private void cancelSegmentJobs() {
        for (Async.Job j : segJobs.values()) {
            if (j != null) j.cancel();
        }
        segJobs.clear();
        dmSegLoading.clear();
        // 必须同步清空已加载记录：否则同一 PlayerActivity 切到第二个视频时 seg=1 会被误判为「已加载」而永久跳过！
        dmSegDone.clear();
        dmSegEmpty.clear();
        if (dmFallbackJob != null) {
            dmFallbackJob.cancel();
            dmFallbackJob = null;
        }
    }

    private void requestSegment(final long oid, final int segIdx) {
        if (view == null || oid != dmOid || host.isLive() || host.isDestroyed()) return;
        if (dmSegDone.contains(segIdx) || dmSegLoading.contains(segIdx)) return;
        dmSegLoading.add(segIdx);
        final long startAt = android.os.SystemClock.elapsedRealtime();
        Async.Job job = Async.go(activity, new Async.Task<List<Danmaku.Item>>() {
            @Override
            public List<Danmaku.Item> run() throws Exception {
                return Danmaku.prepareForDisplay(Danmaku.segment(oid, segIdx));
            }
        }, new Async.Callback<List<Danmaku.Item>>() {
            @Override
            public void onSuccess(List<Danmaku.Item> items) {
                segJobs.remove(segIdx);
                dmSegLoading.remove(segIdx);
                if (host.isDestroyed() || oid != dmOid || view == null || host.isLive()) return;
                dmSegDone.add(segIdx);
                if (items == null || items.isEmpty()) dmSegEmpty.add(segIdx);
                if (segIdx == 1) {
                    segMode = true;
                    dmLoaded = true;
                    view.setPreparedData(items);
                    // 下一帧 tick 会按真实进度驱动 view.update(pos)，这里不强行 update(0)
                    // 第 1 段即使为空（片头真空段）也继续预取第 2 段，不再直接断链
                    maybePrefetchNext(oid, 1);
                } else if (segMode) {
                    view.appendPreparedSegmentData(items);
                    // 只有空段结果才继续往后接力预取（非空段交给 update 按当前播放位置预取下一段，避免一路全片预取）
                    if (items == null || items.isEmpty()) {
                        maybePrefetchNext(oid, segIdx);
                    }
                    com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku seg merged oid=" + oid
                            + " seg=" + segIdx + " totalNow=" + view.totalCount());
                }
            }

            @Override
            public void onError(Exception e) {
                segJobs.remove(segIdx);
                dmSegLoading.remove(segIdx);
                if (host.isDestroyed() || oid != dmOid || view == null || host.isLive()) return;
                // 第 1 段失败需回退 pool（W 级记日志进诊断）；后续段/预取失败不致命，仅记 I 日志
                if (segIdx == 1) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "danmaku seg fail oid=" + oid + " seg=" + segIdx + " " + e);
                } else {
                    com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku seg fail oid=" + oid + " seg=" + segIdx + " " + e);
                }
                // 失败也标记已处理，避免每 1.5 秒无限重试同一段拖垮网络
                dmSegDone.add(segIdx);
                if (segIdx == 1 && !segMode) {
                    loadLegacyPool(oid);
                }
            }
        });
        segJobs.put(segIdx, job);
        if (segIdx == 1) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku seg loading oid=" + oid + " seg=1");
        }
    }

    /** seg.so 不可用时回退到原有 list.so + comment.xml 双通道实时弹幕池。 */
    private void loadLegacyPool(final long oid) {
        if (dmFallbackJob != null) dmFallbackJob.cancel();
        dmFallbackJob = Async.go(activity, new Async.Task<List<Danmaku.Item>>() {
            @Override
            public List<Danmaku.Item> run() throws Exception {
                return Danmaku.prepareForDisplay(Danmaku.list(oid));
            }
        }, new Async.Callback<List<Danmaku.Item>>() {
            @Override
            public void onSuccess(List<Danmaku.Item> items) {
                if (host.isDestroyed() || oid != dmOid || view == null || host.isLive()) return;
                dmLoaded = true;
                segMode = false;
                view.setPreparedData(items);
                com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku legacy fallback oid=" + oid
                        + " total=" + items.size() + " " + DmSettings.summary());
            }

            @Override
            public void onError(Exception e) {
                com.dsfish.bilitv.AppLog.w("BiliTV", "danmaku load failed oid=" + oid + " " + e);
            }
        });
    }

    /** 直播实时弹幕：WebSocket 线程只入队（不阻塞、不 post 主线程），主线程按帧合批消费。 */
    void startLive() {
        if (view == null || !host.isLive() || host.getRoomId() <= 0) return;
        if (!host.isForeground() || host.isDestroyed() || host.isFinishing()) return;
        if (liveDanmaku != null) return;
        view.clear();
        liveQueue.clear();
        liveDrainBuffer.clear();
        liveClockStart = android.os.SystemClock.elapsedRealtime();
        final LiveDanmaku client = new LiveDanmaku();
        liveDanmaku = client;
        client.start(host.getRoomId(), new LiveDanmaku.Listener() {
            @Override
            public void onDanmaku(String text, int mode, int color) {
                // 校验来源：旧连接已 stop/reconnect 后的迟到回调直接丢弃，不污染当前房间队列
                if (liveDanmaku != client || text == null || text.isEmpty()) return;
                // 命中屏蔽词的直播弹幕直接丢弃，不入队也不占内存
                if (DanmakuBlockSettings.isBlocked(text)) return;
                Danmaku.Item it = new Danmaku.Item();
                // 延迟 350ms 上屏：先进入 DanmakuView 的未来时间窗，由后台预渲染线程缓存贴图
                it.timeMs = liveDisplayTime(android.os.SystemClock.elapsedRealtime(), liveClockStart);
                it.mode = mode;
                it.color = color;
                it.text = text;
                // 队列满时非阻塞丢弃，绝不在网络回调线程或主线程上造成积压雪崩
                liveQueue.offer(it);
            }

            @Override
            public void onState(String state) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku " + state);
            }
        });
    }

    void reconnectLive() {
        if (view == null || !host.isLive() || host.getRoomId() <= 0) return;
        if (!host.isForeground() || host.isDestroyed() || host.isFinishing()) return;
        stopLive();
        startLive();
    }

    void stopLive() {
        if (liveDanmaku != null) {
            liveDanmaku.stop();
            liveDanmaku = null;
        }
        liveQueue.clear();
        liveDrainBuffer.clear();
    }

    void releaseCache() {
        if (view != null) view.releaseCache();
    }

    void destroy() {
        stopLoop();
        cancelSegmentJobs();
        if (dmFallbackJob != null) {
            dmFallbackJob.cancel();
            dmFallbackJob = null;
        }
        stopLive();
    }
}
