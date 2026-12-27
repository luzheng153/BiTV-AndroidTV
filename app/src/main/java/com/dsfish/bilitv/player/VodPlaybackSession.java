package com.dsfish.bilitv.player;

import android.text.TextUtils;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.PlaybackException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 点播播放会话：预取缓存命中、点播取流、杜比音轨回退、点播换源重试与下一集地址预取。
 * 直播相关逻辑由 LivePlaybackSession 处理，共享的取流/起播/清晰度能力通过引擎访问。
 */
final class VodPlaybackSession implements PlaybackErrorRecovery.Host {

    private final PlayerPlaybackEngine engine;
    private final PlaybackErrorRecovery recovery;
    private PlaybackPrefetcher prefetcher;

    VodPlaybackSession(PlayerPlaybackEngine engine) {
        this.engine = engine;
        this.recovery = new PlaybackErrorRecovery(this);
        this.prefetcher = new PlaybackPrefetcher(engine.activity, new PlaybackPrefetcher.Prefs() {
            @Override
            public int codecPref() {
                return VodPlaybackSession.this.engine.quality.requestCodec();
            }
        });
    }

    /** 当前页面内最近一次成功解析的地址快照：回前台/切后台回来时先用它原地恢复，省掉 videoInfo/playurl 往返。 */
    private PlaybackSource sessionCacheSource;
    private String sessionCacheBvid = "";
    private long sessionCacheEpId = -1;
    private int sessionCacheQn = -1;
    private int sessionCacheCodec = -1;
    private boolean sessionCacheDolby = false;

