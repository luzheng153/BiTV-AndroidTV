package com.dsfish.bilitv.api;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;

public class PlayUrlSupportTest {

    @Test
    public void pickPairFastReturnsSoleCandidatesWithoutProbe() {
        PlayUrlSupport.PickedUrls picked = PlayUrlSupport.pickPairFast(
                Collections.singletonList("https://v.example/1.m4s"),
                Collections.singletonList("https://a.example/2.m4s"));
        assertEquals("https://v.example/1.m4s", picked.video);
        assertEquals("https://a.example/2.m4s", picked.audio);
    }

    @Test
    public void pickPairFastHandlesEmptySides() {
        PlayUrlSupport.PickedUrls noAudio = PlayUrlSupport.pickPairFast(
                Collections.singletonList("v"), Collections.<String>emptyList());
        assertEquals("v", noAudio.video);
        assertEquals("", noAudio.audio);

        PlayUrlSupport.PickedUrls noVideo = PlayUrlSupport.pickPairFast(
                null, Collections.singletonList("a"));
        assertEquals("", noVideo.video);
        assertEquals("a", noVideo.audio);
    }
}
