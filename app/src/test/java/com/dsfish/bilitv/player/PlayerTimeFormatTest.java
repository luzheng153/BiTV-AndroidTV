package com.dsfish.bilitv.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PlayerTimeFormatTest {

    @Test
    public void uploadDateFormatsValidTimestampAndHidesInvalid() {
        assertEquals("", PlayerTimeFormat.fmtUploadDate(0));
        assertEquals("", PlayerTimeFormat.fmtUploadDate(-1));
        // 2025-01-01 00:00:00 UTC = 1735689600
        String s = PlayerTimeFormat.fmtUploadDate(1735689600L);
        assertTrue(s.matches("\\d{4}-\\d{2}-\\d{2}"));
    }
}