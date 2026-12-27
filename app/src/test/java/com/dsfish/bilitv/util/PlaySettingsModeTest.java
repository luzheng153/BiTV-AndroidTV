package com.dsfish.bilitv.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaySettingsModeTest {

    @Before
    public void setUp() throws Exception {
        TestPrefs.install();
    }

    @After
    public void tearDown() throws Exception {
        TestPrefs.clear();
    }

    @Test
    public void playModeDefaultsSequenceAndPersistsValidValues() {
        assertEquals(PlaySettings.MODE_SEQUENCE, PlaySettings.playMode());
        assertFalse(PlaySettings.autoRelated());

        PlaySettings.setPlayMode(PlaySettings.MODE_REPEAT_ONE);
        assertEquals(PlaySettings.MODE_REPEAT_ONE, PlaySettings.playMode());
        assertEquals("单集循环", PlaySettings.playModeSummary());

        PlaySettings.setPlayMode(PlaySettings.MODE_REPEAT_LIST);
        assertEquals(PlaySettings.MODE_REPEAT_LIST, PlaySettings.playMode());
        assertEquals("列表循环", PlaySettings.playModeSummary());

        PlaySettings.setPlayMode(999);
        assertEquals(PlaySettings.MODE_SEQUENCE, PlaySettings.playMode());
        assertEquals("顺序连播", PlaySettings.playModeSummary());
    }

    @Test
    public void autoRelatedTogglePersists() {
        PlaySettings.setAutoRelated(true);
        assertTrue(PlaySettings.autoRelated());
        PlaySettings.setAutoRelated(false);
        assertFalse(PlaySettings.autoRelated());
    }
}
