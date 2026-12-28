package com.dsfish.bilitv.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DanmakuBlockSettingsTest {

    @Before
    public void setUp() throws Exception {
        TestPrefs.install();
        DanmakuBlockSettings.resetForTest();
        DanmakuBlockSettings.reload();
    }

    @After
    public void tearDown() throws Exception {
        DanmakuBlockSettings.resetForTest();
        TestPrefs.clear();
    }

    @Test
    public void blocksByCaseInsensitiveSubstring() {
        assertEquals(DanmakuBlockSettings.ADD_OK, DanmakuBlockSettings.addKeyword("Spam"));
        assertEquals(DanmakuBlockSettings.ADD_OK, DanmakuBlockSettings.addKeyword("剧透"));
        assertTrue(DanmakuBlockSettings.isBlocked("这里有 SPAM 广告"));
        assertTrue(DanmakuBlockSettings.isBlocked("前方剧透注意"));
        assertFalse(DanmakuBlockSettings.isBlocked("普通弹幕"));
        assertFalse(DanmakuBlockSettings.isBlocked(""));
        assertFalse(DanmakuBlockSettings.isBlocked(null));
    }

    @Test
    public void rejectsEmptyDuplicateTooLongAndOverLimit() {
        assertEquals(DanmakuBlockSettings.ADD_EMPTY, DanmakuBlockSettings.addKeyword("   "));
        assertEquals(DanmakuBlockSettings.ADD_EMPTY, DanmakuBlockSettings.addKeyword(null));

        StringBuilder tooLong = new StringBuilder();
        for (int i = 0; i < DanmakuBlockSettings.MAX_KEYWORD_LENGTH + 1; i++) {
            tooLong.append('长');
        }
        assertEquals(DanmakuBlockSettings.ADD_TOO_LONG, DanmakuBlockSettings.addKeyword(tooLong.toString()));

        assertEquals(DanmakuBlockSettings.ADD_OK, DanmakuBlockSettings.addKeyword("AbC"));
        assertEquals(DanmakuBlockSettings.ADD_DUPLICATE, DanmakuBlockSettings.addKeyword("abc"));
        assertEquals(DanmakuBlockSettings.ADD_DUPLICATE, DanmakuBlockSettings.addKeyword("  ABC  "));
        assertEquals(1, DanmakuBlockSettings.count());

        for (int i = 1; i < DanmakuBlockSettings.MAX_KEYWORDS; i++) {
            assertEquals(DanmakuBlockSettings.ADD_OK, DanmakuBlockSettings.addKeyword("kw" + i));
        }
        assertEquals(DanmakuBlockSettings.MAX_KEYWORDS, DanmakuBlockSettings.count());
        assertEquals(DanmakuBlockSettings.ADD_LIMIT, DanmakuBlockSettings.addKeyword("kw_overflow"));
    }

    @Test
    public void addsPersistsRemovesAndClears() {
        assertEquals(DanmakuBlockSettings.ADD_OK, DanmakuBlockSettings.addKeyword("  广告  "));
        assertEquals(DanmakuBlockSettings.ADD_OK, DanmakuBlockSettings.addKeyword("引战"));
        List<String> list = DanmakuBlockSettings.keywords();
        assertEquals(2, list.size());
        assertEquals("广告", list.get(0));
        assertEquals("引战", list.get(1));

        // 模拟进程重启：清内存缓存后应从 SharedPreferences 原样恢复
        DanmakuBlockSettings.resetForTest();
        DanmakuBlockSettings.reload();
        assertEquals(2, DanmakuBlockSettings.count());
        assertTrue(DanmakuBlockSettings.isBlocked("这是广告弹幕"));
        assertEquals("广告", DanmakuBlockSettings.keywords().get(0));

        assertTrue(DanmakuBlockSettings.removeKeyword("广告"));
        assertFalse(DanmakuBlockSettings.removeKeyword("不存在"));
        assertFalse(DanmakuBlockSettings.isBlocked("这是广告弹幕"));
        assertTrue(DanmakuBlockSettings.isBlocked("引战内容"));

        DanmakuBlockSettings.clear();
        assertEquals(0, DanmakuBlockSettings.count());
        assertFalse(DanmakuBlockSettings.isBlocked("引战内容"));
        DanmakuBlockSettings.resetForTest();
        DanmakuBlockSettings.reload();
        assertEquals(0, DanmakuBlockSettings.count());
    }

    @Test
    public void parsesStoredKeywordsAndSanitizesInput() {
        Sp.put("dm_block_keywords", "  广告 \n\nSPAM\n广告\n防走失\n");
        DanmakuBlockSettings.resetForTest();
        DanmakuBlockSettings.reload();
        List<String> list = DanmakuBlockSettings.keywords();
        assertEquals(3, list.size());
        assertEquals("广告", list.get(0));
        assertEquals("SPAM", list.get(1));
        assertEquals("防走失", list.get(2));
        assertTrue(DanmakuBlockSettings.isBlocked("spam 测试"));

        assertEquals(DanmakuBlockSettings.ADD_OK, DanmakuBlockSettings.addKeyword("多行\n关键词"));
        assertEquals("多行 关键词", DanmakuBlockSettings.keywords().get(3));
        assertTrue(DanmakuBlockSettings.isBlocked("多行 关键词"));
    }
}