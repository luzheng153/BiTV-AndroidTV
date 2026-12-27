package com.dsfish.bilitv.player;

import com.dsfish.bilitv.util.PlaySettings;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 覆盖同步分支：非播完状态不动作、SHOW_PANEL 直接弹列表、关闭面板/切集后倒计时停止并失效。 */
public class PlaylistAutoNextControllerTest {

    private static final class FakeHost implements PlaylistAutoNextController.Host {
        boolean ended = true;
        boolean alive = true;
        boolean panelVisible = false;
        boolean videoMode = true;
        boolean canRelated = false;
        boolean hasNext = false;
        int listSize = 1;
        int shownCount = 0;
        int replayCount = 0;
        String lastTitle = "";

        @Override public boolean isAlive() { return alive; }
        @Override public boolean isVideoMode() { return videoMode; }
        @Override public boolean hasNextItem() { return hasNext; }
        @Override public int listSize() { return listSize; }
        @Override public String nextItemTitle() { return "下一集"; }
        @Override public void playNextInList() {}
        @Override public void playFirstInList() {}
        @Override public void replayCurrent() { replayCount++; }
        @Override public boolean canPlayRelated() { return canRelated; }
        @Override public void playVideo(String bvid, String title) {}
        @Override public boolean isPlaybackEnded() { return ended; }
        @Override public void fetchFirstRelated(PlaylistAutoNextController.RelatedTargetCallback cb) {}
        @Override public void showPlaylist() { shownCount++; panelVisible = true; }
        @Override public void showAutoNextTitle(String title) { lastTitle = title; }
        @Override public boolean isPanelVisible() { return panelVisible; }
    }

    @Before
    public void setUp() throws Exception {
        TestPrefsInstaller.install();
    }

    @After
    public void tearDown() throws Exception {
        TestPrefsInstaller.clear();
    }

    @Test
    public void ignoresStaleCallbackWhenAlreadySwitchedToNewStream() {
        FakeHost host = new FakeHost();
        host.ended = false; // 例如已手动切到下一集，旧流迟到的 STATE_ENDED 回调
        PlaySettings.setPlayMode(PlaySettings.MODE_REPEAT_ONE);
        PlaylistAutoNextController c = new PlaylistAutoNextController(host);
        c.onPlaybackEnded();
        assertEquals(0, host.shownCount);
        assertFalse(c.isCounting());
        c.destroy();
    }

    @Test
    public void sequenceEndShowsPanelWithoutCountdown() {
        FakeHost host = new FakeHost();
        PlaySettings.setPlayMode(PlaySettings.MODE_SEQUENCE);
        PlaySettings.setAutoNextSec(PlaySettings.AUTO_NEXT_OFF);
        PlaylistAutoNextController c = new PlaylistAutoNextController(host);
        c.onPlaybackEnded();
        assertEquals(1, host.shownCount);
        assertFalse(c.isCounting());
        c.destroy();
    }

    @Test
    public void countdownTitleAndStopReset() {
        FakeHost nextHost = new FakeHost();
        nextHost.listSize = 3;
        nextHost.hasNext = true;
        PlaySettings.setPlayMode(PlaySettings.MODE_REPEAT_LIST);
        PlaySettings.setAutoNextSec(5);
        PlaylistAutoNextController c = new PlaylistAutoNextController(nextHost);
        c.onPlaybackEnded();
        assertTrue(c.isCounting());
        assertEquals(1, nextHost.shownCount);
        assertTrue(nextHost.lastTitle.contains("下一集"));
        assertTrue(nextHost.lastTitle.contains("5 秒"));
        c.stop();
        assertFalse(c.isCounting());
        c.destroy();
    }

    /** 复用 util.TestPrefs（包私有，反射调用 install/clear）。 */
    private static final class TestPrefsInstaller {
        static void install() throws Exception {
            Class<?> cls = Class.forName("com.dsfish.bilitv.util.TestPrefs");
            java.lang.reflect.Method m = cls.getDeclaredMethod("install");
            m.setAccessible(true);
            m.invoke(null);
        }
        static void clear() throws Exception {
            Class<?> cls = Class.forName("com.dsfish.bilitv.util.TestPrefs");
            java.lang.reflect.Method m = cls.getDeclaredMethod("clear");
            m.setAccessible(true);
            m.invoke(null);
        }
    }
}
