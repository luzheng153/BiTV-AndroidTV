package com.dsfish.bilitv.player;

import android.content.Context;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.ui.OptionPanel;
import com.dsfish.bilitv.ui.UiTexts;

import java.util.ArrayList;
import java.util.List;

/**
 * 「清晰度与解码」子面板：选项组装与点确定后的应用 / 重载决策。
 * 与面板 View 无关的计算抽到纯静态方法，方便 JVM 单测直接验证。
 */
final class PlayerQualityPanel {

    private PlayerQualityPanel() {
    }

    static PlayerSubPanel build(Context context, final PlayerSettingsController.Host host) {
        final boolean isLive = host.isLive();
        final List<Integer> qns = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        if (isLive) {
            for (int i = 0; i < PlayerQuality.LIVE_QNS.length; i++) {
                qns.add(PlayerQuality.LIVE_QNS[i]);
                labels.add(PlayerQuality.LIVE_QN_NAMES[i]);
            }
        } else {
            for (Integer q : host.getVideoQns()) {
                if (q != null) {
                    qns.add(q);
                    labels.add(BiliApi.qnName(q));
                }
            }
            if (qns.isEmpty()) {
                qns.add(PlayerQuality.DEFAULT_VIDEO_QN);
                labels.add(BiliApi.qnName(PlayerQuality.DEFAULT_VIDEO_QN));
            }
        }
        final int qnSel = Math.max(0, Math.min(host.getQnIndex(), qns.size() - 1));

        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gQn = panel.addGroup("清晰度",
                labels.toArray(new String[0]), qnSel);
        // 面板里显示的是用户偏好（codecPref），不是会话内的临时降级
        final OptionPanel.Group gCodec = panel.addGroup("解码方式",
                UiTexts.codecOptions(), host.getCodecPref() == 12 ? 0 : 1);
        panel.addNote(UiTexts.CODEC_NOTE);

        return new PlayerSubPanel(PlayerSettingsCatalog.panelTitle(PlayerSettingsCatalog.CAT_QUALITY),
                panel, new Runnable() {
            @Override
            public void run() {
                apply(host, isLive, qns, gQn.selected(), gCodec.selected());
            }
        });
    }

    static void apply(PlayerSettingsController.Host host, boolean isLive, List<Integer> qns,
                      int selectedQnPos, int selectedCodecPos) {
        boolean needReload = false;

        int codec = codecValueAt(selectedCodecPos);
        if (codec != host.getCodecPref()) {
            host.setCodecPref(codec);
            needReload = true;
        }
        // 用户手动点了「确定」就重来：会话内的临时降级（直播 HEVC→AVC、
        // 杜比起不来改 AAC）都作废，按当前编码/杜比设置重新取流
        if (host.hasSessionAudioOverride()) {
            host.clearSessionAudioOverride();
            needReload = true;
        }

        int qn = qns.get(selectedQnPos);
        int newIndex = resolveQnIndex(isLive, host.getVideoQns(), qn);
        if (newIndex != host.getQnIndex()) {
            host.setQnIndex(newIndex);
            needReload = true;
        }

        if (needReload) {
            host.clearLiveReloadState();
            host.showHud(reloadHudText(isLive, host.getQnIndex(), qn, codec));
            if (host.hasPlayer()) {
                // 直播也要先停：旧 HEVC 解码器还没释放就建新的，盒子上直接报资源不足。
                // 点播顺便记进度，回来跳回去
                long pos = pendingSeekMs(isLive, host.isPrepared(), host.getCurrentPositionMs());
                if (pos > 0) host.setPendingSeekMs(pos);
                host.stopForReload();
            }
            host.load();
        } else {
            host.showHud(UiTexts.unchangedHint(
                    PlayerSettingsCatalog.categoryLabel(PlayerSettingsCatalog.CAT_QUALITY)));
        }
    }

    static int codecValueAt(int selectedCodecPos) {
        return selectedCodecPos == 0 ? 12 : 7;
    }

    static int resolveQnIndex(boolean isLive, List<Integer> videoQns, int qn) {
        if (isLive) {
            int newIndex = 0;
            for (int i = 0; i < PlayerQuality.LIVE_QNS.length; i++) {
                if (PlayerQuality.LIVE_QNS[i] == qn) newIndex = i;
            }
            return newIndex;
        }
        int idx = videoQns.indexOf(qn);
        return idx < 0 ? 0 : idx;
    }

    static String reloadHudText(boolean isLive, int appliedQnIndex, int qn, int codec) {
        String qnName = isLive ? PlayerQuality.LIVE_QN_NAMES[appliedQnIndex] : BiliApi.qnName(qn);
        return "已应用：" + qnName + (codec == 12 ? " · HEVC" : " · AVC");
    }

    static long pendingSeekMs(boolean isLive, boolean prepared, long currentPositionMs) {
        long pos = (!isLive && prepared) ? currentPositionMs : 0;
        return (!isLive && pos > 2_000) ? pos : 0;
    }
}
