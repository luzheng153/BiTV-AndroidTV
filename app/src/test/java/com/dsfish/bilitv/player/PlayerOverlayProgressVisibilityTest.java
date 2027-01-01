package com.dsfish.bilitv.player;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlayerOverlayProgressVisibilityTest {

    @Test
    public void hiddenDuringNormalPlayback() {
        assertFalse(PlayerOverlayController.shouldShowBottomProgress(
                false, true, false, false, false, false));
    }

    @Test
    public void shownWhenPausedSeekingOrRecentSeek() {
        assertTrue(PlayerOverlayController.shouldShowBottomProgress(
                false, true, false, true, false, false));
        assertTrue(PlayerOverlayController.shouldShowBottomProgress(
                false, true, false, false, true, false));
        assertTrue(PlayerOverlayController.shouldShowBottomProgress(
                false, true, false, false, false, true));
    }

    @Test
    public void shownWhenPlaybackEnded() {
        assertTrue(PlayerOverlayController.shouldShowBottomProgress(
                false, true, true, false, false, false));
    }

    @Test
    public void hiddenWhenLiveOrNotPrepared() {
        assertFalse(PlayerOverlayController.shouldShowBottomProgress(
                true, true, false, true, true, true));
        assertFalse(PlayerOverlayController.shouldShowBottomProgress(
                false, false, false, true, true, true));
    }
}
