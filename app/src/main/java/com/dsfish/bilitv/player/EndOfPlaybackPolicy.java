package com.dsfish.bilitv.player;

import com.dsfish.bilitv.util.PlaySettings;

/**
 * 非直播播完（STATE_ENDED）后的去向决策：纯 Java、不依赖 Android，便于单元测试覆盖全部组合。
 *
 * 语义约定：
 * - 单集循环：任何情况下立即原地重播当前集（delaySec = 0）。
 * - 有下一集：自动连播开启（autoSec >= 0）时按延迟切下一集；自动连播关闭但模式为「列表循环」时仍立即接续；
 *   自动连播关闭且顺序播放时停在片尾（不弹播放列表）。
 * - 最后一集：列表循环优先回第 1 集（列表只有 1 集时退化为原地重播）；否则若开启相关推荐连播则接相关推荐；
 *   其余情况停在片尾，绝不自动弹出播放列表面板。
 */
final class EndOfPlaybackPolicy {

    enum Action {REPLAY_CURRENT, PLAY_NEXT, WRAP_FIRST, PLAY_RELATED, STOP_AT_END}

    static final class Decision {
        final Action action;
        /** >= 0：0 表示立即执行，>0 表示面板倒计时秒数 */
        final int delaySec;

        Decision(Action action, int delaySec) {
            this.action = action;
            this.delaySec = Math.max(0, delaySec);
        }
    }

    private EndOfPlaybackPolicy() {
    }

    static Decision decide(int mode, int listSize, boolean hasNext,
                           int autoSec, boolean canRelated, boolean autoRelated) {
        int delay = Math.max(0, autoSec);
        if (mode == PlaySettings.MODE_REPEAT_ONE) {
            return new Decision(Action.REPLAY_CURRENT, 0);
        }
        if (hasNext) {
            if (autoSec >= 0 || mode == PlaySettings.MODE_REPEAT_LIST) {
                return new Decision(Action.PLAY_NEXT, delay);
            }
            return new Decision(Action.STOP_AT_END, 0);
        }
        if (mode == PlaySettings.MODE_REPEAT_LIST) {
            if (listSize > 1) {
                return new Decision(Action.WRAP_FIRST, delay);
            }
            return new Decision(Action.REPLAY_CURRENT, 0);
        }
        if (canRelated && autoRelated) {
            return new Decision(Action.PLAY_RELATED, delay);
        }
        return new Decision(Action.STOP_AT_END, 0);
    }
}
