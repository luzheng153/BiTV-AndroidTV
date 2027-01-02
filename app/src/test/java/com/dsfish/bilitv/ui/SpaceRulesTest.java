package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.api.BiliApi;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SpaceRulesTest {

    private static BiliApi.UpCollection col(boolean season, long id) {
        BiliApi.UpCollection c = new BiliApi.UpCollection();
        c.season = season;
        c.id = id;
        return c;
    }

    @Test
    public void isSelfChecksPositiveUidAndNumeric() {
        assertTrue(SpaceRules.isSelf(12345, "12345"));
        assertFalse(SpaceRules.isSelf(12345, "67890"));
        assertFalse(SpaceRules.isSelf(0, "0"));
        assertFalse(SpaceRules.isSelf(-5, "-5"));
        assertFalse(SpaceRules.isSelf(12345, ""));
        assertFalse(SpaceRules.isSelf(12345, "abc"));
        assertFalse(SpaceRules.isSelf(12345, null));
    }

    @Test
    public void statSummaryMatchesOriginalFormat() {
        assertEquals("", SpaceRules.statSummary(0, 0));
        assertEquals("1.2万粉丝", SpaceRules.statSummary(12000, 0));
        assertEquals("36个投稿", SpaceRules.statSummary(0, 36));
        assertEquals("1.2万粉丝 · 36个投稿", SpaceRules.statSummary(12000, 36));
    }

    @Test
    public void nextMenuTargetIndexRespectsOriginalBounds() {
        // 2 个合集时合法目标下标为 0,1,2（collectionTabs.size()==2）
        assertEquals(1, SpaceRules.nextMenuTargetIndex(0, 2, 1));
        assertEquals(0, SpaceRules.nextMenuTargetIndex(1, 2, -1));
        assertEquals(2, SpaceRules.nextMenuTargetIndex(1, 2, 1));
        assertEquals(-1, SpaceRules.nextMenuTargetIndex(0, 2, -1));
        assertEquals(-1, SpaceRules.nextMenuTargetIndex(2, 2, 1));
        // 0 个合集时只能停在「全部视频投稿」
        assertEquals(-1, SpaceRules.nextMenuTargetIndex(0, 0, 1));
        assertEquals(0, SpaceRules.nextMenuTargetIndex(1, 0, -1));
    }

    @Test
    public void shouldReloadCollectionLogic() {
        assertTrue(SpaceRules.shouldReloadCollection(true, 10));
        assertTrue(SpaceRules.shouldReloadCollection(false, 0));
        assertFalse(SpaceRules.shouldReloadCollection(false, 3));
    }

    @Test
    public void loadBlockReasonPriorities() {
        assertEquals(SpaceRules.LOAD_SKIP_BUSY_OR_ENDED,
                SpaceRules.loadBlockReason(true, true, false, 0, false));
        assertEquals(SpaceRules.LOAD_SKIP_BUSY_OR_ENDED,
                SpaceRules.loadBlockReason(false, false, true, 10, true));
        assertEquals(SpaceRules.LOAD_NEED_LOGIN,
                SpaceRules.loadBlockReason(false, true, false, 0, false));
        assertEquals(SpaceRules.LOAD_INVALID_COLLECTION,
                SpaceRules.loadBlockReason(false, true, true, 0, false));
        assertEquals(SpaceRules.LOAD_OK,
                SpaceRules.loadBlockReason(false, true, true, 88, false));
        assertEquals(SpaceRules.LOAD_OK,
                SpaceRules.loadBlockReason(false, true, false, 0, true));
    }

    @Test
    public void containsCollectionUsesKeyPrefix() {
        List<BiliApi.UpCollection> list = new ArrayList<>();
        list.add(col(true, 7));
        assertTrue(SpaceRules.containsCollection(list, col(true, 7)));
        // 合集 id=7 与系列 id=7 是不同 key
        assertFalse(SpaceRules.containsCollection(list, col(false, 7)));
        assertFalse(SpaceRules.containsCollection(list, null));
        assertFalse(SpaceRules.containsCollection(null, col(true, 7)));
    }
}
