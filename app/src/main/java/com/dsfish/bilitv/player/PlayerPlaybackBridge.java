package com.dsfish.bilitv.player;

import android.os.Handler;
import android.text.TextUtils;
import android.widget.Toast;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.PlaybackSpeed;
import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.LoadControl;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.PlayerView;

/**
 * 播放引擎桥：
 * - 创建并绑定 ExoPlayer、缓冲参数、播放器状态回调
 * - 实现 PlayerPlaybackEngine.Host（取流结果、起播/错误、源元数据）
 * - 实现 PlayerPlaybackMonitor.Host（临近片尾预取、直播/点播看门狗）
 *
 * 不处理页面输入、设置面板和播放列表 UI。
 */
final class PlayerPlaybackBridge implements PlayerPlaybackEngine.Host,
        PlayerPlaybackMonitor.Host {

    // 点播缓冲（1080P60 约 5~6 Mbps）：30 秒起播底量、60 秒上限（约 40~45MB），
    // 比原来的 20/50 更能扛电视 Wi-Fi 抖动，又不会在 2GB 盒子上把内存吃满。
    private static final int VOD_MIN_BUFFER_MS = 20_000;
    private static final int VOD_MAX_BUFFER_MS = 35_000;
    private static final int VOD_BUFFER_FOR_PLAYBACK_MS = 2_500;
    private static final int VOD_BUFFER_AFTER_REBUFFER_MS = 6_000;
    // 直播是无限流：底量提到 8 秒抗抖动，上限 32 秒防止越缓冲越落后于实时。
    private static final int LIVE_MIN_BUFFER_MS = 8_000;
    private static final int LIVE_MAX_BUFFER_MS = 32_000;
    private static final int LIVE_BUFFER_FOR_PLAYBACK_MS = 1_500;
    private static final int LIVE_BUFFER_AFTER_REBUFFER_MS = 3_000;
    // 显式缓冲字节封顶：小米盒子 4 实测 heapgrowthlimit 只有 128MB，DefaultAllocator 分配的是 Java byte[]，
    // 堆转储实测 40MB 上限时 Allocation 会常驻 41MB。24MB 对应约 25 秒常见码率，配合 20s/35s 时间阈值更贴合小堆。
    private static final int VOD_TARGET_BUFFER_BYTES = 24 * 1024 * 1024;
    private static final int LIVE_TARGET_BUFFER_BYTES = 24 * 1024 * 1024;

    private final PlayerActivity activity;
    private final PlayerSession session;

    /** 已经弹过起播信息块的「视频 + 分P」key，避免同一内容重复起播时反复弹 */
    private String startInfoKey = "";
    private final PlayerView playerView;
    private final PlayerViewportController viewport;
    private final PlayerOverlayController overlay;
    private final PlayerDanmakuController danmaku;
    private final PlayerSubtitleController subtitles;
    private final PlayerHistoryReporter historyReporter;
    private final PlaylistController playlist;
    private final PlayerKeySeekController keySeek;
    private final Handler handler;
    private final PlayerPlaybackMonitor monitor;

    private PlayerPlaybackEngine engine;
    private PlayerPrefetchPlanner prefetchPlanner;
    /** 连续自动跳过的充电专属视频数，防止相关推荐里连续多条专属时无限跳过 */
    private int upowerSkipCount = 0;
    /** 待执行的自动跳过任务；用户手动切视频时取消，避免误跳过新选中的视频 */
    private Runnable pendingUpowerSkip;
    /** 上一次状态是 ENDED：播完重播会经历一次 BUFFERING，不能当成看片中途卡顿计入 RebufferGuard */
    private boolean justEnded = false;

    /** 连播 10 秒后撤掉「异常退出」标记；真崩了标记会留到下次启动 */
    private final Runnable clearPlayingMark = new Runnable() {
            @Override
            public void run() {
                Sp.putSyncAsync("playing", "");
                // 播稳 10 秒才算「这个地址是好的」：换源与直播重连计数归零
            engine.onPlaybackStable();
        }
    };

    PlayerPlaybackBridge(PlayerActivity activity, PlayerSession session, PlayerView playerView,
                         PlayerViewportController viewport, PlayerOverlayController overlay,
                         PlayerDanmakuController danmaku, PlayerSubtitleController subtitles,
                         PlayerHistoryReporter historyReporter, PlaylistController playlist,
                         PlayerKeySeekController keySeek, Handler handler) {
        this.activity = activity;
        this.session = session;
        this.playerView = playerView;
        this.viewport = viewport;
        this.overlay = overlay;
        this.danmaku = danmaku;
        this.subtitles = subtitles;
        this.historyReporter = historyReporter;
        this.playlist = playlist;
        this.keySeek = keySeek;
        this.handler = handler;
        this.monitor = new PlayerPlaybackMonitor(this);
    }

    void attach(PlayerPlaybackEngine engine, PlayerPrefetchPlanner prefetchPlanner) {
        this.engine = engine;
        this.prefetchPlanner = prefetchPlanner;
    }

    void resetLiveWatchdog() {
        monitor.resetLiveWatchdog();
    }

    /** 由逐帧 tick 转发，监控内部按阈值节流。 */
    void tick(long actualPos) {
        monitor.tick(actualPos);
    }

    /**
     * 创建 ExoPlayer 并绑定播放回调。
     * 编码由 codecPref 决定（12 = HEVC 优先、7 = AVC 优先），实际用哪路看接口给了什么轨道；
     * AV1 一律跳过（S905L 没有 AV1 硬解，软解也解不动 1080P）
     */
    void initPlayer() {
        DefaultTrackSelector selector = new DefaultTrackSelector(activity);
        selector.setParameters(selector.getParameters().buildUpon()
                .setForceHighestSupportedBitrate(false)
                .build());

        session.player = new ExoPlayer.Builder(activity)
                .setTrackSelector(selector)
                .setLoadControl(createLoadControl(session.isLive()))
                // 接管系统音频焦点（电话/语音助手抢焦点自动暂停或压低音量）以及蓝牙/音箱断开自动暂停
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .build();
        if (!session.isLive()) {
            session.player.setPlaybackSpeed(PlaybackSpeed.value());
        }

        playerView.setPlayer(session.player);
        // 不要自带的大控制条（三角播放/快进图案），底部只用一条细进度条
        playerView.setUseController(false);
        playerView.setControllerShowTimeoutMs(4000);
        playerView.requestFocus();

        // 只记录加载失败（逐分片日志太吵，已移除）
        session.player.addAnalyticsListener(new com.google.android.exoplayer2.analytics.AnalyticsListener() {
            @Override
            public void onLoadError(com.google.android.exoplayer2.analytics.AnalyticsListener.EventTime eventTime,
                                    com.google.android.exoplayer2.source.LoadEventInfo loadEventInfo,
                                    com.google.android.exoplayer2.source.MediaLoadData mediaLoadData,
                                    java.io.IOException error, boolean wasCanceled) {
                com.dsfish.bilitv.AppLog.e("BiliTV", "loadError " + loadEventInfo.uri + " -> " + error);
            }

            @Override
            public void onDroppedVideoFrames(com.google.android.exoplayer2.analytics.AnalyticsListener.EventTime eventTime,
                                             int droppedFrames, long elapsedMs) {
                PlaybackStats.addDroppedFrames(droppedFrames);
            }
        });

        session.player.addListener(new Player.Listener() {
            @Override
            public void onVideoSizeChanged(com.google.android.exoplayer2.video.VideoSize vs) {
                PlaybackStats.recordActualVideo(null, vs.width, vs.height);
                // 竖屏视频的 B 站播放流带 SAR，ExoPlayer 算出的显示尺寸接近 1:1
                // （竖屏投稿 1080x1560、竖屏直播 1080x1920 都被盒子当成 1080x1088），画面被横向拉胖。
                // 默认档位下改用投稿原始宽高 / 直播接口 media_info 宽高强制画面框比例。
                viewport.forceSourceAspectIfDefault();
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                // 播放中保持屏幕常亮：盒子长时间播视频会进屏保/休眠，现象和「黑屏崩了」很像。
                // 暂停/退后台就允许息屏，别把屏幕永久点亮
                if (playerView != null) playerView.setKeepScreenOn(playWhenReady);
                // 用户手动暂停时停止 15 秒历史心跳（并把当前暂停位置上报一次），恢复播放再开启
                if (historyReporter != null && !session.isLive() && session.prepared) {
                    if (playWhenReady) {
                        historyReporter.start();
                    } else {
                        if (session.player != null && session.player.getPlaybackState() != Player.STATE_IDLE
                                && session.player.getPlaybackState() != Player.STATE_ENDED) {
                            historyReporter.flushAndStop();
                        } else {
                            historyReporter.stop();
                        }
                    }
                }
            }

            @Override
            public void onPositionDiscontinuity(Player.PositionInfo oldPosition,
                                               Player.PositionInfo newPosition, int reason) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK
                        || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    engine.noteSeekForRebuffer(android.os.SystemClock.elapsedRealtime());
                }
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) {
                    overlay.setLoadingVisible(false);
                    justEnded = false;
                    // 重新就绪（用户按确定重播、手动切集或新流起播）时取消旧的自动连播倒计时，避免误跳
                    playlist.stopAutoNext();
                    final long rebufferStart = session.rebufferStartAtMs;
                    final long nowElapsed = android.os.SystemClock.elapsedRealtime();
                    if (rebufferStart > 0) {
                        PlaybackStats.recordRebufferDuration(nowElapsed - rebufferStart);
                        session.rebufferStartAtMs = 0;
                    }
                    session.prepared = true;
                    // 弱网频繁卡顿自动降一档：评估放到当前监听器回调栈外执行，避免重入 player.stop()
                    if (rebufferStart > 0 && !session.isLive() && session.player != null
                            && session.player.getPlayWhenReady()
                            && engine.onRebufferEnd(rebufferStart, nowElapsed)) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (session.isLive() || session.player == null || !session.prepared) return;
                                if (!engine.lowerOneQn()) return;
                                long pos = session.player.getCurrentPosition();
                                if (pos > 2_000) engine.setPendingSeekMs(pos);
                                com.dsfish.bilitv.AppLog.w("BiliTV", "rebuffer guard -> lower one qn");
                                overlay.showHud("网络卡顿较频繁，自动降一档清晰度");
                                engine.stopForReload();
                                engine.load(false);
                            }
                        });
                    }
                    upowerSkipCount = 0;
                    if (!session.isLive()) session.player.setPlaybackSpeed(PlaybackSpeed.value());
                    engine.onPlayerReady();
                    if (session.isLive()) {
                        engine.cancelLiveRetry();
                        monitor.resetLiveWatchdog();
                    }
                    historyReporter.start();       // 开始给 B 站报观看进度（直播内部跳过）
                    viewport.forceSourceAspectIfDefault();
                    // 换清晰度/换编码/切后台回来：新流起播后回到原来的进度
                    engine.applyPendingSeekOnReady();
                    // 连播 10 秒 = 这条流用当前解码方式站得住，把「异常退出」标记撤掉。
                    // 真的崩了（native SIGSEGV 抓不到）标记会留着，下次启动自动退回 AVC
                    handler.removeCallbacks(clearPlayingMark);
                    handler.postDelayed(clearPlayingMark, 10_000);
                    // 起播稳定 2 秒后预解析下一集 / 下一条地址
                    prefetchPlanner.scheduleDelayed();
                } else if (state == Player.STATE_BUFFERING) {
                    overlay.setLoadingVisible(true);
                    // 已经起播后的缓冲才算卡顿；首次起播与播完后重播的缓冲不算卡顿
                    if (session.prepared && !justEnded && session.rebufferStartAtMs == 0) {
                        session.rebufferStartAtMs = android.os.SystemClock.elapsedRealtime();
                        PlaybackStats.recordRebufferStart();
                    }
                } else if (state == Player.STATE_ENDED) {
                    justEnded = true;
                    session.rebufferStartAtMs = 0;
                    if (session.isLive()) {
                        // FLV 是单条长连接，CDN 掐断时 ExoPlayer 会当成「播完」，按断流重连
                        engine.retryLive(PlaybackStats.REASON_LIVE_END);
                    } else {
                        // 播完了：先把进度报满（flush 保留在队列中发出），再把「接下来播放」推上来
                        historyReporter.flushAndStop();
                        // 普通视频走分P/合集连播，番剧/影视走剧集连播（内部按各自的自动连播开关处理）
                        playlist.onPlaybackEnded();
                    }
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                com.dsfish.bilitv.AppLog.e("BiliTV", "player error " + error.getErrorCodeName()
                        + " / " + error.getMessage(), error);
                if (engine.handlePlaybackError(error)) return;
                overlay.setLoadingVisible(false);
                Toast.makeText(activity,
                        "播放失败：" + error.getErrorCodeName(), Toast.LENGTH_LONG).show();
                overlay.showInfo("播放失败，按菜单键换清晰度重试");
            }
        });
    }

    /** 按直播 / 点播分别构造 ExoPlayer 缓冲策略，统一在这里调整。 */
    private static LoadControl createLoadControl(boolean live) {
        DefaultLoadControl.Builder b = new DefaultLoadControl.Builder();
        if (live) {
            b.setBufferDurationsMs(LIVE_MIN_BUFFER_MS, LIVE_MAX_BUFFER_MS,
                    LIVE_BUFFER_FOR_PLAYBACK_MS, LIVE_BUFFER_AFTER_REBUFFER_MS);
        } else {
            b.setBufferDurationsMs(VOD_MIN_BUFFER_MS, VOD_MAX_BUFFER_MS,
                    VOD_BUFFER_FOR_PLAYBACK_MS, VOD_BUFFER_AFTER_REBUFFER_MS);
        }
        b.setTargetBufferBytes(live ? LIVE_TARGET_BUFFER_BYTES : VOD_TARGET_BUFFER_BYTES);
        b.setPrioritizeTimeOverSizeThresholds(false);
        return b.build();
    }

    // ================= PlayerPlaybackEngine.Host =================

    @Override
    public boolean isUiAlive() {
        return !session.destroyed && !activity.isFinishing() && !activity.isDestroyed();
    }

    @Override
    public boolean isForeground() {
        return session.foreground;
    }

    @Override
    public boolean isLive() {
        return session.isLive();
    }

    @Override
    public boolean isPgc() {
        return session.isPgc();
    }

    @Override
    public String getBvid() {
        return session.bvid;
    }

    @Override
    public long getRoomId() {
        return session.roomId;
    }

    @Override
    public long getEpId() {
        return session.epId;
    }

    @Override
    public long getCid() {
        return session.cid;
    }

    @Override
    public void setCid(long value) {
        session.cid = value;
    }

    @Override
    public ExoPlayer getPlayer() {
        return session.player;
    }

    @Override
    public void onLoadStarted() {
        if (pendingUpowerSkip != null) {
            handler.removeCallbacks(pendingUpowerSkip);
            pendingUpowerSkip = null;
        }
        session.prepared = false;
        session.vodStallFailedNotified = false;
        session.playInfoText = "";
        monitor.resetForNewLoad();
        session.rebufferStartAtMs = 0;
        prefetchPlanner.cancelScheduled();
        overlay.setLoadingVisible(true);
        overlay.showInfo("");
    }

    @Override
    public void onSourceMetadata(PlaybackSource result) {
        session.totalDurationMs = result.durationMs;
        session.historyAid = result.aid;
        viewport.setSourceSize(result.width, result.height);
        boolean live = session.isLive();
        PlaybackStats.recordActualVideo(
                live ? "直播" : BiliApi.qnName(result.qn), result.width, result.height);
        if (subtitles != null) {
            subtitles.loadFor(session.bvid, result.oid, session.epId, result.aid, live);
        }
        // 换了一个视频才刷新分P 列表（同一视频切 P 不重拉）；番剧/影视同步整季剧集列表
        if (session.isPgc() && result.pages != null && !result.pages.isEmpty()) {
            playlist.onPgcPagesLoaded(session.epId, result.pages);
        } else {
            playlist.onPagesLoaded(session.bvid, result.oid, result.pages);
        }
        if (TextUtils.isEmpty(session.title) && !TextUtils.isEmpty(result.title)) {
            session.title = result.title;           // 没带标题时补上，暂停能看到完整标题
        }
        session.cid = result.oid;                   // 历史上报要 cid（视频=弹幕 oid）
    }

    @Override
    public void onDanmakuReady(PlaybackSource result, boolean live) {
        if (live) {
            // 直播重载 / 换清晰度后重建弹幕 WebSocket，避免沿用已断开的旧连接
            danmaku.reconnectLive();
        } else {
            danmaku.loadVideo(result.oid);
        }
    }

    @Override
    public void onLoadFailed(String msg) {
        overlay.setLoadingVisible(false);
        overlay.showInfo(msg);
    }

    @Override
    public void onUpowerExclusive(String title) {
        session.prepared = false;
        overlay.setLoadingVisible(false);
        if (++upowerSkipCount > 3) {
            overlay.showInfo("连续多个视频为充电专属，已停止自动跳过");
            Toast.makeText(activity, "连续多个视频为充电专属，已停止自动跳过",
                    Toast.LENGTH_LONG).show();
            return;
        }
        overlay.showInfo("该视频为充电专属，1.5 秒后自动播放下一条");
        Toast.makeText(activity, "该视频为充电专属，已自动跳过", Toast.LENGTH_LONG).show();
        if (pendingUpowerSkip != null) handler.removeCallbacks(pendingUpowerSkip);
        final Runnable task = new Runnable() {
            @Override
            public void run() {
                if (pendingUpowerSkip != this) return;
                pendingUpowerSkip = null;
                if (!isUiAlive()) return;
                activity.skipUpowerExclusive();
            }
        };
        pendingUpowerSkip = task;
        handler.postDelayed(task, 1_500);
    }

    @Override
    public void onStoppedForReload() {
        session.prepared = false;
    }

    @Override
    public void cancelKeySeek() {
        keySeek.cancel();
    }

    @Override
    public void showHud(String text) {
        overlay.showHud(text);
    }

    @Override
    public void setPlayInfo(String text) {
        session.playInfoText = text == null ? "" : text;
        // 从视频卡片直接进入全屏播放（或切到新视频 / 新分P）时，用左上角信息块样式显示起播信息 4 秒；
        // 同一个视频/分P 重复起播（如切清晰度）不重复弹
        String key = session.isPgc() ? ("pgc:" + session.epId) : (session.bvid + "#" + session.cid);
        if (!key.equals(startInfoKey)) {
            startInfoKey = key;
            overlay.showStartInfo(4000);
        }
    }

    // ================= PlayerPlaybackMonitor.Host =================

    @Override
    public boolean isPrepared() {
        return session.prepared;
    }

    @Override
    public boolean isDestroyed() {
        return session.destroyed;
    }

    @Override
    public long getTotalDurationMs() {
        return session.totalDurationMs;
    }

    @Override
    public void onNearEndPrefetch() {
        prefetchPlanner.request(true);
    }

    @Override
    public void onLiveStall() {
        PlaybackStats.recordLiveStall();
        engine.retryLive(PlaybackStats.REASON_LIVE_WATCHDOG);
    }

    @Override
    public void onVodStall() {
        PlaybackStats.recordVodStall();
        if (engine.retryVod(PlaybackStats.REASON_BUFFER_TIMEOUT)) {
            session.vodStallFailedNotified = false;
        } else if (!session.vodStallFailedNotified) {
            // 重试次数耗尽（或当前没有可重试的源）：给一次明确提示，别让用户对着转圈干等
            session.vodStallFailedNotified = true;
            overlay.showInfo("缓冲超时，多次重试失败；按菜单键换清晰度重试");
            overlay.showHud("缓冲超时，请换清晰度重试");
        }
    }
}
