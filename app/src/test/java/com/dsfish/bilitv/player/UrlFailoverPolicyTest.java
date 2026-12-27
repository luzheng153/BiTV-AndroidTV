package com.dsfish.bilitv.player;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

public class UrlFailoverPolicyTest {

    @Test
    public void initialOpenStartsAtRequestedUriNotAlwaysIndexZero() {
        List<String> urls = Arrays.asList("u0", "u1", "u2");
        UrlFailoverPolicy p = new UrlFailoverPolicy(urls, new AtomicInteger(0));
        // 换源重试指定候选 #1 时，必须从 #1 开始，不能被覆盖回 #0
        assertEquals(Arrays.asList(1, 2, 0), p.candidatesForOpen("u1"));
        assertEquals(Arrays.asList(0, 1, 2), p.candidatesForOpen("u0"));
    }

    @Test
    public void failedCandidateAdvancesNextStartAndWraps() {
        UrlFailoverPolicy p = new UrlFailoverPolicy(Arrays.asList("u0", "u1", "u2"), new AtomicInteger(0));
        p.candidatesForOpen("u1");
        p.markFailed(1);
        // #1 失败后下轮先试 #2，再绕回 #0、#1
        assertEquals(Arrays.asList(2, 0, 1), p.candidatesForOpen("u1"));
        p.markFailed(2);
        assertEquals(Arrays.asList(0, 1, 2), p.candidatesForOpen("u1"));
    }

    @Test
    public void successClearsNextStartAndSharesPreferredAcrossStreams() {
        AtomicInteger shared = new AtomicInteger(0);
        UrlFailoverPolicy audioStream = new UrlFailoverPolicy(Arrays.asList("a0", "a1", "a2"), shared);
        audioStream.candidatesForOpen("unknown-audio");
        audioStream.markOpened(2);
        assertEquals(Integer.valueOf(2), Integer.valueOf(shared.get()));

        // 另一个新开的 DataSource（如换流重开）在 requestedUrl 不在列表时沿用共享 preferred
        UrlFailoverPolicy videoStream = new UrlFailoverPolicy(Arrays.asList("v0", "v1", "v2"), shared);
        assertEquals(Arrays.asList(2, 0, 1), videoStream.candidatesForOpen("not-in-list"));
    }

    @Test
    public void nullOrDuplicateCandidatesAreCleanedSafely() {
        UrlFailoverPolicy p = new UrlFailoverPolicy(
                Arrays.asList(null, "u0", "u1", "u0", ""), new AtomicInteger(0));
        assertEquals(2, p.size());
        assertEquals("u1", p.urlAt(1));
        assertEquals(Arrays.asList(1, 0), p.candidatesForOpen("u1"));
    }

    @Test
    public void emptyCandidateListNeverThrows() {
        UrlFailoverPolicy p = new UrlFailoverPolicy(null, null);
        assertEquals(0, p.size());
        assertEquals(0, p.candidatesForOpen(null).size());
        p.markFailed(0);   // 不应抛异常
    }
}
