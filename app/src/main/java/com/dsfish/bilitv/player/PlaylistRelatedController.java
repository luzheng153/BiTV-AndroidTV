package com.dsfish.bilitv.player;

import android.app.Activity;
import android.text.TextUtils;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Async;

import java.util.ArrayList;
import java.util.List;

/**
 * 相关视频数据源（不再渲染到播放页「播放列表」面板）。
 *
 * 仅负责按 bvid 拉取相关视频并保存结果，供「播完后自动接相关推荐」「充电专属自动跳过」
 * 以及下一集预取时取第一条相关视频。
 */
final class PlaylistRelatedController {

    interface Host {
        boolean isVideoMode();

        String getBvid();

        boolean isAlive();
    }

    interface OnFirstRelated {
        void onFirstRelated(CardItem item);
    }

    private final Activity activity;
    private final Host host;

    private final List<CardItem> relatedItems = new ArrayList<>();
    private String relatedBvid = "";
    private int relatedSeq = 0;
    private Async.Job relatedJob;
    private boolean relatedLoading = false;

    /** 等相关推荐加载完的调用方；预取与「跳过充电专属」可能同时在等，用列表避免后到的覆盖前一个 */
    private static final class Waiter {
        final OnFirstRelated cb;
        final java.util.Set<String> exclude;

        Waiter(OnFirstRelated cb, java.util.Set<String> exclude) {
            this.cb = cb;
            this.exclude = exclude;
        }
    }

    private final List<Waiter> relatedWaiters = new ArrayList<>();

    PlaylistRelatedController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    /** 单 P / 最后一 P 播完后，下一条是相关推荐第一条；这里提前触发相关推荐加载并回调第一条。 */
    void requestFirstRelated(OnFirstRelated cb) {
        requestRelated(cb, null);
    }

    /** 同 requestFirstRelated，但跳过 exclude 里的 bvid（充电专属自动跳过时用，避免来回切同几个视频）。 */
    void requestFirstRelatedExcluding(OnFirstRelated cb, java.util.Set<String> exclude) {
        requestRelated(cb, exclude);
    }

    private void requestRelated(OnFirstRelated cb, java.util.Set<String> exclude) {
        if (cb == null || !host.isVideoMode()) return;
        final String bvid = host.getBvid();
        if (TextUtils.isEmpty(bvid)) return;
        if (bvid.equals(relatedBvid)) {
            if (relatedLoading) {
                relatedWaiters.add(new Waiter(cb, exclude));
            } else {
                // 已经加载过但不是加载中：直接回调当前结果（为空 / 失败时回 null），避免调用方停在等待
                cb.onFirstRelated(pickRelated(exclude));
            }
            return;
        }
        relatedWaiters.add(new Waiter(cb, exclude));
        loadIfNeeded();
    }

    /** 从已加载的相关推荐里挑第一条不在 exclude 里的视频；exclude 为 null 时就是第一条。 */
    private CardItem pickRelated(java.util.Set<String> exclude) {
        for (CardItem c : relatedItems) {
            if (c == null || TextUtils.isEmpty(c.bvid)) continue;
            if (exclude != null && exclude.contains(c.bvid)) continue;
            return c;
        }
        return null;
    }

    private void notifyWaiters(boolean success) {
        if (relatedWaiters.isEmpty()) return;
        List<Waiter> waiters = new ArrayList<>(relatedWaiters);
        relatedWaiters.clear();
        for (Waiter w : waiters) {
            w.cb.onFirstRelated(success ? pickRelated(w.exclude) : null);
        }
    }

    /** 拉当前视频的相关推荐（每个 bvid 只拉一次）。 */
    private void loadIfNeeded() {
        if (!host.isVideoMode()) return;
        final String bvid = host.getBvid();
        if (TextUtils.isEmpty(bvid)) return;
        if (bvid.equals(relatedBvid)) return;
        relatedBvid = bvid;
        relatedItems.clear();
        relatedLoading = true;
        final int seq = ++relatedSeq;
        final String want = bvid;
        if (relatedJob != null) relatedJob.cancel();
        relatedJob = Async.go(activity, new Async.Task<List<CardItem>>() {
            @Override
            public List<CardItem> run() throws Exception {
                return BiliApi.related(want);
            }
        }, new Async.Callback<List<CardItem>>() {
            @Override
            public void onSuccess(List<CardItem> list) {
                if (!host.isAlive()) return;
                if (seq != relatedSeq || !want.equals(relatedBvid)) return;
                relatedLoading = false;
                relatedItems.clear();
                if (list != null) relatedItems.addAll(list);
                notifyWaiters(true);
            }

            @Override
            public void onError(Exception e) {
                if (!host.isAlive()) return;
                if (seq != relatedSeq || !want.equals(relatedBvid)) return;
                relatedLoading = false;
                notifyWaiters(false);
            }
        });
    }

    /** 换了一个视频：清空旧相关推荐，取消在飞请求 */
    void resetForVideo() {
        relatedBvid = "";
        relatedItems.clear();
        relatedSeq++;
        if (relatedJob != null) {
            relatedJob.cancel();
            relatedJob = null;
        }
        relatedLoading = false;
        relatedWaiters.clear();
    }

    void destroy() {
        relatedWaiters.clear();
        relatedSeq++;
        if (relatedJob != null) {
            relatedJob.cancel();
            relatedJob = null;
        }
    }
}