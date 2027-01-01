package com.dsfish.bilitv.player;

/**
 * ExoPlayer 缓冲参数（点播 / 直播分开），集中管理并便于单测约束关系。
 *
 * 小米盒子 4 的 Android 6 进程堆增长上限只有 128MB，DefaultAllocator 缓冲是 Java byte[]，
 * 显式用 targetBufferBytes 封顶；点播希望缓冲更深抗 Wi-Fi 抖动，直播则封住缓冲上限避免卡顿后积压和内存浪费。
 */
final class PlaybackBufferConfig {

    static final class Values {
        final int minBufferMs;
        final int maxBufferMs;
        final int bufferForPlaybackMs;
        final int bufferAfterRebufferMs;
        final int targetBufferBytes;

        Values(int minBufferMs, int maxBufferMs, int bufferForPlaybackMs,
               int bufferAfterRebufferMs, int targetBufferBytes) {
            this.minBufferMs = minBufferMs;
            this.maxBufferMs = maxBufferMs;
            this.bufferForPlaybackMs = bufferForPlaybackMs;
            this.bufferAfterRebufferMs = bufferAfterRebufferMs;
            this.targetBufferBytes = targetBufferBytes;
        }
    }

    // 点播：首次起播只需 1.5 秒缓冲即可开播（原 2.5 秒）；播稳后继续补到 45 秒上限抗抖动，
    // 重缓冲后多等 8 秒再恢复避免刚恢复又卡；24MB 字节上限保证 1080P 高码率下不会吃满堆。
    static final int VOD_MIN_BUFFER_MS = 20_000;
    static final int VOD_MAX_BUFFER_MS = 45_000;
    static final int VOD_BUFFER_FOR_PLAYBACK_MS = 1_500;
    static final int VOD_BUFFER_AFTER_REBUFFER_MS = 8_000;
    static final int VOD_TARGET_BUFFER_BYTES = 24 * 1024 * 1024;

    // 直播：8 秒底量保抖动，上限从 32 秒收紧到 16 秒、字节上限从 24MB 降到 12MB，
    // 卡顿恢复后不会继续堆一大段旧流；首次起播等待 1.2 秒即可出画面。
    static final int LIVE_MIN_BUFFER_MS = 8_000;
    static final int LIVE_MAX_BUFFER_MS = 16_000;
    static final int LIVE_BUFFER_FOR_PLAYBACK_MS = 1_200;
    static final int LIVE_BUFFER_AFTER_REBUFFER_MS = 3_000;
    static final int LIVE_TARGET_BUFFER_BYTES = 12 * 1024 * 1024;

    static final Values VOD = new Values(
            VOD_MIN_BUFFER_MS, VOD_MAX_BUFFER_MS, VOD_BUFFER_FOR_PLAYBACK_MS,
            VOD_BUFFER_AFTER_REBUFFER_MS, VOD_TARGET_BUFFER_BYTES);
    static final Values LIVE = new Values(
            LIVE_MIN_BUFFER_MS, LIVE_MAX_BUFFER_MS, LIVE_BUFFER_FOR_PLAYBACK_MS,
            LIVE_BUFFER_AFTER_REBUFFER_MS, LIVE_TARGET_BUFFER_BYTES);

    static Values of(boolean live) {
        return live ? LIVE : VOD;
    }

    private PlaybackBufferConfig() {
    }
}
