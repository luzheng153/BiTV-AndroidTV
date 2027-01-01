package com.dsfish.bilitv.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.LruCache;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;

import com.dsfish.bilitv.api.Danmaku;
import com.dsfish.bilitv.util.DanmakuBlockSettings;
import com.dsfish.bilitv.util.DmSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * 弹幕渲染层：直接画在视频上方，不拦截遥控器按键。
 *
 * 位置完全由播放进度驱动 —— 每帧调用 update(playerPosition)，
 * 所以暂停时弹幕会跟着停住，快进/快退后自动重新对齐。
 *
 * 性能（针对 S905L 这类低端盒子）：
 * - 文字在「上屏那一刻」渲染成一张贴图并缓存，之后每帧只做 drawBitmap，
 *   避免每帧对 10 条弹幕做 20 次描边文字光栅化（描边文字在 HWUI 里走路径渲染，最费）；
 * - 只重绘画面顶部 80% 的弹幕区，不惊动视频下方的整块窗口；
 * - 进度不变（暂停）且没有新增/移除时直接跳过重绘。
 *
 * 规则：
 * - 滚动弹幕匀速横穿屏幕（7 秒走完屏宽），同一行不重叠；
 * - 所有弹幕统一使用设置里的字号（含超长弹幕，不再自动缩字），黑色描边随字号等比缩放；
 * - 顶部 / 底部弹幕居中停留 4 秒；
 * - 同屏条数达到上限时，新弹幕直接丢弃（不排队），保证不超上限；
 * - 只画在画面上方 80% 区域，不压住底部控制条。
 */
public class DanmakuView extends View {

    /** 滚动弹幕横穿屏幕耗时 */
    private static final float SCROLL_MS = 7000f;
    /** 顶部 / 底部弹幕停留时长 */
    private static final long FIXED_MS = 4000L;
    /** 行高 = 字号 × 该系数 */
    private static final float ROW_RATIO = 1.35f;
    /**
     * 弹幕黑色描边宽度 = 字号 × 该系数。
     * 参考 PiliPlus 安卓版弹幕描边（1.5 逻辑像素 / 15 逻辑像素字号 = 10%），
     * 这里取 12% 让描边在亮画面和浅色文字上更醒目；描边随设置字号按同一比例缩放。
     */
    private static final float STROKE_RATIO = 0.12f;
    /** 最小描边宽度（px）：小字号仍保留清晰黑边 */
    private static final float MIN_STROKE_WIDTH_PX = 2f;
    /** 只占用画面上方 80% */
    private static final float AREA_RATIO = 0.80f;
    /** 底部固定弹幕占几行 */
    private static final int BOTTOM_ROWS = 3;
    /** 寻址阈值：进度前后跳变超过该值视为快进/快退，重新对齐 */
    private static final long SEEK_MS = 700L;
    /** 贴图缓存上限（按内存算，约 16MB，超出按 LRU 淘汰） */
    private static final int CACHE_BYTES = 8 * 1024 * 1024;
    /** 单张贴图最大宽度，防止超长弹幕吃内存（超长滚动弹幕按原字号整条横穿屏幕，不改字号） */
    private static final int BMP_MAX_W = 4096;
    /** 相同弹幕内容合并窗口（毫秒）；实际值由 Danmaku 统一定义，预处理在后台线程完成 */
    private static final long MERGE_WINDOW_MS = Danmaku.MERGE_WINDOW_MS;

    private static class Active {
        Danmaku.Item item;
        RefBmp ref;
        Bitmap bmp;
        int padLeft;
        long startPos;
        float width;
        int row;
        boolean fixed;
    }

    /**
     * 带引用计数的贴图包装：只有「既不在 LRU 缓存中、又没有任何 Active 上屏引用」时才真正 recycle。
     * Android 6 ART 的 Bitmap 像素在 Dalvik 堆 byte[] 中，不 recycle 只靠 GC 释放会拖很久。
     */
    private static final class RefBmp {
        final Bitmap bmp;
        int activeRefs;
        boolean inCache;

        RefBmp(Bitmap bmp) {
            this.bmp = bmp;
        }
    }

    private final List<Danmaku.Item> all = new ArrayList<>();
    private final List<Active> active = new ArrayList<>();

    private int nextIndex = 0;
    private long lastPos = -1;

    private boolean enabled = true;
    private float textSizePx = 48f;
    private int alphaPct = 80;
    private int maxCount = 10;

