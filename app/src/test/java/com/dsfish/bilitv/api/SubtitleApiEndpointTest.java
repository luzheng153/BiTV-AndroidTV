package com.dsfish.bilitv.api;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SubtitleApiEndpointTest {

    @Test
    public void subtitleTracksUsesWbiPlayerEndpoint() {
        // 旧 /x/player/v2 会随机返回其它视频的字幕地址或空地址，必须走 /x/player/wbi/v2
        assertEquals("https://api.bilibili.com/x/player/wbi/v2", VideoApi.SUBTITLE_PLAYER_API);
    }
}
