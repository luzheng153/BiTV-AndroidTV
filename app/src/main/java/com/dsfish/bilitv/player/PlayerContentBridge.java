package com.dsfish.bilitv.player;

import android.text.TextUtils;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Async;

/**
 * 播放内容切换桥：
 * - 右侧播放列表 / 自动连播回调（PlaylistController.Host）
 * - 画面标题提供者（PlayerOverlayController.TitleProvider）
 * - 换分 P / 换视频时的状态清理与重新取流
 */
final class PlayerContentBridge implements PlaylistController.Host,
        PlayerOverlayController.TitleProvider {

    private final PlayerActivity activity;
    private final PlayerSession session;
    private final PlayerViewportController viewport;

    private PlaylistController playlist;
    private PlayerPlaybackEngine engine;
    private PlayerOverlayController overlay;
    private PlayerDanmakuController danmaku;
    private PlayerHistoryReporter historyReporter;
    /** 正在执行充电专属自动跳过：此时切换视频不能清空跳过记录 */
    private boolean skippingUpower = false;

    /** 暂停信息块：当前已拉取数据对应的 bvid / 播放数据 / 简介（避免每次暂停重复请求） */
    private String pauseMetaBvid = "";
    private String pauseMeta = "";
    private String pauseDesc = "";
    /** 正在请求中的 bvid（按 bvid 去重，连切视频时不会把新视频的请求挡掉） */
    private String pauseMetaLoadingBvid = "";

    PlayerContentBridge(PlayerActivity activity, PlayerSession session,
                        PlayerViewportController viewport) {
        this.activity = activity;
        this.session = session;
        this.viewport = viewport;
    }

    void attach(PlaylistController playlist, PlayerPlaybackEngine engine,
                PlayerOverlayController overlay, PlayerDanmakuController danmaku,
                PlayerHistoryReporter historyReporter) {
        this.playlist = playlist;
        this.engine = engine;
        this.overlay = overlay;
        this.danmaku = danmaku;
        this.historyReporter = historyReporter;
    }

    void attachPlaylist(PlaylistController playlist) {
        this.playlist = playlist;
    }

    /** 画面比例 / 显示方式统一交给 viewport；各调用点走这里，避免重复处理。 */
    void applyAspect() {
        viewport.applyAspect();
    }

    /** 右侧面板选集：普通视频切分 P / 合集换 bvid，番剧 / 影视原地切 ep_id。 */
    @Override
    public void playPage(int page) {
        if (session.isPgc()) {
            playPgcPage(page);
            return;
        }
        if (playlist.isPagesEmpty()) return;
        BiliApi.Pg target = playlist.findPage(page);
        if (target == null) return;
        if (!TextUtils.isEmpty(target.bvid) && !target.bvid.equals(session.bvid)) {
            // 合集：换一集就是换一个视频（列表会跟着重新拉）
            playlist.hide();
            playVideo(target.bvid, target.part);
            return;
        }
        playlist.setCurPage(page);
        playlist.hide();
        historyReporter.flushAndStop();   // 切集前先把旧 cid 的最后进度按当前快照入队发出
        applyAspect();
        engine.stopForReload();                // 旧流立刻停掉：别让用户对着「还在播的旧画面」按空键
        session.historyAid = 0;
        viewport.clearSourceSize();
        session.cid = target.cid;
        session.totalDurationMs = target.durationMs;
        overlay.resetTimeTextCache();
        engine.resetForNewItem();       // 新的一条流重新给 HEVC 一次机会，别把上一条的进度带过来
        session.prepared = false;
        danmaku.resetVideoState();
        overlay.showInfo("");
        overlay.showHud("P" + page + (TextUtils.isEmpty(target.part) ? "" : " " + target.part));
        engine.load();
    }

    /** 番剧 / 影视原地切换剧集：session 模式保持 PGC，更新 epId 与 cid 后重新取流（优先命中下一集预取缓存）。 */
    private void playPgcPage(int page) {
        if (playlist.isPagesEmpty()) {
            playlist.hide();
            overlay.showHud("剧集列表还在加载，请稍后再试");
            return;
        }
        BiliApi.Pg target = playlist.findPage(page);
        if (target == null || target.epId <= 0) {
            playlist.hide();
            return;
        }
        if (target.epId == session.epId) {
            playlist.hide();
            return;
        }
        playlist.setCurPage(page);
        playlist.hide();
        historyReporter.flushAndStop();   // 切集前先把旧 cid 的最后进度按当前快照入队发出
        applyAspect();
        engine.stopForReload();
        session.epId = target.epId;
        session.cid = target.cid;
        session.historyAid = 0;
        session.upMid = 0;
        viewport.clearSourceSize();
        overlay.resetTimeTextCache();
        engine.resetForNewItem();
        session.prepared = false;
        danmaku.resetVideoState();
        overlay.showInfo("");
        overlay.showHud("第 " + page + " 集" + (TextUtils.isEmpty(target.part) ? "" : " " + target.part));
        engine.load();
    }

    /** 充电专属视频被拦截后跳到下一条：优先下一 P / 合集下一集，否则播相关推荐里没试过的一条。 */
    void skipUpowerExclusive() {
        if (session.destroyed) return;
        final String curBvid = session.bvid;
        if (!TextUtils.isEmpty(curBvid)) session.upowerSkippedBvids.add(curBvid);
        if (playlist.hasNextItem()) {
            skippingUpower = true;
            try {
                playPage(playlist.getCurPage() + 1);
            } finally {
                skippingUpower = false;
            }
            return;
        }
        // 排除：本次会话已判定为充电专属的、当前这条、以及刚看完的上一条；
        // 推荐列表里只剩这些时直接停下，不再 A → B → A 来回切
        final java.util.Set<String> exclude = new java.util.HashSet<>(session.upowerSkippedBvids);
        if (!TextUtils.isEmpty(curBvid)) exclude.add(curBvid);
        if (!TextUtils.isEmpty(session.prevBvid)) exclude.add(session.prevBvid);
        playlist.requestFirstRelatedExcluding(new PlaylistController.OnFirstRelated() {
            @Override
            public void onFirstRelated(CardItem item) {
                if (!isAlive()) return;
                if (item == null || TextUtils.isEmpty(item.bvid) || exclude.contains(item.bvid)) {
                    overlay.showInfo("该视频为充电专属，没有其他可播放的相关推荐");
                    return;
                }
                switchToVideo(item.bvid, item.title);
            }
        }, exclude);
    }

    @Override
    public void replayCurrent() {
        if (session.destroyed || session.player == null || session.isLive()) return;
        playlist.hide();
        historyReporter.discardAndStop();   // 同一 cid 回 0 重播：旧位置作废，丢弃未发出的旧秒数
        // 原地 seek 回 0 不重新取流；告知 RebufferGuard 这是一次主动 seek，缓冲不计入卡顿降档
        engine.noteSeekForRebuffer(android.os.SystemClock.elapsedRealtime());
        session.rebufferStartAtMs = 0;
        session.player.seekTo(0);
        session.player.setPlayWhenReady(true);
        historyReporter.start();
        overlay.seekFeedback();
        overlay.showHud("重新播放");
    }

    @Override
    public boolean isPlaybackEnded() {
        return session.player != null
                && session.player.getPlaybackState() == com.google.android.exoplayer2.Player.STATE_ENDED;
    }

    /** 在当前界面里换一个视频继续播（相关推荐点选 / 手动选播）：清空充电跳过记录后走统一切换流程。 */
    @Override
    public void playVideo(String newBvid, String newTitle) {
        if (TextUtils.isEmpty(newBvid)) return;
        if (!skippingUpower) {
            session.upowerSkippedBvids.clear();
            session.prevBvid = "";
        }
        switchToVideo(newBvid, newTitle);
    }

    /** 换视频的实际流程（不修改充电跳过记录）。 */
    private void switchToVideo(String newBvid, String newTitle) {
        if (TextUtils.isEmpty(newBvid)) return;
        playlist.hide();
        historyReporter.flushAndStop();
        applyAspect();                  // 换视频先恢复默认画面框，竖屏回调会再按实际比例收窄
        engine.stopForReload();
        session.historyAid = 0;
        viewport.clearSourceSize();
        if (!TextUtils.isEmpty(session.bvid) && !session.bvid.equals(newBvid)) {
            session.prevBvid = session.bvid;
        }
        session.bvid = newBvid;
        session.title = newTitle;
        if (!TextUtils.isEmpty(newTitle)) activity.setTitle(newTitle);
        session.cid = 0;
        session.totalDurationMs = 0;
        overlay.resetTimeTextCache();
        engine.resetForNewItem();       // 新的一条流重新给 HEVC 一次机会，别把上一条的进度带过来
        session.prepared = false;
        // 换了视频：清空旧分 P 与相关推荐缓存，取消自动连播；UP 主 mid 也清掉按新 bvid 再查
        playlist.resetForVideo();
        session.upMid = 0;
        danmaku.resetVideoState();
        overlay.showInfo("");
        engine.load();
    }

    // ================= PlaylistController.Host =================

    @Override
    public boolean isVideoMode() {
        return session.isVideo();
    }

    @Override
    public boolean isPgcMode() {
        return session.isPgc();
    }

    @Override
    public String getBvid() {
        return session.bvid;
    }

    @Override
    public void setUpMid(long mid) {
        session.upMid = mid;
    }

    @Override
    public void showHud(String text) {
        overlay.showHud(text);
    }

    @Override
    public void hideHudNow() {
        overlay.hideHudNow();
    }

    @Override
    public boolean isAlive() {
        return !session.destroyed && !activity.isFinishing();
    }

    // ================= PlayerOverlayController.TitleProvider =================

    @Override
    public String baseTitle() {
        return session.title;
    }

    @Override
    public int currentPage() {
        return playlist.getCurPage();
    }

    @Override
    public int pageCount() {
        return playlist.getPageCount();
    }

    @Override
    public boolean pagesIsSeason() {
        return playlist.isPagesSeason();
    }

    /** 当前播放内容的完整标题：合集时带上「第 N 集 分集名」 */
    @Override
    public String fullTitle() {
        return playlist.fullTitle(session.title);
    }

    @Override
    public String pausePlayInfoText() {
        return session.playInfoText;
    }

    @Override
    public String pauseMetaText() {
        String bvid = session.bvid;
        if (TextUtils.isEmpty(bvid) || !bvid.equals(pauseMetaBvid)) return "";
        return pauseMeta;
    }

    @Override
    public String pauseDescText() {
        String bvid = session.bvid;
        if (TextUtils.isEmpty(bvid) || !bvid.equals(pauseMetaBvid)) return "";
        return pauseDesc;
    }

    /** 暂停时按需拉一次当前视频的播放量 / 上传时间 / 简介，用于暂停与起播信息块展示（直播、番剧无 bvid 时不拉）。 */
    @Override
    public void onPauseState(boolean paused) {
        if (!paused || session.isLive() || session.isPgc()) return;
        final String bvid = session.bvid;
        if (TextUtils.isEmpty(bvid)) return;
        if (bvid.equals(pauseMetaBvid) || bvid.equals(pauseMetaLoadingBvid)) return;
        pauseMetaLoadingBvid = bvid;
        Async.go(activity, new Async.Task<BiliApi.VideoInfo>() {
            @Override
            public BiliApi.VideoInfo run() throws Exception {
                return BiliApi.videoInfo(bvid);
            }
        }, new Async.Callback<BiliApi.VideoInfo>() {
            @Override
            public void onSuccess(BiliApi.VideoInfo info) {
                if (bvid.equals(pauseMetaLoadingBvid)) pauseMetaLoadingBvid = "";
                // 请求期间切了视频：旧视频的数据直接丢弃，不覆盖当前视频的信息块
                if (session.destroyed || !bvid.equals(session.bvid)) return;
                if (info == null) {
                    pauseMetaBvid = bvid;
                    pauseMeta = "";
                    pauseDesc = "";
                    return;
                }
                StringBuilder meta = new StringBuilder();
                // 播放量左侧显示 UP 主昵称（UP 主 ID，不是数字 UID）；接口未带昵称时不显示
                String upName = info.ownerName == null ? "" : info.ownerName.trim();
                if (!TextUtils.isEmpty(upName)) meta.append(upName);
                if (info.viewCount > 0) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append("播放 ").append(BiliApi.formatCount(info.viewCount));
                }
                String uploadDate = PlayerTimeFormat.fmtUploadDate(info.pubdate);
                if (!uploadDate.isEmpty()) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append(uploadDate);
                }
                String desc = info.desc == null ? "" : info.desc.trim();
                if ("-".equals(desc)) desc = "";
                pauseMeta = meta.toString();
                pauseDesc = desc;
                pauseMetaBvid = bvid;
            }

            @Override
            public void onError(Exception e) {
                if (bvid.equals(pauseMetaLoadingBvid)) pauseMetaLoadingBvid = "";
                if (session.destroyed || !bvid.equals(session.bvid)) return;
                // 拉不到就记住这次 bvid，暂停时只显示标题 / 清晰度信息，不反复请求
                pauseMetaBvid = bvid;
                pauseMeta = "";
                pauseDesc = "";
            }
        });
    }
}