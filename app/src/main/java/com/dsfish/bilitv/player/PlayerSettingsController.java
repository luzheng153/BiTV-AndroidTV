package com.dsfish.bilitv.player;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.ui.DanmakuBlockDialog;
import com.dsfish.bilitv.ui.OptionPanel;
import com.dsfish.bilitv.util.AspectSettings;
import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.PlaybackSpeed;
import com.dsfish.bilitv.util.SleepTimerSettings;
import com.dsfish.bilitv.util.SubtitleSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放页设置面板：菜单键先出分类二级菜单，再进各分类的选项面板。
 *
 * 分类：清晰度与解码、画面比例、播放速度、循环模式、字幕轨道、字幕样式、
 * 弹幕显示（开关 / 同屏上限 / 屏蔽词）、弹幕样式（字号 / 透明度）、睡眠定时。
 * 直播没有播放速度、循环模式、字幕轨道、字幕样式分类。
 * 负责构建弹窗、收集选项并应用；重新取流 / 停止旧流 / 保存偏好通过 Host 回到 Activity。
 */
final class PlayerSettingsController {

    interface Host {
        boolean isLive();

        int getCodecPref();

        void setCodecPref(int codec);

        List<Integer> getVideoQns();

        int getQnIndex();

        void setQnIndex(int index);

        boolean hasSessionAudioOverride();

        void clearSessionAudioOverride();

        void applyAspect();

        void applyDanmakuSettings();

        /** 屏蔽词变化后立即从当前活跃弹幕中剔除命中项 */
        void refreshDanmakuBlockFilter();

        void applyPlaybackSpeed(int index);

        void applySubtitleAppearance();

        int getPlayMode();

        void setPlayMode(int mode);

        int getSleepTimerIndex();

        void applySleepTimerMinutes(int minutes);

        List<String> getSubtitleLabels();

        int getSubtitleSelection();

        void setSubtitleSelection(int index);

        void showHud(String text);

        boolean hasPlayer();

        boolean isPrepared();

        long getCurrentPositionMs();

        void setPendingSeekMs(long ms);

        void clearLiveReloadState();

        void stopForReload();

        void load();
    }

    private static final int CAT_QUALITY = 0;
    private static final int CAT_ASPECT = 1;
    private static final int CAT_SPEED = 2;
    private static final int CAT_LOOP = 3;
    private static final int CAT_SUB_TRACK = 4;
    private static final int CAT_SUB_STYLE = 5;
    private static final int CAT_DM_DISPLAY = 6;
    private static final int CAT_DM_STYLE = 7;
    private static final int CAT_SLEEP = 8;

    /** 一个分类的子面板：标题、内容、点确定后的保存逻辑 */
    private static final class SubPanel {
        final String title;
        final OptionPanel panel;
        final Runnable onOk;

        SubPanel(String title, OptionPanel panel, Runnable onOk) {
            this.title = title;
            this.panel = panel;
            this.onOk = onOk;
        }
    }

    private final Context context;
    private final Host host;

    /** 分类菜单弹窗（复用同一实例，防止连按菜单键叠层） */
    private AlertDialog settingsMenuDialog;
    /** 当前分类子面板弹窗 */
    private AlertDialog settingsPanelDialog;
    private TextView[] menuRows;
    /** 上次停留的分类：从子面板退回时焦点落回这一项 */
    private int lastCategoryId = CAT_QUALITY;
    /** 延迟焦点重试只认最后一次请求，旧的作废 */
    private int menuFocusToken;
    private boolean destroyed;

    PlayerSettingsController(Context context, Host host) {
        this.context = context;
        this.host = host;
    }

    /**
     * 菜单键弹出的播放设置：先选分类（二级菜单），再进分类子面板。
     * 遥控器上下键移动、确定键选中；各子面板点「确定」才生效。
     */
    void showDialog() {
        if (settingsPanelDialog != null && settingsPanelDialog.isShowing()) return;
        if (settingsMenuDialog != null && settingsMenuDialog.isShowing()) {
            focusMenuRow(menuRows, indexOfCategory(categories(), lastCategoryId));
            return;
        }
        showCategoryMenu();
    }