    /** 逐帧贴图用的画笔，只改 alpha（仅在 UI 线程使用） */
    private final Paint bitmapPaint = new Paint();

    /** 统一锁：所有 cache.get/put/evictAll 都在持有本锁时调用（锁顺序恒为 cacheLock -> LruCache 内置锁，无死锁） */
    private final Object cacheLock = new Object();
    private final LruCache<String, RefBmp> cache = new LruCache<String, RefBmp>(CACHE_BYTES) {
        @Override
        protected int sizeOf(String key, RefBmp value) {
            return value.bmp.getByteCount();
        }

        @Override
        protected void entryRemoved(boolean evicted, String key, RefBmp oldValue, RefBmp newValue) {
            if (oldValue != null && oldValue != newValue) {
                // 可重入 cacheLock（调用方本就在 cacheLock 内调 put/evict）
                synchronized (cacheLock) {
                    oldValue.inCache = false;
                    recycleIfFreeLocked(oldValue);
                }
            }
        }
    };

    /** 预渲染线程：提前把 3 秒内要上屏的弹幕画成贴图，避免上屏瞬间占用 UI 线程 */
    private final java.util.concurrent.ExecutorService prefetcher =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.Set<String> queued =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    /** 每次清缓存递增；排队中的预渲染任务凭它判断结果是否已过期，避免清完又被写回 LRU */
    private volatile int cacheEpoch = 0;
    /**
     * 渲染参数不可变快照：在 UI 线程生成后传入后台任务。
     * 后台线程只读快照与每次新建的局部 Paint，绝不共享或复制成员 Paint，也不读 View.getWidth()。
     */
    static final class RenderSpec {
        final int viewWidth;
        final float textSizePx;

        RenderSpec(int viewWidth, float textSizePx) {
            this.viewWidth = viewWidth;
            this.textSizePx = textSizePx;
        }
    }
    /** 预渲染提前量（从 3 秒提高到 5 秒，给单线程预渲染留更多余量） */
    private static final long PREFETCH_AHEAD_MS = 5000L;
    /** 单帧最多提交几条预渲染，防止刷爆线程池 */
    private static final int PREFETCH_MAX = 16;
    /** 预渲染排队上限，防止密集弹幕瞬间把单线程队列和无界内存塞满 */
    private static final int PREFETCH_QUEUE_MAX = 64;

    private int rowCount = 1;
    private float rowHeight = 60f;
    private float rowTop = 0f;
    private float speed = 0.25f;
    private long[] rowFreeAt = new long[1];

    /** 上屏时贴图缓存命中/未命中计数（仅 UI 线程读写，用于验证预渲染是否跟得上） */
    private int spawnCacheHits = 0;
    private int spawnCacheMisses = 0;

    public DanmakuView(Context context) {
        super(context);
        init();
    }

