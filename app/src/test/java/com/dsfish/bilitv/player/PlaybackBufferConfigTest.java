package com.dsfish.bilitv.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PlaybackBufferConfigTest {

    private static void assertValid(PlaybackBufferConfig.Values v) {
        // 与 ExoPlayer DefaultLoadControl.Builder 的校验条件保持一致
        assertTrue(v.minBufferMs > 0);
        assertTrue(v.maxBufferMs >= v.minBufferMs);
        assertTrue(v.bufferForPlaybackMs > 0 && v.bufferForPlaybackMs <= v.minBufferMs);
        assertTrue(v.bufferAfterRebufferMs > 0 && v.bufferAfterRebufferMs <= v.minBufferMs);
        assertTrue(v.targetBufferBytes > 0);
    }

    @Test
    public void pointAndLiveConfigsAreValid() {
        assertValid(PlaybackBufferConfig.VOD);
        assertValid(PlaybackBufferConfig.LIVE);
        assertEquals(PlaybackBufferConfig.VOD, PlaybackBufferConfig.of(false));
        assertEquals(PlaybackBufferConfig.LIVE, PlaybackBufferConfig.of(true));
    }

    @Test
    public void vodBuffersDeeperWhileLiveCapsAheadAndMemory() {
        PlaybackBufferConfig.Values vod = PlaybackBufferConfig.of(false);
        PlaybackBufferConfig.Values live = PlaybackBufferConfig.of(true);

        assertTrue(vod.maxBufferMs > live.maxBufferMs);
        assertTrue(vod.bufferAfterRebufferMs > live.bufferAfterRebufferMs);
        assertTrue(vod.targetBufferBytes > live.targetBufferBytes);
        assertTrue(vod.bufferForPlaybackMs <= 2_000);
        assertTrue(live.bufferForPlaybackMs <= 1_500);
        assertTrue(live.maxBufferMs <= 16_000);
    }
}
