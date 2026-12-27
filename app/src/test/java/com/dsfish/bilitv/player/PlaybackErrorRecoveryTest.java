package com.dsfish.bilitv.player;

import androidx.appcompat.app.AppCompatActivity;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaybackErrorRecoveryTest {

    private static final class FakeHost implements PlaybackErrorRecovery.Host {
        boolean foreground = true;
        long positionMs = 12_345L;
        int qnIndex = 0;
        int lowerCalls = 0;
        int loadCalls = 0;
        int stopCalls = 0;
        String lastV = "";
        String lastA = "";
        long lastSeek = -1;
        int seekSaveCalls = 0;
        final List<String> callOrder = new ArrayList<>();
        final List<String> huds = new ArrayList<>();

        @Override
        public boolean isForeground() {
            return foreground;
        }

        @Override
        public long getCurrentPositionMs() {
            return positionMs;
        }

        @Override
        public AppCompatActivity activity() {
            return null;
        }

        @Override
        public int currentCodec() {
            return 7;
        }

        @Override
        public void setCodecPref(int codec) {
        }

        @Override
        public boolean noDolby() {
            return false;
        }

        @Override
        public void setNoDolby(boolean noDolby) {
        }

        @Override
        public String currentAudioCodec() {
            return "AAC";
        }

        @Override
        public void setReloadCodecOverride(int codec) {
        }

        @Override
        public boolean lowerOneQn() {
            lowerCalls++;
            qnIndex++;
            return qnIndex < 3;
        }

        @Override
        public int qnIndex() {
            return qnIndex;
        }

        @Override
        public void showHud(String text) {
            huds.add(text);
        }

        @Override
        public void stopForReload() {
            stopCalls++;
            callOrder.add("stop");
        }

        @Override
        public void load(boolean resetVodRetry) {
            loadCalls++;
            callOrder.add("load");
        }

        @Override
        public void replayVodCandidate(String url, String vUrl, String aUrl, PlaybackSource r) {
            lastV = vUrl;
            lastA = aUrl;
        }

        @Override
        public void savePendingSeek(long positionMs) {
            lastSeek = positionMs;
            seekSaveCalls++;
            callOrder.add("save:" + positionMs);
        }
    }

    private static PlaybackErrorRecovery recoveryWithLastRes(FakeHost host) {
        PlaybackErrorRecovery r = new PlaybackErrorRecovery(host);
        PlaybackSource s = new PlaybackSource();
        s.vUrls.addAll(Arrays.asList("v0", "v1", "v2"));
        s.aUrls.addAll(Arrays.asList("a0", "a1", "a2"));
        r.onSourceLoaded(s);
        return r;
    }

    @Test
    public void retryVodRotatesCandidatesAndSavesPosition() {
        FakeHost host = new FakeHost();
        PlaybackErrorRecovery r = recoveryWithLastRes(host);

        assertTrue(r.retryVod("播放中断"));
        assertEquals("v1", host.lastV);
        assertEquals("a1", host.lastA);
        assertEquals(12_345L, host.lastSeek);

        assertTrue(r.retryVod("播放中断"));
        assertEquals("v2", host.lastV);
        assertTrue(r.retryVod("播放中断"));
        assertEquals("v0", host.lastV);   // 候选循环回绕
        assertEquals(0, host.loadCalls);  // 多候选直接切流重放，不重新请求接口
        assertEquals(3, host.stopCalls);
    }

    @Test
    public void exhaustedRetriesLowerQualityOnceBeforeGivingUp() {
        FakeHost host = new FakeHost();
        PlaybackErrorRecovery r = recoveryWithLastRes(host);

        for (int i = 0; i < 4; i++) assertTrue(r.retryVod("缓冲超时"));
        int savesBeforeStallLower = host.seekSaveCalls;
        // 第 5 次不再死磕 CDN，自动降一档清晰度并重新取流
        assertTrue(r.retryVod("缓冲超时"));
        assertEquals(1, host.lowerCalls);
        assertEquals(1, host.loadCalls);
        assertEquals("耗尽重试自动降档重载也必须保存当前进度", savesBeforeStallLower + 1, host.seekSaveCalls);
        assertEquals(12_345L, host.lastSeek);
        assertTrue(host.huds.get(host.huds.size() - 1).contains("降一档清晰度"));

        // 降档后又给了 4 次重试机会；再次耗尽且不能重复降档时返回 false 交回界面提示
        for (int i = 0; i < 4; i++) assertTrue(r.retryVod("缓冲超时"));
        assertFalse(r.retryVod("缓冲超时"));
        assertEquals(1, host.lowerCalls);
        assertEquals(1, host.loadCalls);

        // 用户主动换档后计数与自动降档标记都复位
        r.resetRetryCounts();
        assertTrue(r.retryVod("播放中断"));
        assertEquals("v1", host.lastV);
    }

    @Test
    public void retryRequiresForegroundAndPlayerPosition() {
        FakeHost host = new FakeHost();
        PlaybackErrorRecovery r = recoveryWithLastRes(host);
        host.foreground = false;
        assertFalse(r.retryVod("播放中断"));
        host.foreground = true;
        host.positionMs = -1;
        assertFalse(r.retryVod("播放中断"));
    }

    @Test
    public void reloadAtCurrentPositionSavesBeforeStopAndLoad() {
        FakeHost host = new FakeHost();
        host.positionMs = 456_789L;
        PlaybackErrorRecovery r = new PlaybackErrorRecovery(host);

        r.reloadAtCurrentPosition();
        assertEquals(Arrays.asList("save:456789", "stop", "load"), host.callOrder);
        assertEquals(1, host.loadCalls);

        // 刚开始起播不到 2 秒时不记回跳点，但仍先停旧流再重载
        host.positionMs = 1_200L;
        host.callOrder.clear();
        r.reloadAtCurrentPosition();
        assertEquals(Arrays.asList("stop", "load"), host.callOrder);
    }
}
