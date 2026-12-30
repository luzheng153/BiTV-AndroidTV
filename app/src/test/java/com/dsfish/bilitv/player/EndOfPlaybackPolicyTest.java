package com.dsfish.bilitv.player;

import com.dsfish.bilitv.util.PlaySettings;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EndOfPlaybackPolicyTest {

    private static EndOfPlaybackPolicy.Action actionOf(int mode, int listSize, boolean hasNext,
                                                       int autoSec, boolean canRelated, boolean autoRelated) {
        return EndOfPlaybackPolicy.decide(mode, listSize, hasNext, autoSec, canRelated, autoRelated).action;
    }

    @Test
    public void repeatOneAlwaysReplaysImmediately() {
        EndOfPlaybackPolicy.Decision d = EndOfPlaybackPolicy.decide(
                PlaySettings.MODE_REPEAT_ONE, 5, true, -1, true, false);
        assertEquals(EndOfPlaybackPolicy.Action.REPLAY_CURRENT, d.action);
        assertEquals(0, d.delaySec);
    }

    @Test
    public void sequenceRespectsAutoNextDelayAndOff() {
        assertEquals(EndOfPlaybackPolicy.Action.PLAY_NEXT,
                actionOf(PlaySettings.MODE_SEQUENCE, 3, true, 0, false, false));
        EndOfPlaybackPolicy.Decision d5 = EndOfPlaybackPolicy.decide(
                PlaySettings.MODE_SEQUENCE, 3, true, 5, false, false);
        assertEquals(EndOfPlaybackPolicy.Action.PLAY_NEXT, d5.action);
        assertEquals(5, d5.delaySec);
        assertEquals(EndOfPlaybackPolicy.Action.STOP_AT_END,
                actionOf(PlaySettings.MODE_SEQUENCE, 3, true, -1, true, true));
    }

    @Test
    public void repeatListContinuesEvenWhenAutoNextDisabled() {
        EndOfPlaybackPolicy.Decision d = EndOfPlaybackPolicy.decide(
                PlaySettings.MODE_REPEAT_LIST, 3, true, -1, false, false);
        assertEquals(EndOfPlaybackPolicy.Action.PLAY_NEXT, d.action);
        assertEquals(0, d.delaySec);
    }

    @Test
    public void repeatListWrapsToFirstOrReplaysSingleItem() {
        EndOfPlaybackPolicy.Decision wrap = EndOfPlaybackPolicy.decide(
                PlaySettings.MODE_REPEAT_LIST, 8, false, 2, true, true);
        assertEquals(EndOfPlaybackPolicy.Action.WRAP_FIRST, wrap.action);
        assertEquals(2, wrap.delaySec);

        EndOfPlaybackPolicy.Decision single = EndOfPlaybackPolicy.decide(
                PlaySettings.MODE_REPEAT_LIST, 1, false, -1, false, false);
        assertEquals(EndOfPlaybackPolicy.Action.REPLAY_CURRENT, single.action);
        assertEquals(0, single.delaySec);
    }

    @Test
    public void relatedAutoplayOnlyWhenAllowedAndLastItem() {
        EndOfPlaybackPolicy.Decision rel = EndOfPlaybackPolicy.decide(
                PlaySettings.MODE_SEQUENCE, 1, false, 5, true, true);
        assertEquals(EndOfPlaybackPolicy.Action.PLAY_RELATED, rel.action);
        assertEquals(5, rel.delaySec);

        // 番剧或不允许接相关时（canRelated=false）绝不跳相关推荐，也不弹面板，直接停在片尾
        assertEquals(EndOfPlaybackPolicy.Action.STOP_AT_END,
                actionOf(PlaySettings.MODE_SEQUENCE, 1, false, 5, false, true));
        assertEquals(EndOfPlaybackPolicy.Action.STOP_AT_END,
                actionOf(PlaySettings.MODE_SEQUENCE, 1, false, 0, true, false));
    }

    @Test
    public void negativeDelayNormalizedToZero() {
        EndOfPlaybackPolicy.Decision d = EndOfPlaybackPolicy.decide(
                PlaySettings.MODE_SEQUENCE, 1, false, -1, true, true);
        assertEquals(EndOfPlaybackPolicy.Action.PLAY_RELATED, d.action);
        assertEquals(0, d.delaySec);
    }
}
