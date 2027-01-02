package com.dsfish.bilitv.player;

import android.content.Context;

import com.dsfish.bilitv.ui.OptionPanel;
import com.dsfish.bilitv.ui.UiTexts;
import com.dsfish.bilitv.util.AspectSettings;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.PlaybackSpeed;
import com.dsfish.bilitv.util.SubtitleSettings;

import java.util.ArrayList;
import java.util.List;

/** 点播 / 画面相关子面板：画面比例、播放速度、循环模式、字幕轨道、字幕样式。 */
final class PlayerPlaybackSettingsPanels {

    private PlayerPlaybackSettingsPanels() {
    }

    static PlayerSubPanel aspect(Context context, final PlayerSettingsController.Host host) {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gAspect = panel.addGroup("画面比例",
                AspectSettings.NAMES, AspectSettings.index());
        panel.addNote("自适应完整显示留黑边；裁剪铺满保持比例但会切掉边缘。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_ASPECT),
                panel, new Runnable() {
            @Override
            public void run() {
                if (gAspect.selected() != AspectSettings.index()) {
                    AspectSettings.save(gAspect.selected());
                    host.applyAspect();
                    host.showHud(AspectSettings.summary());
                } else {
                    host.showHud(UiTexts.unchangedHint(PlayerSettingsCatalog.categoryLabel(
                            PlayerSettingsCatalog.CAT_ASPECT)));
                }
            }
        });
    }

    static PlayerSubPanel speed(Context context, final PlayerSettingsController.Host host) {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gSpeed = panel.addGroup("播放速度",
                PlaybackSpeed.NAMES, PlaybackSpeed.index());
        panel.addNote("倍速立即生效（直播固定 1.0x）。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_SPEED),
                panel, new Runnable() {
            @Override
            public void run() {
                if (gSpeed.selected() != PlaybackSpeed.index()) {
                    PlaybackSpeed.save(gSpeed.selected());
                    host.applyPlaybackSpeed(gSpeed.selected());
                    host.showHud("倍速 " + PlaybackSpeed.summary());
                } else {
                    host.showHud(UiTexts.unchangedHint(PlayerSettingsCatalog.categoryLabel(
                            PlayerSettingsCatalog.CAT_SPEED)));
                }
            }
        });
    }

    static PlayerSubPanel loop(Context context, final PlayerSettingsController.Host host) {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gMode = panel.addGroup("循环播放模式",
                PlaySettings.MODE_NAMES, host.getPlayMode());
        panel.addNote("单集循环立即原地重播；列表循环在最后一集播完回到第 1 集（自动连播关闭时也会接续）。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_LOOP),
                panel, new Runnable() {
            @Override
            public void run() {
                if (gMode.selected() != host.getPlayMode()) {
                    host.setPlayMode(gMode.selected());
                    host.showHud(PlaySettings.playModeSummary());
                } else {
                    host.showHud(UiTexts.unchangedHint(PlayerSettingsCatalog.categoryLabel(
                            PlayerSettingsCatalog.CAT_LOOP)));
                }
            }
        });
    }

    static PlayerSubPanel subTrack(Context context, final PlayerSettingsController.Host host) {
        final OptionPanel panel = new OptionPanel(context);
        List<String> subLabels = host.getSubtitleLabels();
        if (subLabels == null) subLabels = new ArrayList<>();
        final OptionPanel.Group gSub = panel.addGroup("字幕轨道",
                subLabels.toArray(new String[0]), host.getSubtitleSelection());
        panel.addNote("字幕立即生效；字幕来自 B 站 CC / AI 字幕。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_SUB_TRACK),
                panel, new Runnable() {
            @Override
            public void run() {
                if (gSub.selected() >= 0 && gSub.selected() != host.getSubtitleSelection()) {
                    host.setSubtitleSelection(gSub.selected());
                    host.showHud("字幕已切换");
                } else {
                    host.showHud(UiTexts.unchangedHint(PlayerSettingsCatalog.categoryLabel(
                            PlayerSettingsCatalog.CAT_SUB_TRACK)));
                }
            }
        });
    }

    static PlayerSubPanel subStyle(Context context, final PlayerSettingsController.Host host) {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gSubSize = panel.addGroup("字幕字号",
                SubtitleSettings.SIZE_NAMES, SubtitleSettings.sizeIndex());
        final OptionPanel.Group gSubBottom = panel.addGroup("字幕高度",
                SubtitleSettings.BOTTOM_NAMES, SubtitleSettings.bottomIndex());
        panel.addNote("字幕字号与高度立即生效。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_SUB_STYLE),
                panel, new Runnable() {
            @Override
            public void run() {
                if (gSubSize.selected() != SubtitleSettings.sizeIndex()
                        || gSubBottom.selected() != SubtitleSettings.bottomIndex()) {
                    SubtitleSettings.save(gSubSize.selected(), gSubBottom.selected());
                    host.applySubtitleAppearance();
                    host.showHud(SubtitleSettings.summary());
                } else {
                    host.showHud(UiTexts.unchangedHint(PlayerSettingsCatalog.categoryLabel(
                            PlayerSettingsCatalog.CAT_SUB_STYLE)));
                }
            }
        });
    }
}
