package com.dsfish.bilitv.player;

import android.content.Context;
import android.widget.TextView;

import com.dsfish.bilitv.ui.DanmakuBlockDialog;
import com.dsfish.bilitv.ui.OptionPanel;
import com.dsfish.bilitv.ui.UiTexts;
import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.SleepTimerSettings;

/** 通用子面板：弹幕显示（开关 / 上限 / 屏蔽词）、弹幕样式、睡眠定时。 */
final class PlayerOtherSettingsPanels {

    private PlayerOtherSettingsPanels() {
    }

    static PlayerSubPanel dmDisplay(Context context, final PlayerSettingsController.Host host) {
        final boolean isLive = host.isLive();
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gDmOn = panel.addGroup("弹幕",
                DmSettings.ON_NAMES, DmSettings.onIndex());
        final OptionPanel.Group gDmMax = panel.addGroup("同屏弹幕上限",
                DmSettings.MAX_NAMES, DmSettings.maxIndex());
        final TextView[] dmBlockRow = new TextView[1];
        dmBlockRow[0] = panel.addAction(DanmakuBlockDialog.actionLabel(), new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                DanmakuBlockDialog.show(context, new Runnable() {
                    @Override
                    public void run() {
                        DanmakuBlockDialog.bindActionLabel(dmBlockRow[0]);
                        host.refreshDanmakuBlockFilter();
                    }
                });
            }
        });
        panel.addNote(isLive
                ? "直播弹幕走实时长连接，直播重载或网络切换后会自动重连。"
                : "同屏达到上限后，新弹幕直接丢弃，不会排队。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_DM_DISPLAY),
                panel, new Runnable() {
            @Override
            public void run() {
                DmSettings.save(gDmOn.selected(), DmSettings.sizeIndex(),
                        DmSettings.alphaIndex(), gDmMax.selected());
                host.applyDanmakuSettings();
                host.showHud(DmSettings.summary());
            }
        });
    }

    static PlayerSubPanel dmStyle(Context context, final PlayerSettingsController.Host host) {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gDmSize = panel.addGroup("弹幕字号",
                DmSettings.SIZE_NAMES, DmSettings.sizeIndex());
        final OptionPanel.Group gDmAlpha = panel.addGroup("弹幕透明度",
                DmSettings.ALPHA_NAMES, DmSettings.alphaIndex());
        panel.addNote("弹幕字号与透明度立即生效；视频与直播共用。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_DM_STYLE),
                panel, new Runnable() {
            @Override
            public void run() {
                DmSettings.save(DmSettings.onIndex(), gDmSize.selected(),
                        gDmAlpha.selected(), DmSettings.maxIndex());
                host.applyDanmakuSettings();
                host.showHud(DmSettings.summary());
            }
        });
    }

    static PlayerSubPanel sleep(Context context, final PlayerSettingsController.Host host) {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gSleep = panel.addGroup("睡眠定时",
                SleepTimerSettings.NAMES, host.getSleepTimerIndex());
        String sleepLeft = SleepTimerSettings.remainingLabel(System.currentTimeMillis());
        panel.addNote((sleepLeft.isEmpty() ? "" : ("当前睡眠定时：" + sleepLeft + "。\n"))
                + "睡眠定时切到新档位后按确定生效，跨切集继续计时；到点自动保存进度并退出播放（选「关闭」按确定取消）。");

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_SLEEP),
                panel, new Runnable() {
            @Override
            public void run() {
                if (gSleep.selected() != host.getSleepTimerIndex()) {
                    host.applySleepTimerMinutes(SleepTimerSettings.minutesAt(gSleep.selected()));
                } else {
                    host.showHud(UiTexts.unchangedHint(PlayerSettingsCatalog.categoryLabel(
                            PlayerSettingsCatalog.CAT_SLEEP)));
                }
            }
        });
    }
}
