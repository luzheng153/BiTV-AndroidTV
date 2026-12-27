package com.dsfish.bilitv.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SubtitleSettingsTest {

    @Before
    public void setUp() throws Exception {
        TestPrefs.install();
    }

    @After
    public void tearDown() throws Exception {
        TestPrefs.clear();
    }

    @Test
    public void defaultsAre24spAnd64dp() {
        assertEquals(24, SubtitleSettings.sizeSp());
        assertEquals(64, SubtitleSettings.bottomMarginDp());
        assertEquals(1, SubtitleSettings.sizeIndex());
        assertEquals(0, SubtitleSettings.bottomIndex());
    }

    @Test
    public void savePersistsAcrossReads() {
        SubtitleSettings.save(2, 2);
        assertEquals(28, SubtitleSettings.sizeSp());
        assertEquals(180, SubtitleSettings.bottomMarginDp());
        assertEquals(2, SubtitleSettings.sizeIndex());
        assertEquals(2, SubtitleSettings.bottomIndex());

        SubtitleSettings.save(3, 1);
        assertEquals(34, SubtitleSettings.sizeSp());
        assertEquals(120, SubtitleSettings.bottomMarginDp());
    }

    @Test
    public void outOfRangeIndicesClampAndInvalidPersistedSizeFallsBack() {
        SubtitleSettings.save(99, -5);
        assertEquals(34, SubtitleSettings.sizeSp());
        assertEquals(64, SubtitleSettings.bottomMarginDp());

        Sp.putLong("sub_size_sp", 9999);
        assertEquals(24, SubtitleSettings.sizeSp());
        assertEquals(1, SubtitleSettings.sizeIndex());
    }
}
