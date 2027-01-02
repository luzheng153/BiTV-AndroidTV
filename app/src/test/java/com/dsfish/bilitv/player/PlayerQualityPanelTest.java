package com.dsfish.bilitv.player;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class PlayerQualityPanelTest {

    /** 记录 Host 副作用调用序列的假实现，用于验证应用顺序与参数完全保持原行为。 */
    private static final class FakeHost implements PlayerSettingsController.Host {
        boolean live;
        int codecPref = 7;
        List<Integer> videoQns = new ArrayList<>();
        int qnIndex = 0;
        boolean sessionAudioOverride = false;
        boolean hasPlayer = true;
        boolean prepared = true;
        long currentPositionMs = 0;
        final List<String> calls = new ArrayList<>();

        @Override
        public boolean isLive() {
            return live;
        }

        @Override
        public int getCodecPref() {
            return codecPref;
        }

        @Override
        public void setCodecPref(int codec) {
            calls.add("setCodecPref:" + codec);
            codecPref = codec;
        }

        @Override
        public List<Integer> getVideoQns() {
            return videoQns;
        }

        @Override
        public int getQnIndex() {
            return qnIndex;
        }

        @Override
        public void setQnIndex(int index) {
            calls.add("setQnIndex:" + index);
            qnIndex = index;
        }

        @Override
        public boolean hasSessionAudioOverride() {
            return sessionAudioOverride;
        }

        @Override
        public void clearSessionAudioOverride() {
            calls.add("clearSessionAudioOverride");
            sessionAudioOverride = false;
        }

        @Override
        public void applyAspect() {
        }

        @Override
        public void applyDanmakuSettings() {
        }

        @Override
        public void refreshDanmakuBlockFilter() {
        }

        @Override
        public void applyPlaybackSpeed(int index) {
        }

        @Override
        public void applySubtitleAppearance() {
        }

        @Override
        public int getPlayMode() {
            return 0;
        }

        @Override
        public void setPlayMode(int mode) {
        }

        @Override
        public int getSleepTimerIndex() {
            return 0;
        }

        @Override
        public void applySleepTimerMinutes(int minutes) {
        }

        @Override
        public List<String> getSubtitleLabels() {
            return null;
        }

        @Override
        public int getSubtitleSelection() {
            return 0;
        }

        @Override
        public void setSubtitleSelection(int index) {
        }

        @Override
        public void showHud(String text) {
            calls.add("showHud:" + text);
        }

        @Override
        public boolean hasPlayer() {
            return hasPlayer;
        }

        @Override
        public boolean isPrepared() {
            return prepared;
        }

        @Override
        public long getCurrentPositionMs() {
            return currentPositionMs;
        }

        @Override
        public void setPendingSeekMs(long ms) {
            calls.add("setPendingSeekMs:" + ms);
        }

        @Override
        public void clearLiveReloadState() {
            calls.add("clearLiveReloadState");
        }

        @Override
        public void stopForReload() {
            calls.add("stopForReload");
        }

        @Override
        public void load() {
            calls.add("load");
        }
    }

    private static List<Integer> ints(int... values) {
        List<Integer> out = new ArrayList<>();
        for (int v : values) out.add(v);
        return out;
    }

    @Test
    public void unchangedSelectionOnlyShowsHintWithoutReload() {
        FakeHost host = new FakeHost();
        host.codecPref = 7;
        host.videoQns = ints(116, 80, 64);
        host.qnIndex = 1;

        PlayerQualityPanel.apply(host, false, host.videoQns, 1, 1);

        assertEquals(Arrays.asList("showHud:清晰度与解码未改变"), host.calls);
    }

    @Test
    public void codecChangeClearsAudioOverrideSeeksAndReloadsInExactOrder() {
        FakeHost host = new FakeHost();
        host.codecPref = 7;
        host.videoQns = ints(116, 80, 64);
        host.qnIndex = 1;
        host.sessionAudioOverride = true;
        host.prepared = true;
        host.currentPositionMs = 65_000;

        // 选第 0 项 HEVC(12)，清晰度仍选第 1 项 qn=80
        PlayerQualityPanel.apply(host, false, host.videoQns, 1, 0);

        assertEquals(Arrays.asList(
                "setCodecPref:12",
                "clearSessionAudioOverride",
                "clearLiveReloadState",
                "showHud:已应用：1080P · HEVC",
                "setPendingSeekMs:65000",
                "stopForReload",
                "load"), host.calls);
    }

    @Test
    public void liveQnChangeStopsOldDecoderWithoutSeeking() {
        FakeHost host = new FakeHost();
        host.live = true;
        host.codecPref = 12;
        host.qnIndex = 0;
        host.prepared = true;
        host.currentPositionMs = 99_999;
        List<Integer> qns = ints(10000, 400, 250, 150, 80);

        PlayerQualityPanel.apply(host, true, qns, 2, 0);

        assertEquals(Arrays.asList(
                "setQnIndex:2",
                "clearLiveReloadState",
                "showHud:已应用：超清 · HEVC",
                "stopForReload",
                "load"), host.calls);
        assertFalse(host.calls.toString().contains("setPendingSeekMs"));
    }

    @Test
    public void reloadWithoutPlayerStillCallsLoadOnly() {
        FakeHost host = new FakeHost();
        host.hasPlayer = false;
        host.codecPref = 7;
        host.videoQns = ints(116, 80);
        host.qnIndex = 0;

        PlayerQualityPanel.apply(host, false, host.videoQns, 1, 1);

        assertEquals(Arrays.asList(
                "setQnIndex:1",
                "clearLiveReloadState",
                "showHud:已应用：1080P · AVC",
                "load"), host.calls);
    }

    @Test
    public void pureHelpersBoundaries() {
        assertEquals(12, PlayerQualityPanel.codecValueAt(0));
        assertEquals(7, PlayerQualityPanel.codecValueAt(1));
        assertEquals(1, PlayerQualityPanel.resolveQnIndex(false, ints(116, 80), 80));
        assertEquals(0, PlayerQualityPanel.resolveQnIndex(false, ints(116, 80), 999));
        assertEquals(4, PlayerQualityPanel.resolveQnIndex(true, null, 80));
        // 未匹配直播档位时回退下标 0
        assertEquals(0, PlayerQualityPanel.resolveQnIndex(true, null, 999));

        assertEquals(0, PlayerQualityPanel.pendingSeekMs(false, true, 2_000));
        assertEquals(2_001, PlayerQualityPanel.pendingSeekMs(false, true, 2_001));
        assertEquals(0, PlayerQualityPanel.pendingSeekMs(true, true, 9_999));
        assertEquals(0, PlayerQualityPanel.pendingSeekMs(false, false, 9_999));
    }
}
