package com.dsfish.bilitv.api;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HttpCookiePolicyTest {

    @Test
    public void bilibiliHostsAreAllowedForCookieHeader() {
        assertTrue(Http.isBilibiliHost("bilibili.com"));
        assertTrue(Http.isBilibiliHost("api.bilibili.com"));
        assertTrue(Http.isBilibiliHost("passport.bilibili.com"));
        assertTrue(Http.isBilibiliHost("api.live.bilibili.com"));
        assertTrue(Http.isBilibiliHost("BILIBILI.COM"));
        assertTrue(Http.isBilibiliHost("Api.Bilibili.Com"));
    }

    @Test
    public void foreignOrMalformedHostsAreRejectedForCookieHeader() {
        assertFalse(Http.isBilibiliHost(null));
        assertFalse(Http.isBilibiliHost(""));
        assertFalse(Http.isBilibiliHost("evilbilibili.com"));
        assertFalse(Http.isBilibiliHost("bilibili.com.evil.com"));
        assertFalse(Http.isBilibiliHost("bilibili.cn"));
        assertFalse(Http.isBilibiliHost("api.bilibili.com.cn"));
        assertFalse(Http.isBilibiliHost("https://api.bilibili.com"));
    }

    @Test
    public void logoutInvalidatesResponsesStartedBeforeLogout() {
        long before = Http.currentAuthEpoch();
        assertTrue(Http.isResponseCookieEpochCurrent(before));

        Http.clearLoginSession();

        long after = Http.currentAuthEpoch();
        assertTrue(after > before);
        assertFalse(Http.isResponseCookieEpochCurrent(before));
        assertTrue(Http.isResponseCookieEpochCurrent(after));
    }
}
