package com.dsfish.bilitv.player;

import android.net.Uri;
import android.text.TextUtils;

import com.dsfish.bilitv.api.BiliApi;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 后台取流：把 Intent 与当前清晰度/解码偏好解析成可播放的 {@link PlaybackSource}。
 * 直播选路、番剧取流、普通视频分 P 时长计算都在这里完成，不碰 UI 与播放器状态。
 */
final class PlaybackSourceResolver {

    /** 起播取流时的并行小任务（videoInfo + playurl / pgcUrl + season 详情） */
    private static final ExecutorService RESOLVE_POOL =
            Executors.newFixedThreadPool(2, new ThreadFactory() {
                private final AtomicInteger seq = new AtomicInteger();

                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "playback-resolve-" + seq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }
            });

    private static <T> T await(Future<T> future) throws Exception {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Exception("取流被取消", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new Exception(cause);
        }
    }

    /** 充电专属且当前账号没有解锁：取流前就拦下，避免 playurl 只返回试看/空流导致一直转圈。 */
    static final class UpowerExclusiveException extends Exception {
        final String title;

        UpowerExclusiveException(String title) {
            super("充电专属视频");
            this.title = title == null ? "" : title;
        }
    }

    static final class Request {
        final boolean live;
        final boolean pgc;
        final String bvid;
        final long roomId;
        final long epId;
        final long cid;
        final int qn;
        final int wantCodec;
        final boolean wantDolby;
        final String liveForceUrl;
        final Set<String> liveTried;

        Request(boolean live, boolean pgc, String bvid, long roomId, long epId, long cid,
                int qn, int wantCodec, boolean wantDolby,
                String liveForceUrl, Set<String> liveTried) {
            this.live = live;
            this.pgc = pgc;
            this.bvid = bvid;
            this.roomId = roomId;
            this.epId = epId;
            this.cid = cid;
            this.qn = qn;
            this.wantCodec = wantCodec;
            this.wantDolby = wantDolby;
            this.liveForceUrl = liveForceUrl;
            this.liveTried = liveTried;
        }
    }

    static PlaybackSource resolve(Request req) throws Exception {
        PlaybackSource r = new PlaybackSource();
        if (req.live) {
            BiliApi.LiveUrl lu = BiliApi.liveUrl(req.roomId, req.qn, req.wantCodec);
            r.hls = lu.hls;
            r.codec = "hevc".equalsIgnoreCase(lu.codec) ? 12 : 7;
            r.qn = req.qn;
            r.width = lu.width;
            r.height = lu.height;
            // 同一路流接口通常给 2~4 个 host，先并发探测挑响应最快的，
            // 其余按顺序留着，播放中断时自动换下一个（见 PlayerActivity.onPlayerError）
            List<String> cands = new ArrayList<>(lu.candidates);
            if (cands.isEmpty() && !TextUtils.isEmpty(lu.url)) cands.add(lu.url);
            String picked;
            if (!TextUtils.isEmpty(req.liveForceUrl) && cands.remove(req.liveForceUrl)) {
                picked = req.liveForceUrl;          // 上一次失败后指定的下一个源
            } else {
                // 强制源不在新列表里：优先挑这一轮还没试过的 host
                List<String> fresh = new ArrayList<>();
                for (String u : cands) {
                    if (!req.liveTried.contains(u)) fresh.add(u);
                }
                picked = BiliApi.pickUrlFast(fresh.isEmpty() ? new ArrayList<>(cands) : fresh);
            }
            if (!TextUtils.isEmpty(picked)) {
                cands.remove(picked);
                cands.add(0, picked);
            }
            r.liveUrls = cands;
            r.url = cands.isEmpty() ? lu.url : cands.get(0);
            com.dsfish.bilitv.AppLog.i("BiliTV", "live hosts=" + cands.size()
                    + " pick=" + Uri.parse(r.url).getHost());
            return r;
        }

        if (req.pgc) {
            if (req.epId <= 0) throw new Exception("缺少剧集信息");
            final long epId = req.epId;
            // 整季详情与取流互不依赖，并行请求，少等一个 RTT
            Future<BiliApi.Season> seasonFuture = RESOLVE_POOL.submit(new Callable<BiliApi.Season>() {
                @Override
                public BiliApi.Season call() throws Exception {
                    return BiliApi.pgcSeasonByEp(epId);
                }
            });
            BiliApi.PgcUrl p;
            try {
                p = BiliApi.pgcUrl(req.epId, req.qn, req.wantDolby, req.wantCodec);
            } catch (Exception e) {
                seasonFuture.cancel(true);
                throw e;
            }
            // 优先 DASH（1080P 高码率只有 DASH 通道有），MP4 仅兜底
            r.vUrl = p.videoUrl;
            r.aUrl = p.audioUrl;
            r.vUrls = p.videoUrls;
            r.aUrls = p.audioUrls;
            r.mp4Urls = p.urls;             // MP4 兜底的全部候选（断流换源用）
            r.url = TextUtils.isEmpty(p.videoUrl) ? BiliApi.pickUrlFast(p.urls) : "";
            r.qn = p.videoId > 0 ? p.videoId : p.quality;
            r.preview = p.preview;
            r.codec = p.videoCodec > 0 ? p.videoCodec : 7;
            r.audioCodec = p.audioCodec;
            r.accept = p.accept;
            long cid = p.cid;
            long durMs = p.durationMs;
            // 整季详情带短期缓存：一次拿到就同时补齐当前 cid、时长与右侧剧集列表，
            // 不再让 pgcCid / pgcEpDuration 各自完整拉一遍全季详情。
            try {
                BiliApi.Season season = await(seasonFuture);
                if (season != null && season.episodes != null && !season.episodes.isEmpty()) {
                    r.pages = new ArrayList<>();
                    for (int i = 0; i < season.episodes.size(); i++) {
                        BiliApi.Ep ep = season.episodes.get(i);
                        if (ep == null) continue;
                        BiliApi.Pg g = new BiliApi.Pg();
                        g.page = r.pages.size() + 1;
                        g.cid = ep.cid;
                        g.epId = ep.epId;
                        g.part = ep.longTitle != null ? ep.longTitle : "";
                        g.durationMs = ep.durationMs;
                        r.pages.add(g);
                        if (ep.epId == req.epId) {
                            if (cid <= 0 && ep.cid > 0) cid = ep.cid;
                            if (durMs <= 0 && ep.durationMs > 0) durMs = ep.durationMs;
                            // 番剧字幕 /x/player/wbi/v2 需要 bvid 或 aid（session.bvid 为空），这里补上当前集的 aid
                            if (ep.aid > 0) r.aid = ep.aid;
                        }
                    }
                    if (TextUtils.isEmpty(r.title) && !TextUtils.isEmpty(season.title)) r.title = season.title;
                }
            } catch (Exception se) {
                com.dsfish.bilitv.AppLog.w("BiliTV", "pgc episodes fill failed (fallback): " + se.getMessage());
            }
            r.oid = cid > 0 ? cid : BiliApi.pgcCid(req.epId);
            r.durationMs = durMs > 0 ? durMs : BiliApi.pgcEpDuration(req.epId);
            return r;
        }

        BiliApi.VideoInfo vi;
        BiliApi.VideoUrl v;
        if (req.cid > 0) {
            // 分 P / 历史续播等已知 cid 的场景：videoInfo 和 playurl 并行，少等一个 RTT；
            // 充电专属拦截仍以 videoInfo 为准，命中时立即取消在途 playurl。
            final long knownCid = req.cid;
            Future<BiliApi.VideoUrl> playFuture = RESOLVE_POOL.submit(new Callable<BiliApi.VideoUrl>() {
                @Override
                public BiliApi.VideoUrl call() throws Exception {
                    return BiliApi.videoUrl(req.bvid, knownCid, req.qn, req.wantDolby, req.wantCodec);
                }
            });
            try {
                vi = BiliApi.videoInfo(req.bvid);
                if (vi.upowerExclusive && !vi.upowerPlay) {
                    playFuture.cancel(true);
                    throw new UpowerExclusiveException(vi.title);
                }
                v = await(playFuture);
            } catch (Exception e) {
                playFuture.cancel(true);
                throw e;
            }
        } else {
            vi = BiliApi.videoInfo(req.bvid);
            // 充电专属且当前账号未解锁（is_upower_play=false）时直接拦截；
            // 已充电/已解锁的账号 is_upower_play=true，照常取流并播放完整视频。
            if (vi.upowerExclusive && !vi.upowerPlay) {
                throw new UpowerExclusiveException(vi.title);
            }
            // 播放分P 时 cid 已经指定，别再退回第一 P
            long c = req.cid > 0 ? req.cid : vi.cid;
            v = BiliApi.videoUrl(req.bvid, c, req.qn, req.wantDolby, req.wantCodec);
        }
        long c = req.cid > 0 ? req.cid : vi.cid;
        r.pages = vi.pages;
        r.title = vi.title;
        r.aid = vi.aid;
        r.width = vi.width;
        r.height = vi.height;
        r.vUrl = v.videoUrl;
        r.aUrl = v.audioUrl;
        r.vUrls = v.videoUrls;
        r.aUrls = v.audioUrls;
        r.mp4Urls = v.urls;             // MP4 兜底的全部候选（断流换源用）
        r.url = TextUtils.isEmpty(v.videoUrl) ? BiliApi.pickUrlFast(v.urls) : "";
        r.qn = v.videoId > 0 ? v.videoId : v.quality;
        r.codec = v.videoCodec > 0 ? v.videoCodec : 7;
        r.audioCodec = v.audioCodec;
        r.accept = v.accept;
        r.oid = c;
        // 单 P / 分 P：view 接口顶层的 duration 是**整个稿件所有分 P 的总和**
        // （例：5 个 80 多分钟的 P → duration=26503 秒 = 441 分钟），
        // 拿它当当前这一 P 的总时长会让进度条和「已播 / 总时长」全错。
        // 优先用当前 cid 对应那一 P 的时长；匹配不到才退回顶层 duration。
        long pageDurMs = 0;
        if (vi.pages != null) {
            for (BiliApi.Pg g : vi.pages) {
                if (g != null && g.cid == c && g.durationMs > 0) {
                    pageDurMs = g.durationMs;
                    break;
                }
            }
        }
        r.durationMs = pageDurMs > 0 ? pageDurMs
                : (vi.durationMs > 0 ? vi.durationMs : BiliApi.videoDuration(req.bvid));
        return r;
    }

    /** 预取缓存键：必须与真正 load() 的请求参数完全一致，避免拿错清晰度/编码的地址。 */
    static String cacheKey(Request req) {
        if (req == null || req.live) return "";
        // PGC 取流只按 epId 区分（cid 在起播后由结果回填，若计入键会导致预取的 cid=0 与播放时的非零 cid 失配）
        long cidForKey = req.pgc ? 0 : req.cid;
        return (req.pgc ? "P" : "V")
                + "|ep=" + req.epId
                + "|bv=" + (req.bvid == null ? "" : req.bvid)
                + "|cid=" + cidForKey
                + "|qn=" + req.qn
                + "|codec=" + req.wantCodec
                + "|dolby=" + (req.wantDolby ? 1 : 0);
    }

    /** 候选列表里取第 idx 个（列表为空返回 null；下标越界就绕回开头）。 */
    static String nextCand(List<String> list, int idx) {
        if (list == null || list.isEmpty()) return null;
        return list.get(((idx % list.size()) + list.size()) % list.size());
    }

    private PlaybackSourceResolver() {
    }
}
