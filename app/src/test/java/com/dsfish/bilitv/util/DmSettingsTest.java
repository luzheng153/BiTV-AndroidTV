package com.dsfish.bilitv.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DmSettingsTest {

    @Before
    public void setUp() throws Exception {
        TestPrefs.install();
    }

    @After
    public void tearDown() throws Exception {
        TestPrefs.clear();
    }

    @Test
    public void defaultAlphaIs40And20OptionExists() {
        assertEquals(40, DmSettings.DEF_ALPHA);
        assertEquals(40, DmSettings.alpha());
        assertEquals(3, DmSettings.alphaIndex());
        assertEquals(DmSettings.ALPHAS.length, DmSettings.ALPHA_NAMES.length);
        assertEquals(20, DmSettings.ALPHAS[DmSettings.ALPHAS.length - 1]);
        assertEquals("20%", DmSettings.ALPHA_NAMES[DmSettings.ALPHA_NAMES.length - 1]);
        assertTrue(DmSettings.ALPHA_NAMES[DmSettings.alphaIndex()].startsWith("40%"));
    }

    @Test
    public void saveCanPick20PercentAndManual80Sticks() {
        DmSettings.save(0, 0, 4, 2);
        assertEquals(20, DmSettings.alpha());
        assertEquals(4, DmSettings.alphaIndex());
        assertTrue(DmSettings.summary().contains("透明度 20%"));

        // 新版本里手动选回旧默认 80% 后不会被迁移覆盖
        DmSettings.save(0, 0, 1, 2);
        assertEquals(80, DmSettings.alpha());
        assertEquals(80, DmSettings.alpha());
        assertEquals(1, DmSettings.alphaIndex());
    }

    @Test
    public void oldDefault80MigratesTo40Once() {
        Sp.putLong("dm_alpha", 80);
        assertEquals(40, DmSettings.alpha());
        assertTrue(Sp.getBool("dm_alpha_default_40", false));

        DmSettings.save(0, 0, 1, 2);
        assertEquals(80, DmSettings.alpha());
    }

    @Test
    public void sizeOptionsMatchLadderAndKeepDefault18() {
        assertEquals(5, DmSettings.SIZES.length);
        assertEquals(DmSettings.SIZES.length, DmSettings.SIZE_NAMES.length);
        assertEquals(14, DmSettings.SIZES[0]);
        assertEquals(18, DmSettings.SIZES[1]);
        assertEquals(22, DmSettings.SIZES[2]);
        assertEquals(26, DmSettings.SIZES[3]);
        assertEquals(30, DmSettings.SIZES[4]);
        assertEquals("超小（14）", DmSettings.SIZE_NAMES[0]);
        assertEquals("小（18，默认）", DmSettings.SIZE_NAMES[1]);
        assertEquals("标准（22）", DmSettings.SIZE_NAMES[2]);
        assertEquals("大（26）", DmSettings.SIZE_NAMES[3]);
        assertEquals("特大（30）", DmSettings.SIZE_NAMES[4]);
        assertEquals(18, DmSettings.sizeSp());
        assertEquals(1, DmSettings.sizeIndex());
        DmSettings.save(0, 0, 3, 2);
        assertEquals(14, DmSettings.sizeSp());
        assertEquals(0, DmSettings.sizeIndex());
    }

    @Test
    public void legacyNonLadderSizesNormalizeToNearestOption() {
        Sp.putBool("dm_size_default_18", true);
        Sp.putLong("dm_size", 16);
        assertEquals(14, DmSettings.sizeSp());
        assertEquals(0, DmSettings.sizeIndex());

        Sp.putLong("dm_size", 24);
        assertEquals(22, DmSettings.sizeSp());
        assertEquals(2, DmSettings.sizeIndex());

        Sp.putLong("dm_size", 36);
        assertEquals(30, DmSettings.sizeSp());
        assertEquals(4, DmSettings.sizeIndex());

        Sp.putLong("dm_size", 30);
        assertEquals(30, DmSettings.sizeSp());
    }

    @Test
    public void oldNonDefaultAlphaIsPreserved() {
        Sp.putLong("dm_alpha", 60);
        assertEquals(60, DmSettings.alpha());
        assertEquals(2, DmSettings.alphaIndex());
    }
}