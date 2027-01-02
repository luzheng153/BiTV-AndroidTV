package com.dsfish.bilitv.api;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** 空间页（投稿 vlist / 合集 / 系列 / 投稿兜底）条目上传时间字段解析。 */
public class SpacePubAtTest {

    @Test
    public void vlistUsesCreated() throws Exception {
        JSONObject it = new JSONObject("{\"bvid\":\"BV1xx\",\"created\":1700000000}");
        assertEquals(1700000000L, ApiUtils.spacePubAt(it));
    }

    @Test
    public void archivesPreferPubdateOverCtime() throws Exception {
        JSONObject it = new JSONObject("{\"pubdate\":1790238000,\"ctime\":1790171297}");
        assertEquals(1790238000L, ApiUtils.spacePubAt(it));
    }

    @Test
    public void archivesFallBackToCtime() throws Exception {
        JSONObject it = new JSONObject("{\"pubdate\":0,\"ctime\":1790171297}");
        assertEquals(1790171297L, ApiUtils.spacePubAt(it));
    }

    @Test
    public void missingOrNullIsZero() throws Exception {
        assertEquals(0L, ApiUtils.spacePubAt(new JSONObject("{\"bvid\":\"BV1xx\"}")));
        assertEquals(0L, ApiUtils.spacePubAt(null));
        assertEquals(0L, ApiUtils.spacePubAt(new JSONObject("{\"pubdate\":-1,\"ctime\":0}")));
    }
}