    public DanmakuView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DanmakuView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        // 纯展示：不抢焦点、不吃点击，遥控器按键照常传给播放器
        setClickable(false);
        setFocusable(false);
        // 贴图和屏幕 1:1，关掉双线性过滤省一次采样
        bitmapPaint.setFilterBitmap(false);
        applySettings(DmSettings.DEF_ON, DmSettings.DEF_SIZE,
                DmSettings.DEF_ALPHA, DmSettings.DEF_MAX);
    }

    /** 应用设置：开关 / 字号(sp) / 透明度(0-100) / 同屏上限（只改简单数值，不改任何共享 Paint） */
    public void applySettings(boolean on, int sizeSp, int alpha, int max) {
        enabled = on;
        alphaPct = Math.max(0, Math.min(100, alpha));
        maxCount = Math.max(1, max);
        textSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp,
                getResources().getDisplayMetrics());
        // 字号变了，旧贴图全部作废
        clearActive();
        dropCache();
        recomputeRows();
        invalidate();
    }

    /**
     * 屏蔽词变化后立即剔除已在屏上的命中弹幕；
     * 尚未上屏的弹幕会在 update / prefetch 时按最新列表跳过，原始数据保留，
     * 删除关键词后后续弹幕可正常恢复显示。
     */
    public void refreshBlockFilter() {
        boolean changed = false;
        for (int i = active.size() - 1; i >= 0; i--) {
            Active a = active.get(i);
            if (a.item != null && DanmakuBlockSettings.isBlocked(a.item.text)) {
                releaseActiveRef(active.remove(i).ref);
                changed = true;
            }
        }
        if (changed) invalidateDanmaku();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 载入弹幕（兼容入口）：在调用线程做同文合并，供旧调用方/测试使用；播放器主流程用 setPreparedData */
    public void setData(List<Danmaku.Item> items) {
        setPreparedData(items == null ? null : Danmaku.mergeDuplicates(items, MERGE_WINDOW_MS));
    }

    /**
     * 载入后台已经预处理（去重/合并/排序）好的弹幕列表。
     * 播放器主流程在 Async.Task 中完成 Danmaku.prepareForDisplay 后调用本方法，UI 线程只做列表替换。
     */
    public void setPreparedData(List<Danmaku.Item> items) {
        clearActive();
        all.clear();
        if (items != null) all.addAll(items);
        nextIndex = 0;
        lastPos = -1;
        invalidate();
    }

    /**
     * 增量追加一个后台已预处理好的分段弹幕（分段懒加载用）。
     * - 顺序到达（新段首条时间 > 当前列表最后一条）：直接 addAll，避免在 UI 线程全量复制/归并；
     * - 乱序/边界重叠：回退到 mergeSortedItems 做一次合并，保证时间轴有序且同时间重复项被去重。
     * 不打断当前正在上屏的弹幕、不清缓存，只重排列表并把 nextIndex 游标校正到 lastPos 之后。
     */
    public void appendPreparedSegmentData(List<Danmaku.Item> segmentItems) {
        if (segmentItems == null || segmentItems.isEmpty()) return;
        if (all.isEmpty() || segmentItems.get(0).timeMs > all.get(all.size() - 1).timeMs) {
            all.addAll(segmentItems);
        } else {
            List<Danmaku.Item> baseSnapshot = new ArrayList<>(all);
            List<Danmaku.Item> combined = Danmaku.mergeSortedItems(baseSnapshot, segmentItems);
            all.clear();
            all.addAll(combined);
        }
        // 已播放过的（timeMs <= lastPos）直接跳过，避免增量插入后从当前进度批量补出过期弹幕
        nextIndex = lastPos >= 0 ? lowerBound(lastPos + 1L) : 0;
    }

    /** 兼容入口：在调用线程做同文合并后追加；播放器主流程用 appendPreparedSegmentData */
    public void appendSegmentData(List<Danmaku.Item> segmentItems) {
        if (segmentItems == null || segmentItems.isEmpty()) return;
        appendPreparedSegmentData(Danmaku.mergeDuplicates(segmentItems, MERGE_WINDOW_MS));
    }

    /** 批量追加直播弹幕（主线程合批调用，减少频繁列表边界检查） */
    public void addItemsBatch(List<Danmaku.Item> items) {
        if (items == null || items.isEmpty()) return;
        for (Danmaku.Item it : items) {
            if (it != null && it.text != null && !it.text.isEmpty()) all.add(it);
        }
        trimOverflow();
    }

    private void trimOverflow() {
        if (all.size() > 3000) {
            int cut = Math.min(1000, all.size());
            all.subList(0, cut).clear();
            nextIndex = Math.max(0, nextIndex - cut);
        }
    }

    /** 直播模式：实时追加一条弹幕（时间轴用外部喂进来的时钟） */
    public void addItem(Danmaku.Item it) {
        if (it == null || it.text == null || it.text.isEmpty()) return;
        all.add(it);
        trimOverflow();
    }

    public void clear() {
        all.clear();
        clearActive();
        nextIndex = 0;
        lastPos = -1;
        invalidate();
    }

    public int totalCount() {
        return all.size();
    }

    public int activeCount() {
        return active.size();
    }

    /** 播放进度变化时调用 */
    public void update(long pos) {
        if (!enabled) {
            // 关着弹幕时不要推进 lastPos：否则重新打开时 seek=false，
            // 关闭期间积压的弹幕（nextIndex 还停在关闭前）会一次性全刷出来
            if (!active.isEmpty()) {
                clearActive();
                invalidate();
            }
            lastPos = -1;
            return;
        }
        if (all.isEmpty() || getWidth() <= 0 || getHeight() <= 0) {
            if (!active.isEmpty()) {
                clearActive();
                invalidate();
            }
            lastPos = pos;
            return;
        }

        boolean changed = false;
        // 快进 / 快退都不该把跳过的弹幕一次性补上（尤其固定弹幕会刷一屏）
        boolean seek = lastPos < 0 || Math.abs(pos - lastPos) > SEEK_MS;
        if (seek) {
            clearActive();
            // lowerBound 取第一条 timeMs >= pos 的弹幕，跳过的全部丢弃
            nextIndex = lowerBound(pos);
            java.util.Arrays.fill(rowFreeAt, 0L);
            changed = true;
        }
        boolean moved = pos != lastPos;
        lastPos = pos;

        // 生成：时间点已到的弹幕依次上屏
        while (nextIndex < all.size() && all.get(nextIndex).timeMs <= pos) {
            Danmaku.Item it = all.get(nextIndex++);
            if (it.text == null || it.text.isEmpty()) continue;
            if (DanmakuBlockSettings.isBlocked(it.text)) continue;   // 命中屏蔽词，直接跳过
            if (active.size() >= maxCount) continue;   // 达到上限，丢弃
            if (spawn(it, pos)) changed = true;
        }

        // 清理：已经滚出屏幕 / 停留结束的（同步释放贴图引用，未被缓存者立即 recycle）
        for (int i = active.size() - 1; i >= 0; i--) {
            if (isDone(active.get(i), pos)) {
                releaseActiveRef(active.remove(i).ref);
                changed = true;
            }
        }
        // 暂停且画面无变化时不必重绘；没有弹幕上屏时，进度变化也不需要每帧重绘
        if (changed || (moved && !active.isEmpty())) invalidateDanmaku();
        // 暂停时不必每帧重复扫描未来 5 秒的弹幕做预渲染；恢复播放/seek/新数据到达时再预取
        if (changed || moved) prefetch(pos);
    }

    /** 提前把接下来要上屏的弹幕渲染好，上屏时直接命中缓存，不卡 UI 线程（在 UI 线程调用） */
    private void prefetch(long pos) {
        final RenderSpec spec = new RenderSpec(getWidth(), textSizePx);
        final int epoch = cacheEpoch;
        int done = 0;
        for (int i = nextIndex; i < all.size() && done < PREFETCH_MAX; i++) {
            if (queued.size() >= PREFETCH_QUEUE_MAX) break;
            Danmaku.Item it = all.get(i);
            if (it.timeMs > pos + PREFETCH_AHEAD_MS) break;
            if (it.text == null || it.text.isEmpty()) continue;
            if (DanmakuBlockSettings.isBlocked(it.text)) continue;
            final String text;
            final int color;
            final String key;
            try {
                text = displayText(it);
                color = it.color;
                key = keyOf(text, color, spec);
            } catch (Exception e) {
                continue;
            }
            if (inCacheFresh(key)) continue;
            final String queueKey = epoch + "|" + key;
            if (!queued.add(queueKey)) continue;
            done++;
            try {
                prefetcher.execute(new Runnable() {
                    @Override
                    public void run() {
                        RefBmp rb = null;
                        try {
                            rb = rasterize(text, color, spec, epoch);
                        } catch (Throwable ignored) {
                            // 预渲染失败无所谓，上屏时会同步补画
                        } finally {
                            if (rb != null) releaseActiveRef(rb);   // 预渲染只预热缓存，不持有上屏引用
                            queued.remove(queueKey);
                        }
                    }
                });
            } catch (Exception e) {
                queued.remove(queueKey);
            }
        }
    }

    /** 只把弹幕区标脏，不重绘整个窗口 */
    private void invalidateDanmaku() {
        int w = getWidth();
        int bottom = (int) (getHeight() * AREA_RATIO) + 4;
        if (w <= 0 || bottom <= 0) {
            invalidate();
            return;
        }
        invalidate(0, 0, w, bottom);
    }

    private boolean spawn(Danmaku.Item it, long pos) {
        int row = pickRow(pos, it.mode == 4);
        if (row < 0) return false;            // 没有空行，丢弃
        String text = displayText(it);
        RenderSpec spec = new RenderSpec(getWidth(), textSizePx);
        // 只做计数，不改变渲染路径；缓存未命中会立即在下面的 rasterize() 里同步补画
        boolean cacheHit = inCacheFresh(keyOf(text, it.color, spec));
        if (cacheHit) {
            spawnCacheHits++;
        } else {
            spawnCacheMisses++;
        }
        int totalSpawn = spawnCacheHits + spawnCacheMisses;
        if (totalSpawn % 500 == 0) {
            // 每 500 条上屏打一条警告级日志：Release 也会输出，便于真机确认预渲染命中率
            com.dsfish.bilitv.AppLog.w("BiliTV", "danmaku UI cache hit=" + spawnCacheHits
                    + " miss=" + spawnCacheMisses);
        }
        RefBmp rb = rasterize(text, it.color, spec, cacheEpoch);
        if (rb == null) return false;
        Bitmap bmp = rb.bmp;

        Active a = new Active();
        a.item = it;
        a.ref = rb;                            // 持有 activeRefs=1，直到本 Active 被移除时释放
        a.startPos = pos;
        a.bmp = bmp;
        a.padLeft = Math.max(2, (int) Math.ceil(baseStrokeWidthPx(spec.textSizePx)));
        a.width = bmp.getWidth() - a.padLeft * 2;
        a.fixed = it.mode == 4 || it.mode == 5;
        a.row = row;
        active.add(a);
        if (a.fixed) {
            rowFreeAt[row] = pos + FIXED_MS;
        } else {
            // 上一条的尾巴完全进入屏幕后，这一行才允许放下一条
            rowFreeAt[row] = pos + (long) ((a.width + textSizePx) / speed);
        }
        return true;
    }


    /** 上屏文本：重复合并的弹幕只显示原文，不再拼接「×数字」后缀；包级可见便于单测 */
    static String displayText(Danmaku.Item it) {
        return it.text;
    }

    /**
     * 弹幕文字黑色描边宽度（px）：按字号比例缩放并有最小值保底。
     * 包级可见，便于纯 JVM 单测直接验证比例和下限。
     */
    static float baseStrokeWidthPx(float sizePx) {
        return Math.max(MIN_STROKE_WIDTH_PX, sizePx * STROKE_RATIO);
    }

    private static String keyOf(String text, int color, RenderSpec spec) {
        return spec.viewWidth + "|" + (int) spec.textSizePx + "|" + (color & 0xFFFFFF) + "|" + text;
    }

    /**
     * 返回一个持有 activeRefs=1 的贴图（命中缓存时递增引用），调用方用完负责 releaseActiveRef。
     * 返回 null 表示因 OOM 或缓存过期未生成。
     */
    private RefBmp rasterize(String text, int color, RenderSpec spec, int epoch) {
        String key = keyOf(text, color, spec);
        synchronized (cacheLock) {
            RefBmp hit = cache.get(key);
            if (hit != null && !hit.bmp.isRecycled()) {
                hit.activeRefs++;
                return hit;
            }
        }
        if (epoch != cacheEpoch) return null;

        // 每次用全新的局部画笔：不存在任何跨线程共享的 Paint 读写
        TextPaint f = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        st.setStyle(Paint.Style.STROKE);
        float size = spec.textSizePx;
        f.setTextSize(size);
        st.setTextSize(size);
        st.setStrokeWidth(baseStrokeWidthPx(size));
        // 所有弹幕统一使用设置里的字号，不因文字超长而缩小字号；
        // 滚动弹幕允许贴图比屏幕宽，整条按原字号滚过屏幕；只有超过贴图宽度上限才省略截断
        float maxW = BMP_MAX_W - 24f;
        float tw = f.measureText(text);
        if (tw > maxW) {
            text = TextUtils.ellipsize(text, f, maxW, TextUtils.TruncateAt.END).toString();
            tw = f.measureText(text);
        }

        int pad = Math.max(2, (int) Math.ceil(st.getStrokeWidth()));
        int bw = (int) Math.ceil(tw) + pad * 2;
        if (bw <= 0) return null;
        // 贴图高度额外加上描边宽度，避免加粗后的黑边在顶部 / 底部被裁掉
        int bh = Math.max(1, (int) Math.ceil(size * 1.28f + st.getStrokeWidth()));

        Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return null;                       // 内存紧张就丢掉这条，不影响播放
        }
        Canvas c = new Canvas(bmp);
        Paint.FontMetrics fm = f.getFontMetrics();
        float baseline = (bh - (fm.bottom - fm.top)) / 2f - fm.top;
        f.setColor(color | 0xFF000000);
        st.setColor(Color.BLACK);
        // 先描黑边再填色：黑色描边宽度约为字号的 12%，白色 / 浅色弹幕在亮画面上也能看清
        c.drawText(text, pad, baseline, st);
        c.drawText(text, pad, baseline, f);

        synchronized (cacheLock) {
            if (epoch != cacheEpoch) {
                bmp.recycle();                 // 未进缓存、当前线程独占，直接回收像素内存
                return null;
            }
            RefBmp existing = cache.get(key);
            if (existing != null && !existing.bmp.isRecycled()) {
                bmp.recycle();                 // 另一线程抢先写入了相同内容，回收自己这张重复贴图
                existing.activeRefs++;
                return existing;
            }
            RefBmp rb = new RefBmp(bmp);
            rb.activeRefs = 1;
            rb.inCache = true;
            cache.put(key, rb);
            return rb;
        }
    }

    private static void recycleIfFreeLocked(RefBmp r) {
        if (r != null && !r.inCache && r.activeRefs <= 0 && !r.bmp.isRecycled()) {
            r.bmp.recycle();
        }
    }

    private void releaseActiveRef(RefBmp r) {
        if (r == null) return;
        synchronized (cacheLock) {
            r.activeRefs--;
            recycleIfFreeLocked(r);
        }
    }

    private void clearActive() {
        for (int i = 0; i < active.size(); i++) releaseActiveRef(active.get(i).ref);
        active.clear();
    }

    private boolean inCacheFresh(String key) {
        synchronized (cacheLock) {
            RefBmp r = cache.get(key);
            return r != null && !r.bmp.isRecycled();
        }
    }

    private void dropCache() {
        cacheEpoch++;
        synchronized (cacheLock) {
            cache.evictAll();
        }
        queued.clear();
    }

    /**
     * 页面不可见时把贴图缓存还给系统。
     * active 已清空（所有上屏引用释放），cache.evictAll 触发 entryRemoved 后所有贴图都会立即 recycle，
     * 不再等 Dalvik GC / Finalizer 缓慢回收像素 byte[]。
     */
    public void releaseCache() {
        clearActive();
        dropCache();
        lastPos = -1;       // 回来时按当前进度重新对齐，不会把跳过的弹幕一次性补上
        if (rowFreeAt != null) java.util.Arrays.fill(rowFreeAt, 0L);
        invalidate();
    }

    /** 找一条空闲行；bottom=true 时只在底部几行里找 */
    private int pickRow(long pos, boolean bottom) {
        int scrollEnd = Math.max(1, rowCount - BOTTOM_ROWS);
        int from = bottom ? scrollEnd : 0;
        int to = bottom ? rowCount : scrollEnd;
        for (int i = from; i < to; i++) {
            if (rowFreeAt[i] <= pos) return i;
        }
        return -1;
    }

    private boolean isDone(Active a, long pos) {
        long dt = pos - a.startPos;
        if (dt < 0) return false;
        if (a.fixed) return dt > FIXED_MS;
        return dt > (long) ((getWidth() + a.width) / speed);
    }

    /** 第一个 timeMs >= pos 的下标 */
    private int lowerBound(long pos) {
        int lo = 0, hi = all.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (all.get(mid).timeMs < pos) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private void recomputeRows() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        rowHeight = textSizePx * ROW_RATIO;
        rowTop = textSizePx * 0.4f;
        speed = w / SCROLL_MS;
        int usable = (int) (h * AREA_RATIO - rowTop);
        rowCount = Math.max(1, (int) (usable / rowHeight));
        if (rowFreeAt.length != rowCount) {
            long[] old = rowFreeAt;
            rowFreeAt = new long[rowCount];
            System.arraycopy(old, 0, rowFreeAt, 0, Math.min(old.length, rowCount));
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw) dropCache();     // 贴图宽度依赖屏宽
        recomputeRows();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!enabled || active.isEmpty()) return;
        int w = getWidth();
        bitmapPaint.setAlpha((int) (alphaPct * 255 / 100));
        for (int i = 0; i < active.size(); i++) {
            Active a = active.get(i);
            if (a.bmp == null || a.bmp.isRecycled()) continue;
            long dt = lastPos - a.startPos;
            if (dt < 0) continue;
            float x = a.fixed ? (w - a.width) / 2f : w - dt * speed;
            float top = rowTop + a.row * rowHeight + (rowHeight - a.bmp.getHeight()) / 2f;
            // 贴地取整，避免半像素采样带来的模糊和额外开销
            canvas.drawBitmap(a.bmp, Math.round(x) - a.padLeft, Math.round(top), bitmapPaint);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        clearActive();
        dropCache();
        prefetcher.shutdownNow();
    }
}
