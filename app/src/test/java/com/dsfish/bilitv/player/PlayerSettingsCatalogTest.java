package com.dsfish.bilitv.player;

import com.dsfish.bilitv.ui.UiTexts;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class PlayerSettingsCatalogTest {

    @Test
    public void videoCategoriesKeepOriginalOrder() {
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8},
                PlayerSettingsCatalog.categories(false));
    }

    @Test
    public void liveCategoriesKeepFiveItemsInOriginalOrder() {
        assertArrayEquals(new int[]{0, 1, 6, 7, 8},
                PlayerSettingsCatalog.categories(true));
    }

    @Test
    public void labelsAndPanelTitlesMatchLegacyTitles() {
        String[] labels = {"清晰度与解码", "画面比例", "播放速度", "循环模式",
                "字幕轨道", "字幕样式", "弹幕显示", "弹幕样式", "睡眠定时"};
        for (int id = 0; id <= 8; id++) {
            assertEquals(labels[id], PlayerSettingsCatalog.categoryLabel(id));
            assertEquals("播放设置 · " + labels[id], PlayerSettingsCatalog.panelTitle(id));
        }
    }

    @Test
    public void indexOfCategoryFindsOrFallsBackToZero() {
        int[] live = PlayerSettingsCatalog.categories(true);
        assertEquals(2, PlayerSettingsCatalog.indexOfCategory(live,
                PlayerSettingsCatalog.CAT_DM_DISPLAY));
        assertEquals(0, PlayerSettingsCatalog.indexOfCategory(live,
                PlayerSettingsCatalog.CAT_SPEED));
        assertEquals(0, PlayerSettingsCatalog.indexOfCategory(live, 99));
    }

    @Test
    public void unchangedHintsBuiltFromCatalogLabels() {
        int[] unchangedIds = {0, 1, 2, 3, 4, 5, 8};
        String[] expected = {"清晰度与解码未改变", "画面比例未改变", "播放速度未改变",
                "循环模式未改变", "字幕轨道未改变", "字幕样式未改变", "睡眠定时未改变"};
        for (int i = 0; i < unchangedIds.length; i++) {
            assertEquals(expected[i], UiTexts.unchangedHint(
                    PlayerSettingsCatalog.categoryLabel(unchangedIds[i])));
        }
    }
}
