package com.dsfish.bilitv.api;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class LibraryApiHistoryTest {

    @Test
    public void extractsLiveRoomIdFromHistoryUri() {
        assertEquals(12345L, LibraryApi.liveRoomIdFromUri("https://live.bilibili.com/12345?broadcast_type=0"));
        assertEquals(67890L, LibraryApi.liveRoomIdFromUri("https://live.bilibili.com/blanc/67890?liteVersion=true"));
        assertEquals(24680L, LibraryApi.liveRoomIdFromUri("https://live.bilibili.com/h5/24680?liteVersion=true"));
        assertEquals(0L, LibraryApi.liveRoomIdFromUri("https://www.bilibili.com/video/BV1xx"));
        assertEquals(0L, LibraryApi.liveRoomIdFromUri(""));
        assertEquals(0L, LibraryApi.liveRoomIdFromUri(null));
    }
}