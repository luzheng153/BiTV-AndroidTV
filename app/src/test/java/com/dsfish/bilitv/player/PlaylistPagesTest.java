package com.dsfish.bilitv.player;

import com.dsfish.bilitv.api.BiliApi;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PlaylistPagesTest {

    private static BiliApi.Pg pg(int page, long cid, String part) {
        BiliApi.Pg g = new BiliApi.Pg();
        g.page = page;
        g.cid = cid;
        g.part = part;
        return g;
    }

    @Test
    public void multiPageVideoLocatesCurrentPageByCid() {
        PlaylistPages pages = new PlaylistPages();
        List<BiliApi.Pg> loaded = Arrays.asList(pg(1, 11L, "开场"), pg(2, 22L, "正片"));
        assertTrue(pages.setLoaded("BV1xx", 22L, loaded));
        assertEquals(2, pages.size());
        assertFalse(pages.isSeason());
        assertEquals(2, pages.curPage());
        assertFalse(pages.hasNextItem());
        assertNull(pages.nextPage());
        assertEquals("BV1xx", pages.bvid());
        assertTrue(pages.fullTitle("标题").contains("P2 正片"));
        assertEquals("暂无下一条", pages.nextItemTitle());
        pages.setCurPage(1);
        assertTrue(pages.hasNextItem());
        assertEquals(2, pages.nextPage().page);
        assertEquals("P2 正片", pages.nextItemTitle());
    }

    @Test
    public void seasonLocatesEpisodeByBvidAndReportsNext() {
        BiliApi.Pg ep1 = pg(1, 11L, "第一集");
        ep1.bvid = "BVep1";
        BiliApi.Pg ep2 = pg(2, 22L, "第二集");
        ep2.bvid = "BVep2";
        BiliApi.Pg ep3 = pg(3, 33L, "第三集");
        ep3.bvid = "BVep3";

        PlaylistPages pages = new PlaylistPages();
        assertTrue(pages.setLoaded("BVep1", 0L, Arrays.asList(ep1, ep2, ep3)));
        assertTrue(pages.isSeason());
        assertEquals(1, pages.curPage());
        assertTrue(pages.hasNextItem());
        assertEquals(2, pages.nextPage().page);
        assertEquals("第2集 第二集", pages.nextItemTitle());
        assertTrue(pages.fullTitle("标题").contains("第1集 第一集"));
        assertEquals(2, pages.findPage(2).page);
        assertNull(pages.findPage(99));
    }

    @Test
    public void duplicateOrEmptyLoadIsIgnored() {
        PlaylistPages pages = new PlaylistPages();
        assertFalse(pages.setLoaded("BV1", 1L, null));
        assertFalse(pages.setLoaded("BV1", 1L, new ArrayList<BiliApi.Pg>()));
        assertFalse(pages.setLoaded(null, 1L, Arrays.asList(pg(1, 1L, ""))));

        assertTrue(pages.setLoaded("BV1", 1L, Arrays.asList(pg(1, 1L, "A"))));
        assertFalse(pages.setLoaded("BV1", 1L, Arrays.asList(pg(1, 1L, "B"))));
        assertEquals("BV1", pages.bvid());
        assertEquals(1, pages.size());
    }

    private static BiliApi.Pg pgcEp(int page, long cid, long epId, String title) {
        BiliApi.Pg g = pg(page, cid, title);
        g.epId = epId;
        return g;
    }

    @Test
    public void pgcEpisodesLocateByEpIdAndKeepListAcrossEpisodeSwitch() {
        List<BiliApi.Pg> eps = Arrays.asList(
                pgcEp(1, 101L, 1001L, "相遇"), pgcEp(2, 102L, 1002L, "告白"), pgcEp(3, 103L, 1003L, "毕业"));
        PlaylistPages pages = new PlaylistPages();
        assertTrue(pages.setPgcLoaded(1002L, eps));
        assertTrue(pages.isSeason());
        assertEquals(2, pages.curPage());
        assertTrue(pages.hasNextItem());
        assertEquals("第3集 毕业", pages.nextItemTitle());
        assertTrue(pages.fullTitle("某番剧").contains("第2集 告白"));

        // 切到下一集：同一季列表不重建（返回 false），当前集位置更新
        assertFalse(pages.setPgcLoaded(1003L, eps));
        assertEquals(3, pages.curPage());
        assertFalse(pages.hasNextItem());

        // 切到另一季（首集 epId 不同）重新装载
        List<BiliApi.Pg> nextSeason = Arrays.asList(
                pgcEp(1, 201L, 2001L, "新季第一集"), pgcEp(2, 202L, 2002L, "新季第二集"));
        assertTrue(pages.setPgcLoaded(2002L, nextSeason));
        assertEquals(2, pages.size());
        assertEquals(2, pages.curPage());
    }

    @Test
    public void clearResetsAllState() {
        PlaylistPages pages = new PlaylistPages();
        assertTrue(pages.setLoaded("BV1", 1L, Arrays.asList(pg(1, 1L, "A"), pg(2, 2L, "B"))));
        pages.setCurPage(2);
        pages.clear();
        assertTrue(pages.isEmpty());
        assertEquals("", pages.bvid());
        assertEquals(1, pages.curPage());
        assertFalse(pages.isSeason());
        assertFalse(pages.hasNextItem());
    }

    @Test
    public void lastRowIndexInListPageClampsToPageBounds() {
        // 16 集合集、每页 14 条：第 1 页（index 0）末行是第 14 集（页内下标 13），第 2 页（index 1）末行是第 16 集（页内下标 1）
        assertEquals(13, PlaylistPages.lastRowIndexInListPage(0, 16, 14));
        assertEquals(1, PlaylistPages.lastRowIndexInListPage(1, 16, 14));
        // 每页 8 条（播放列表当前分页大小）：16 集分 2 页，每页末行页内下标 7
        assertEquals(8, PlaylistPages.PAGE_SIZE);
        assertEquals(7, PlaylistPages.lastRowIndexInListPage(0, 16, PlaylistPages.PAGE_SIZE));
        assertEquals(7, PlaylistPages.lastRowIndexInListPage(1, 16, PlaylistPages.PAGE_SIZE));
        assertEquals(0, PlaylistPages.lastRowIndexInListPage(2, 17, PlaylistPages.PAGE_SIZE));
        assertEquals(7, PlaylistPages.lastRowIndexInListPage(-1, 10, PlaylistPages.PAGE_SIZE));
        // 越界页码收敛到有效范围；空列表/非法页大小兜底为 0
        assertEquals(1, PlaylistPages.lastRowIndexInListPage(5, 16, 14));
        assertEquals(13, PlaylistPages.lastRowIndexInListPage(-1, 16, 14));
        assertEquals(13, PlaylistPages.lastRowIndexInListPage(1, 30, 14));
        assertEquals(0, PlaylistPages.lastRowIndexInListPage(0, 0, 14));
        assertEquals(0, PlaylistPages.lastRowIndexInListPage(0, 16, 0));
    }
}