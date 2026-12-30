package com.dsfish.bilitv.player;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import com.dsfish.bilitv.util.PlaySettings;

/**
 * 播放结束后的自动连播调度：按 EndOfPlaybackPolicy 决策走下一集、回第 1 集、原地重播或接相关推荐。
 * 只负责倒计时、异步代次防护与触发，实际切集/重播通过 Host 回到 PlaylistController。
 */
final class PlaylistAutoNextController {

    interface RelatedTargetCallback {
        void onTarget(String bvid, String title);
    }

    interface Host {
        boolean isAlive();

        /** 普通视频或番剧（非直播） */
        boolean isVideoMode();

        boolean hasNextItem();

        /** 列表总集数（分 P / 合集 / 整季剧集） */
        int listSize();

        String nextItemTitle();

        void playNextInList();

        void playFirstInList();

        void replayCurrent();

        /** 仅普通视频（非番剧）可接相关推荐 */
        boolean canPlayRelated();

        void playVideo(String bvid, String title);

        /** 当前播放器是否仍处于播完状态（用于异步相关推荐返回前的二次校验） */
        boolean isPlaybackEnded();

        void fetchFirstRelated(RelatedTargetCallback cb);

        /** 倒计时 / 无相关推荐等提示：播放列表面板不再自动弹出，由实现方改用 HUD 展示 */
        void showAutoNextTitle(String title);

        /** 收起倒计时 HUD：倒计时被取消（打开播放列表 / 暂停 / 切集）或到点触发切换后调用，避免旧倒计时文字残留 */
        void hideAutoNextHud();
    }

    private static final int KIND_NEXT = 1;
    private static final int KIND_WRAP = 2;
    private static final int KIND_RELATED = 3;

    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** 播完自动切下一条的倒计时（秒），0 = 没在倒计时 */
    private int autoNextLeft = 0;
    private int countdownKind = 0;
    /** 每次 onPlaybackEnded / stop 自增：作废之前排队的 post、倒计时结束回调与慢返回的相关推荐请求 */
    private int actionGen = 0;

    PlaylistAutoNextController(Host host) {
        this.host = host;
    }

    boolean isCounting() {
        return autoNextLeft > 0;
    }

    /** 播完后的自动连播 / 重播 / 面板展示策略。 */
    void onPlaybackEnded() {
        stop();
        if (!host.isVideoMode() || !host.isPlaybackEnded()) return;
        EndOfPlaybackPolicy.Decision d = EndOfPlaybackPolicy.decide(
                PlaySettings.playMode(), host.listSize(), host.hasNextItem(),
                PlaySettings.autoNextSec(), host.canPlayRelated(), PlaySettings.autoRelated());
        final int gen = actionGen;
        switch (d.action) {
            case REPLAY_CURRENT:
                // 不在 ExoPlayer 状态回调栈里直接 seekTo，post 到下一轮主循环执行
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != actionGen || !host.isAlive() || !host.isPlaybackEnded()) return;
                        host.replayCurrent();
                    }
                });
                break;
            case PLAY_NEXT:
                if (d.delaySec == 0) {
                    runImmediate(gen, KIND_NEXT);
                } else {
                    // 不自动弹播放列表面板，只在顶部 HUD 提示倒计时，到点自动切下一集
                    startCountdown(d.delaySec, KIND_NEXT);
                }
                break;
            case WRAP_FIRST:
                if (d.delaySec == 0) {
                    runImmediate(gen, KIND_WRAP);
                } else {
                    startCountdown(d.delaySec, KIND_WRAP);
                }
                break;
            case PLAY_RELATED:
                if (d.delaySec == 0) {
                    startRelatedRequest(gen);
                } else {
                    startCountdown(d.delaySec, KIND_RELATED);
                }
                break;
            default:
                // STOP_AT_END：停在片尾，等用户按确定重播 / 手动选集，不主动弹面板
                break;
        }
    }

    private void runImmediate(final int gen, final int kind) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (gen != actionGen || !host.isAlive() || !host.isPlaybackEnded()) return;
                if (kind == KIND_WRAP) host.playFirstInList();
                else host.playNextInList();
            }
        });
    }

    private void startCountdown(int seconds, int kind) {
        autoNextLeft = Math.max(1, seconds);
        countdownKind = kind;
        updateCountdownTitle();
        handler.postDelayed(autoNextTick, 1000);
    }

    private void updateCountdownTitle() {
        if (autoNextLeft <= 0) return;
        if (countdownKind == KIND_RELATED) {
            host.showAutoNextTitle("接下来播放相关推荐（" + autoNextLeft + " 秒后切换）");
        } else if (countdownKind == KIND_WRAP) {
            host.showAutoNextTitle("列表循环：回到第 1 集（" + autoNextLeft + " 秒后切换）");
        } else {
            host.showAutoNextTitle("接下来播放：" + host.nextItemTitle()
                    + "（" + autoNextLeft + " 秒后自动切换）");
        }
    }

    private final Runnable autoNextTick = new Runnable() {
        @Override
        public void run() {
            if (!host.isAlive() || autoNextLeft <= 0) return;
            autoNextLeft--;
            if (autoNextLeft <= 0) {
                int kind = countdownKind;
                autoNextLeft = 0;
                countdownKind = 0;
                host.hideAutoNextHud();
                final int gen = actionGen;
                if (kind == KIND_RELATED) {
                    startRelatedRequest(gen);
                } else {
                    runImmediate(gen, kind);
                }
                return;
            }
            updateCountdownTitle();
            handler.postDelayed(this, 1000);
        }
    };

    /**
     * 异步拉相关推荐第一条：先 post 一层，确保即使相关推荐缓存命中导致同步回调，
     * `playVideo -> player.stop()/load()` 也不会发生在 ExoPlayer 的 onPlaybackStateChanged 回调栈里。
     * 再用 actionGen + isPlaybackEnded 双保险，防止等待期间用户手动切集/重播后旧回调抢跳。
     */
    private void startRelatedRequest(final int gen) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (gen != actionGen || !host.isAlive() || !host.isPlaybackEnded()) return;
                host.fetchFirstRelated(new RelatedTargetCallback() {
                    @Override
                    public void onTarget(String bvid, String title) {
                        if (gen != actionGen || !host.isAlive() || !host.isPlaybackEnded()) return;
                        if (TextUtils.isEmpty(bvid)) {
                            host.showAutoNextTitle("没有可连播的相关推荐，已停止连播");
                            return;
                        }
                        host.playVideo(bvid, title);
                    }
                });
            }
        });
    }

    void stop() {
        // 倒计时 HUD 是我们挂上去的：取消倒计时时一并收起，否则旧的「（N 秒后自动切换）」会一直挂到 4 秒自动隐藏
        boolean hadCountdown = autoNextLeft > 0 || countdownKind != 0;
        autoNextLeft = 0;
        countdownKind = 0;
        actionGen++;
        handler.removeCallbacks(autoNextTick);
        if (hadCountdown) host.hideAutoNextHud();
    }

    void destroy() {
        stop();
        handler.removeCallbacksAndMessages(null);
    }
}