    /** 播放设置一级分类菜单（播放中的二级菜单入口） */
    private void showCategoryMenu() {
        if (isContextDead()) return;
        if (settingsMenuDialog != null && settingsMenuDialog.isShowing()) {
            focusMenuRow(menuRows, indexOfCategory(categories(), lastCategoryId));
            return;
        }
        final int[] ids = categories();
        final String[] labels = new String[ids.length];
        for (int i = 0; i < ids.length; i++) labels[i] = categoryLabel(ids[i]);

        final OptionPanel panel = new OptionPanel(context);
        final TextView[] rows = new TextView[ids.length];
        int wantIdx = 0;
        for (int i = 0; i < ids.length; i++) {
            final int catId = ids[i];
            rows[i] = panel.addAction(labels[i], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    lastCategoryId = catId;
                    if (settingsMenuDialog != null && settingsMenuDialog.isShowing()) {
                        settingsMenuDialog.dismiss();
                    }
                    openCategory(catId);
                }
            });
            rows[i].setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) lastCategoryId = catId;
                }
            });
            if (catId == lastCategoryId) wantIdx = i;
        }

        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle("播放设置")
                .setView(panel.view())
                .setNegativeButton("关闭", null)
                .create();
        final int initialFocusIdx = wantIdx;
        settingsMenuDialog = dialog;
        menuRows = rows;
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                // 背景和播放列表用同一份半透明底色（FF6699 粉 + 半透明白描边）
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setBackgroundDrawableResource(
                            R.drawable.bg_playlist_panel);
                }
                final Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
                if (neg != null) {
                    neg.setFocusable(true);
                    neg.setFocusableInTouchMode(true);
                }
                panel.setTailNextDownId(android.R.id.button2);
                dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(DialogInterface dlg, int keyCode, KeyEvent e) {
                        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                        if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                                && dialog.getCurrentFocus() == neg) {
                            focusMenuRow(rows, indexOfCategory(ids, lastCategoryId));
                            return true;
                        }
                        return false;
                    }
                });
                focusMenuRow(rows, initialFocusIdx);
            }
        });
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (settingsMenuDialog == dialog) {
                    settingsMenuDialog = null;
                    menuRows = null;
                }
                menuFocusToken++;
            }
        });
        // 播放 / 直播界面零动画：不设窗口动画（默认 AppCompat 弹窗会带缩放淡入淡出）
        if (dialog.getWindow() != null) {
            WindowManager.LayoutParams dlp = dialog.getWindow().getAttributes();
            dlp.windowAnimations = 0;
            dialog.getWindow().setAttributes(dlp);
        }
        dialog.show();
    }

    /** 播放设置分类定义：直播没有倍速 / 循环 / 字幕分类，画面比例与弹幕、睡眠仍可用 */
    private int[] categories() {
        if (host.isLive()) {
            return new int[]{CAT_QUALITY, CAT_ASPECT, CAT_DM_DISPLAY, CAT_DM_STYLE, CAT_SLEEP};
        }
        return new int[]{CAT_QUALITY, CAT_ASPECT, CAT_SPEED, CAT_LOOP,
                CAT_SUB_TRACK, CAT_SUB_STYLE, CAT_DM_DISPLAY, CAT_DM_STYLE, CAT_SLEEP};
    }

    private static String categoryLabel(int id) {
        switch (id) {
            case CAT_QUALITY:
                return "清晰度与解码";
            case CAT_ASPECT:
                return "画面比例";
            case CAT_SPEED:
                return "播放速度";
            case CAT_LOOP:
                return "循环模式";
            case CAT_SUB_TRACK:
                return "字幕轨道";
            case CAT_SUB_STYLE:
                return "字幕样式";
            case CAT_DM_DISPLAY:
                return "弹幕显示";
            case CAT_DM_STYLE:
                return "弹幕样式";
            default:
                return "睡眠定时";
        }
    }

    private static int indexOfCategory(int[] ids, int categoryId) {
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == categoryId) return i;
        }
        return 0;
    }

    /** 打开某个分类的子面板 */
    private void openCategory(int catId) {
        if (settingsPanelDialog != null && settingsPanelDialog.isShowing()) return;
        final SubPanel spec;
        switch (catId) {
            case CAT_QUALITY:
                spec = buildQualityPanel();
                break;
            case CAT_ASPECT:
                spec = buildAspectPanel();
                break;
            case CAT_SPEED:
                if (host.isLive()) return;
                spec = buildSpeedPanel();
                break;
            case CAT_LOOP:
                if (host.isLive()) return;
                spec = buildLoopPanel();
                break;
            case CAT_SUB_TRACK:
                if (host.isLive()) return;
                spec = buildSubtitleTrackPanel();
                break;
            case CAT_SUB_STYLE:
                if (host.isLive()) return;
                spec = buildSubtitleStylePanel();
                break;
            case CAT_DM_DISPLAY:
                spec = buildDanmakuDisplayPanel();
                break;
            case CAT_DM_STYLE:
                spec = buildDanmakuStylePanel();
                break;
            default:
                spec = buildSleepPanel();
                break;
        }
        showSubPanel(spec);
    }

    /** 统一显示分类子面板：确定保存 / 取消 / 返回都回到分类菜单 */
    private void showSubPanel(final SubPanel spec) {
        if (isContextDead()) return;
        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(spec.title)
                .setView(spec.panel.view())
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        spec.onOk.run();
                        d.dismiss();
                        backToCategoryMenu();
                    }
                })
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        d.dismiss();
                        backToCategoryMenu();
                    }
                })
                .create();
        settingsPanelDialog = dialog;
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setBackgroundDrawableResource(
                            R.drawable.bg_playlist_panel);
                }
                // 底部「取消 / 确定」：AlertDialog 这两个按钮在盒子（类 TV 输入）上拿不到焦点，
                // 遥控器下键走到最后一排就顶死，只能鼠标点。这里手动放开焦点并接一条上下通道。
                final Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
                final Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
                for (Button b : new Button[]{pos, neg}) {
                    if (b == null) continue;
                    b.setFocusable(true);
                    b.setFocusableInTouchMode(true);
                }
                spec.panel.setTailNextDownId(android.R.id.button1);
                dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(DialogInterface dlg, int keyCode, KeyEvent e) {
                        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                        View focus = dialog.getCurrentFocus();
                        if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                                && (focus == pos || focus == neg)) {
                            spec.panel.requestLastFocus();
                            return true;
                        }
                        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && pos != null) {
                            // 焦点已经在面板最后一排、下面没有可聚焦项：直接交给「确定」
                            View next = focus == null
                                    ? null : focus.focusSearch(View.FOCUS_DOWN);
                            if (next == null || next == focus) {
                                pos.requestFocus();
                                return true;
                            }
                        }
                        return false;
                    }
                });
                spec.panel.requestFirstFocus();
            }
        });
        // 遥控器返回键：AlertDialog 走 cancel，这里接住并回到分类菜单
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface d) {
                backToCategoryMenu();
            }
        });
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (settingsPanelDialog == dialog) settingsPanelDialog = null;
            }
        });
        if (dialog.getWindow() != null) {
            WindowManager.LayoutParams dlp = dialog.getWindow().getAttributes();
            dlp.windowAnimations = 0;
            dialog.getWindow().setAttributes(dlp);
        }
        dialog.show();
    }

    /** 子面板处理完回到播放设置的分类菜单，焦点落回刚才那一类 */
    private void backToCategoryMenu() {
        if (isContextDead()) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                if (!isContextDead()) showCategoryMenu();
            }
        });
    }

    private boolean isContextDead() {
        if (destroyed) return true;
        if (!(context instanceof Activity)) return false;
        Activity a = (Activity) context;
        return a.isFinishing() || a.isDestroyed();
    }

    /** 把分类菜单焦点摆到第 idx 项；只校正一次弹窗刚显示时框架默认给第一行的焦点 */
    private void focusMenuRow(final TextView[] rows, int idx) {
        if (rows == null || rows.length == 0) return;
        if (idx < 0 || idx >= rows.length) idx = 0;
        final TextView row = rows[idx];
        final int token = ++menuFocusToken;
        row.requestFocus();
        row.post(new Runnable() {
            @Override
            public void run() {
                if (token != menuFocusToken) return;
                if (row.hasFocus()) return;
                if (settingsMenuDialog == null || !settingsMenuDialog.isShowing()) return;
                View f = settingsMenuDialog.getCurrentFocus();
                // 焦点仍停在框架默认的第一行（或还没落到本窗口）才校正；
                // 用户已经自己移到其他分类行就不抢回来
                if (f != null && f.getWindowToken() != null
                        && f.getWindowToken() == row.getWindowToken()
                        && f != rows[0]) {
                    return;
                }
                row.requestFocus();
            }
        });
    }

    // ==================== 清晰度与解码 ====================

    private SubPanel buildQualityPanel() {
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
        // 面板里显示的是用户偏好（codecPref），不是会话内的临时降级——
        // 用户看到自己选的是 HEVC，就不会以为设置被改了
        final OptionPanel.Group gCodec = panel.addGroup("解码方式",
                new String[]{"HEVC / H.265（硬解）", "AVC / H.264（硬解）"},
                host.getCodecPref() == 12 ? 0 : 1);
        panel.addNote("选哪种编码就只用哪种；该编码没有可用轨道/流时才会自动换另一种。");

        return new SubPanel("播放设置 · 清晰度与解码", panel, new Runnable() {
            @Override
            public void run() {
                applyQualitySettings(isLive, qns, gQn, gCodec);
            }
        });
    }

    private void applyQualitySettings(boolean isLive, List<Integer> qns,
                                      OptionPanel.Group gQn, OptionPanel.Group gCodec) {
        boolean needReload = false;

        int codec = gCodec.selected() == 0 ? 12 : 7;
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

        int qn = qns.get(gQn.selected());
        int newIndex;
        if (isLive) {
            newIndex = 0;
            for (int i = 0; i < PlayerQuality.LIVE_QNS.length; i++) {
                if (PlayerQuality.LIVE_QNS[i] == qn) newIndex = i;
            }
        } else {
            newIndex = host.getVideoQns().indexOf(qn);
            if (newIndex < 0) newIndex = 0;
        }
        if (newIndex != host.getQnIndex()) {
            host.setQnIndex(newIndex);
            needReload = true;
        }

        if (needReload) {
            host.clearLiveReloadState();
            String qnName = isLive
                    ? PlayerQuality.LIVE_QN_NAMES[host.getQnIndex()]
                    : BiliApi.qnName(qn);
            host.showHud("已应用：" + qnName + (codec == 12 ? " · HEVC" : " · AVC"));
            if (host.hasPlayer()) {
                // 直播也要先停：旧 HEVC 解码器还没释放就建新的，盒子上直接
                // 报 0xfffffff4（资源不足）。点播顺便记进度，回来跳回去
                long pos = (!isLive && host.isPrepared()) ? host.getCurrentPositionMs() : 0;
                if (!isLive && pos > 2_000) host.setPendingSeekMs(pos);
                host.stopForReload();
            }
            host.load();
        } else {
            host.showHud("清晰度与解码未改变");
        }
    }

    // ==================== 画面比例 ====================

    private SubPanel buildAspectPanel() {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gAspect = panel.addGroup("画面比例",
                AspectSettings.NAMES, AspectSettings.index());
        panel.addNote("自适应完整显示留黑边；裁剪铺满保持比例但会切掉边缘。");

        return new SubPanel("播放设置 · 画面比例", panel, new Runnable() {
            @Override
            public void run() {
                if (gAspect.selected() != AspectSettings.index()) {
                    AspectSettings.save(gAspect.selected());
                    host.applyAspect();
                    host.showHud(AspectSettings.summary());
                } else {
                    host.showHud("画面比例未改变");
                }
            }
        });
    }

    // ==================== 播放速度 ====================

    private SubPanel buildSpeedPanel() {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gSpeed = panel.addGroup("播放速度",
                PlaybackSpeed.NAMES, PlaybackSpeed.index());
        panel.addNote("倍速立即生效（直播固定 1.0x）。");

        return new SubPanel("播放设置 · 播放速度", panel, new Runnable() {
            @Override
            public void run() {
                if (gSpeed.selected() != PlaybackSpeed.index()) {
                    PlaybackSpeed.save(gSpeed.selected());
                    host.applyPlaybackSpeed(gSpeed.selected());
                    host.showHud("倍速 " + PlaybackSpeed.summary());
                } else {
                    host.showHud("播放速度未改变");
                }
            }
        });
    }

    // ==================== 循环模式 ====================

    private SubPanel buildLoopPanel() {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gMode = panel.addGroup("循环播放模式",
                PlaySettings.MODE_NAMES, host.getPlayMode());
        panel.addNote("单集循环立即原地重播；列表循环在最后一集播完回到第 1 集（自动连播关闭时也会接续）。");

        return new SubPanel("播放设置 · 循环模式", panel, new Runnable() {
            @Override
            public void run() {
                if (gMode.selected() != host.getPlayMode()) {
                    host.setPlayMode(gMode.selected());
                    host.showHud(PlaySettings.playModeSummary());
                } else {
                    host.showHud("循环模式未改变");
                }
            }
        });
    }

    // ==================== 字幕轨道 ====================

    private SubPanel buildSubtitleTrackPanel() {
        final OptionPanel panel = new OptionPanel(context);
        List<String> subLabels = host.getSubtitleLabels();
        if (subLabels == null) subLabels = new ArrayList<>();
        final OptionPanel.Group gSub = panel.addGroup("字幕轨道",
                subLabels.toArray(new String[0]), host.getSubtitleSelection());
        panel.addNote("字幕立即生效；字幕来自 B 站 CC / AI 字幕。");

        return new SubPanel("播放设置 · 字幕轨道", panel, new Runnable() {
            @Override
            public void run() {
                if (gSub.selected() >= 0 && gSub.selected() != host.getSubtitleSelection()) {
                    host.setSubtitleSelection(gSub.selected());
                    host.showHud("字幕已切换");
                } else {
                    host.showHud("字幕轨道未改变");
                }
            }
        });
    }

    // ==================== 字幕样式 ====================

    private SubPanel buildSubtitleStylePanel() {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gSubSize = panel.addGroup("字幕字号",
                SubtitleSettings.SIZE_NAMES, SubtitleSettings.sizeIndex());
        final OptionPanel.Group gSubBottom = panel.addGroup("字幕高度",
                SubtitleSettings.BOTTOM_NAMES, SubtitleSettings.bottomIndex());
        panel.addNote("字幕字号与高度立即生效。");

        return new SubPanel("播放设置 · 字幕样式", panel, new Runnable() {
            @Override
            public void run() {
                if (gSubSize.selected() != SubtitleSettings.sizeIndex()
                        || gSubBottom.selected() != SubtitleSettings.bottomIndex()) {
                    SubtitleSettings.save(gSubSize.selected(), gSubBottom.selected());
                    host.applySubtitleAppearance();
                    host.showHud(SubtitleSettings.summary());
                } else {
                    host.showHud("字幕样式未改变");
                }
            }
        });
    }

    // ==================== 弹幕显示 ====================

    private SubPanel buildDanmakuDisplayPanel() {
        final boolean isLive = host.isLive();
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gDmOn = panel.addGroup("弹幕",
                DmSettings.ON_NAMES, DmSettings.onIndex());
        final OptionPanel.Group gDmMax = panel.addGroup("同屏弹幕上限",
                DmSettings.MAX_NAMES, DmSettings.maxIndex());
        final TextView[] dmBlockRow = new TextView[1];
        dmBlockRow[0] = panel.addAction(DanmakuBlockDialog.actionLabel(), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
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

        return new SubPanel("播放设置 · 弹幕显示", panel, new Runnable() {
            @Override
            public void run() {
                DmSettings.save(gDmOn.selected(), DmSettings.sizeIndex(),
                        DmSettings.alphaIndex(), gDmMax.selected());
                host.applyDanmakuSettings();
                host.showHud(DmSettings.summary());
            }
        });
    }

    // ==================== 弹幕样式 ====================

    private SubPanel buildDanmakuStylePanel() {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gDmSize = panel.addGroup("弹幕字号",
                DmSettings.SIZE_NAMES, DmSettings.sizeIndex());
        final OptionPanel.Group gDmAlpha = panel.addGroup("弹幕透明度",
                DmSettings.ALPHA_NAMES, DmSettings.alphaIndex());
        panel.addNote("弹幕字号与透明度立即生效；视频与直播共用。");

        return new SubPanel("播放设置 · 弹幕样式", panel, new Runnable() {
            @Override
            public void run() {
                DmSettings.save(DmSettings.onIndex(), gDmSize.selected(),
                        gDmAlpha.selected(), DmSettings.maxIndex());
                host.applyDanmakuSettings();
                host.showHud(DmSettings.summary());
            }
        });
    }

    // ==================== 睡眠定时 ====================

    private SubPanel buildSleepPanel() {
        final OptionPanel panel = new OptionPanel(context);
        final OptionPanel.Group gSleep = panel.addGroup("睡眠定时",
                SleepTimerSettings.NAMES, host.getSleepTimerIndex());
        String sleepLeft = SleepTimerSettings.remainingLabel(System.currentTimeMillis());
        panel.addNote((sleepLeft.isEmpty() ? "" : ("当前睡眠定时：" + sleepLeft + "。\n"))
                + "睡眠定时切到新档位后按确定生效，跨切集继续计时；到点自动保存进度并退出播放（选「关闭」按确定取消）。");

        return new SubPanel("播放设置 · 睡眠定时", panel, new Runnable() {
            @Override
            public void run() {
                if (gSleep.selected() != host.getSleepTimerIndex()) {
                    host.applySleepTimerMinutes(SleepTimerSettings.minutesAt(gSleep.selected()));
                } else {
                    host.showHud("睡眠定时未改变");
                }
            }
        });
    }

    /** 页面销毁时关闭仍打开的设置弹窗，避免窗口泄漏 */
    void dismissDialogs() {
        destroyed = true;
        menuFocusToken++;
        if (settingsMenuDialog != null && settingsMenuDialog.isShowing()) {
            settingsMenuDialog.dismiss();
        }
        if (settingsPanelDialog != null && settingsPanelDialog.isShowing()) {
            settingsPanelDialog.dismiss();
        }
    }
}
