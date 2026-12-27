package com.dsfish.bilitv.player;

import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.view.KeyEvent;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.Player;

/**
 * 原生 MediaSession 封装（minSdk 23 原生支持，不引入兼容库依赖）。
 *
 * 作用：向系统媒体中心 / 语音助手 / 外部蓝牙控制暴露当前播放标题、播放/暂停状态与进度，
 * 并接收 onPlay / onPause / onSeekTo 回调执行播放控制（与遥控器走同一套 playWhenReady + overlay 状态）。
 * 状态在播放页逐帧循环中按 500ms 节流同步一次。
 */
final class PlayerMediaSession {

    private final MediaSession session;
    private final PlayerSession pSession;
    private final PlayerOverlayController overlay;
    private String lastTitle = "";
    private int lastState = -1;
    private long lastPos = -1L;

    PlayerMediaSession(Context context, PlayerSession pSession, PlayerOverlayController overlay) {
        this.pSession = pSession;
        this.overlay = overlay;
        this.session = new MediaSession(context, "BiTV");
        this.session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        this.session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                ExoPlayer p = pSession.player;
                if (p != null && pSession.prepared && !pSession.destroyed) {
                    p.setPlayWhenReady(true);
                    if (overlay != null) overlay.clearSeekFeedback();
                }
            }

            @Override
            public void onPause() {
                ExoPlayer p = pSession.player;
                if (p != null && !pSession.destroyed) {
                    p.setPlayWhenReady(false);
                }
            }

            @Override
            public void onSeekTo(long pos) {
                ExoPlayer p = pSession.player;
                if (p == null || !pSession.prepared || pSession.isLive() || pSession.destroyed) return;
                long dur = p.getDuration();
                long target = Math.max(0L, pos);
                if (dur > 0 && target > dur) target = dur;
                p.seekTo(target);
                if (overlay != null) overlay.seekFeedback();
            }

            @Override
            public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                KeyEvent ev = mediaButtonIntent == null ? null
                        : (KeyEvent) mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (ev != null && ev.getAction() == KeyEvent.ACTION_DOWN
                        && ev.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    ExoPlayer p = pSession.player;
                    if (p != null && pSession.prepared && !pSession.destroyed) {
                        p.setPlayWhenReady(!p.getPlayWhenReady());
                    }
                    return true;
                }
                return super.onMediaButtonEvent(mediaButtonIntent);
            }
        }, null);
        this.session.setActive(true);
        sync(pSession.isLive());
    }

    /** 同步播放状态与进度到系统（幂等，内部只在状态变化或位置跨 500ms 粒度时 setPlaybackState）。 */
    void sync(boolean live) {
        ExoPlayer p = pSession.player;
        int st;
        long pos = 0L;
        float speed = 1f;
        if (p == null || pSession.destroyed || p.getPlaybackState() == Player.STATE_IDLE) {
            st = PlaybackState.STATE_STOPPED;
            pos = PlaybackState.PLAYBACK_POSITION_UNKNOWN;
        } else {
            st = p.getPlayWhenReady() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
            if (p.getPlaybackState() == Player.STATE_ENDED) st = PlaybackState.STATE_STOPPED;
            pos = live ? PlaybackState.PLAYBACK_POSITION_UNKNOWN : Math.max(0L, p.getCurrentPosition());
            speed = p.getPlaybackParameters() != null ? p.getPlaybackParameters().speed : 1f;
        }

        String title = pSession.title == null ? "BiTV" : pSession.title;
        if (!title.equals(lastTitle)) {
            lastTitle = title;
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .build());
        }
        // 播放/暂停状态没变且位置移动不到 500ms 时不重复 setPlaybackState（系统按 speed 自行外推进度）
        if (st == lastState && (pos == PlaybackState.PLAYBACK_POSITION_UNKNOWN
                || Math.abs(pos - lastPos) < 500L)) {
            return;
        }
        lastState = st;
        lastPos = pos;
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(st, pos, speed, SystemClock.elapsedRealtime())
                .build());
    }

    void release() {
        try {
            session.setActive(false);
            session.release();
        } catch (Exception ignored) {
        }
    }
}
