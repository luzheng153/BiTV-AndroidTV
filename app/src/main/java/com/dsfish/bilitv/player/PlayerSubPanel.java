package com.dsfish.bilitv.player;

import com.dsfish.bilitv.ui.OptionPanel;

/** 一个播放设置分类的子面板：标题、内容、点确定后的保存逻辑。 */
final class PlayerSubPanel {
    final String title;
    final OptionPanel panel;
    final Runnable onOk;

    PlayerSubPanel(String title, OptionPanel panel, Runnable onOk) {
        this.title = title;
        this.panel = panel;
        this.onOk = onOk;
    }
}