    void load(int seq) {
        final String bvid = engine.host.getBvid();
        final long epId = engine.host.getEpId();
        final long cid = engine.host.getCid();
        final boolean pgc = engine.host.isPgc();
        final int reqQn = engine.quality.requestQn(false);
        final int reqCodec = engine.quality.requestCodec();
        final boolean reqDolby = engine.quality.requestDolby();
        final PlaybackSourceResolver.Request req = new PlaybackSourceResolver.Request(
                false, pgc, bvid, engine.host.getRoomId(), epId, cid,
                reqQn, reqCodec, reqDolby, null, Collections.<String>emptySet());

        final String cacheKey = PlaybackSourceResolver.cacheKey(req);
        // 首次加载时 cid 常为 0，起播后 session.cid 被回填成真实 cid：用解析后的 oid 比对，保证同一条流能命中
        boolean sameCid = pgc || cid == 0 || (sessionCacheSource != null && cid == sessionCacheSource.oid);
        String curBvid = bvid == null ? "" : bvid;
        if (sessionCacheSource != null && sessionCacheBvid.equals(curBvid)
                && sessionCacheEpId == epId && sessionCacheQn == reqQn
                && sessionCacheCodec == reqCodec && sessionCacheDolby == reqDolby && sameCid
                && (!TextUtils.isEmpty(sessionCacheSource.url) || !TextUtils.isEmpty(sessionCacheSource.vUrl))) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "session source cache hit (resume/reload without re-resolving)");
            handleLoaded(seq, sessionCacheSource, req, false);
            return;
        }
        PlaybackSource cached = PlaybackPrefetchCache.take(cacheKey);
        if (cached != null && (!TextUtils.isEmpty(cached.url) || !TextUtils.isEmpty(cached.vUrl))) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "prefetch hit " + (engine.host.isPgc() ? "ep=" + epId : bvid)
                    + " cid=" + cid + " qn=" + cached.qn + " codec=" + cached.codec);
            PlaybackStats.recordPrefetchHit();
            handleLoaded(seq, cached, req, true);
            return;
        }

        engine.sourceLoader.resolve(req, seq, new PlaybackSourceLoader.Listener() {
            @Override
            public void onSourceLoaded(int loadedSeq, PlaybackSource result) {
                handleLoaded(loadedSeq, result, req, true);
            }

            @Override
            public void onSourceError(int failedSeq, Exception e) {
                engine.handleLoadError(failedSeq, e);
            }
        });
    }

    private void handleLoaded(int seq, PlaybackSource result, PlaybackSourceResolver.Request req,
                              boolean cacheForSession) {
        if (!engine.acceptLoaded(seq, result)) return;
        if (!engine.quality.isNoDolby() && "DOLBY".equals(result.audioCodec)
                && !Sp.getBool("dolby_on", false)) {
            engine.quality.setNoDolby(true);
            clearSessionSourceCache();
            engine.load(false);
            return;
        }
        if (cacheForSession) {
            sessionCacheBvid = req.bvid == null ? "" : req.bvid;
            sessionCacheEpId = req.epId;
            // 首次请求 116 可能实际下发 112：起播后 requestQn() 已按 videoQns[qnIndex] 返回 112，这里记实际播放档位对齐
            sessionCacheQn = result.qn;
            sessionCacheCodec = req.wantCodec;
            sessionCacheDolby = req.wantDolby;
            sessionCacheSource = result;
        }
        engine.host.onSourceMetadata(result);
        recovery.onSourceLoaded(result);
        engine.mediaLauncher.play(result.url, result.vUrl, result.aUrl, result.vUrls, result.aUrls,
                false, result.qn, result.preview, result.accept, result.codec,
                result.audioCodec, result.hls);
        if (!engine.host.isForeground()) return;
        engine.host.onDanmakuReady(result, false);
    }

    boolean handlePlaybackError(PlaybackException error) {
        return recovery.handlePlaybackError(error);
    }

    boolean retryVod(String why) {
        // 断流/卡死重试说明当前缓存地址可能不可靠：下次 load 重新向接口取最新地址
        clearSessionSourceCache();
        return recovery.retryVod(why);
    }

    private void clearSessionSourceCache() {
        sessionCacheBvid = "";
        sessionCacheEpId = -1;
        sessionCacheSource = null;
    }


    void resetRetryCounts() {
        recovery.resetRetryCounts();
    }

    void resetForNewItem() {
        clearSessionSourceCache();
        recovery.resetForNewItem();
    }

    void clearLastRes() {
        recovery.clearLastRes();
    }

    void onNetworkChanged() {
        clearSessionSourceCache();
        recovery.onNetworkChanged();
    }

    void onPlaybackStable() {
        recovery.onPlaybackStable();
    }

    void cancelPendingPrefetch() {
        if (prefetcher != null) prefetcher.cancelPending();
    }

    void prefetchVideo(String bvid, long cid, boolean force) {
        if (TextUtils.isEmpty(bvid) || prefetcher == null) return;
        prefetcher.prefetchVideo(bvid, cid, force);
    }

    void prefetchPgcNext(long seasonId, long currentEpId, boolean force) {
        if (currentEpId <= 0 || prefetcher == null) return;
        prefetcher.prefetchPgcNext(seasonId, currentEpId, force);
    }

    void destroy() {
        if (prefetcher != null) prefetcher.destroy();
    }

    // ================= PlaybackErrorRecovery.Host =================

    @Override
    public boolean isForeground() {
        return engine.host.isForeground();
    }

    @Override
    public long getCurrentPositionMs() {
        ExoPlayer p = engine.host.getPlayer();
        return p == null ? -1 : p.getCurrentPosition();
    }

    @Override
    public AppCompatActivity activity() {
        return engine.activity;
    }

    @Override
    public int currentCodec() {
        return engine.quality.getCurrentCodec();
    }

    @Override
    public void setCodecPref(int codec) {
        engine.quality.setCodecPref(codec);
    }

    @Override
    public boolean noDolby() {
        return engine.quality.isNoDolby();
    }

    @Override
    public void setNoDolby(boolean noDolby) {
        engine.quality.setNoDolby(noDolby);
    }

    @Override
    public String currentAudioCodec() {
        return engine.quality.getCurrentAudioCodec();
    }

    @Override
    public void setReloadCodecOverride(int codec) {
        engine.quality.setReloadCodecOverride(codec);
    }

    @Override
    public boolean lowerOneQn() {
        return engine.quality.lowerOneQn(false);
    }

    @Override
    public int qnIndex() {
        return engine.quality.getQnIndex();
    }

    @Override
    public void showHud(String text) {
        engine.host.showHud(text);
    }

    @Override
    public void stopForReload() {
        engine.stopForReload();
    }

    @Override
    public void load(boolean resetVodRetry) {
        engine.load(resetVodRetry);
    }

    @Override
    public void replayVodCandidate(String url, String vUrl, String aUrl, PlaybackSource r) {
        engine.mediaLauncher.play(url, vUrl, aUrl, r.vUrls, r.aUrls, false,
                engine.quality.getCurrentVideoQn(), r.preview,
                new ArrayList<>(engine.quality.getVideoQns()),
                engine.quality.getCurrentCodec(), engine.quality.getCurrentAudioCodec(), false);
    }

    @Override
    public void savePendingSeek(long positionMs) {
        engine.setPendingSeekMs(positionMs);
    }
}