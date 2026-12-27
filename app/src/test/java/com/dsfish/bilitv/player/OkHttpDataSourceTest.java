package com.dsfish.bilitv.player;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class OkHttpDataSourceTest {

    @Test
    public void rangeHeaderFormatsCorrectly() {
        // C.LENGTH_UNSET = -1（直接写 -1L 避免纯 JVM 加载 android 常量类）
        assertNull(OkHttpDataSource.rangeHeader(0L, -1L));
        assertEquals("bytes=500-", OkHttpDataSource.rangeHeader(500L, -1L));
        assertEquals("bytes=100-149", OkHttpDataSource.rangeHeader(100L, 50L));
        assertEquals("bytes=0-0", OkHttpDataSource.rangeHeader(0L, 1L));
        assertEquals("bytes=0-49", OkHttpDataSource.rangeHeader(-10L, 50L));
    }

    @Test
    public void parseContentRangeStartExtractsOffset() {
        assertEquals(123L, OkHttpDataSource.parseContentRangeStart("bytes 123-456/789"));
        assertEquals(0L, OkHttpDataSource.parseContentRangeStart("bytes 0-1023/50000"));
        assertEquals(-1L, OkHttpDataSource.parseContentRangeStart("invalid"));
        assertEquals(-1L, OkHttpDataSource.parseContentRangeStart(null));
        assertEquals(-1L, OkHttpDataSource.parseContentRangeStart("items 10-20"));
    }

    @Test
    public void skipFullyAdvancesStreamAndHandlesShortStream() throws IOException {
        byte[] data = new byte[100];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i % 127);

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        assertEquals(30L, OkHttpDataSource.skipFully(in, 30L));
        assertEquals(30, in.read());

        // 流里只剩 69 字节但要求跳 200：应返回实际跳过的字节数而非假报完成
        assertEquals(69L, OkHttpDataSource.skipFully(in, 200L));
        assertEquals(-1, in.read());
    }
}
