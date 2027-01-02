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
import com.dsfish.bilitv.ui.OptionPanel;

import java.util.List;

/**
 * 播放页设置面板导航宿主：分类菜单 / 子面板弹窗生命周期、焦点落点与返回链路。
 * 各分类选项的构建与应用拆到 {@link PlayerQualityPanel}、
 * {@link PlayerPlaybackSettingsPanels}、{@link PlayerOtherSettingsPanels}。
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

    private final Context context;
    private final Host host;

    /** 分类菜单弹窗（复用同一实例，防止连按菜单键叠层） */
    private AlertDialog settingsMenuDialog;
    /** 当前分类子面板弹窗 */
    private AlertDialog settingsPanelDialog;
    private TextView[] menuRows;
    /** 上次停留的分类：从子面板退回时焦点落回这一项 */
    private int lastCategoryId = PlayerSettingsCatalog.CAT_QUALITY;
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
            focusMenuRow(menuRows, PlayerSettingsCatalog.indexOfCategory(
                    PlayerSettingsCatalog.categories(host.isLive()), lastCategoryId));
            return;
        }
        showCategoryMenu();
    }

    /** 播放设置一级分类菜单 */
    private void showCategoryMenu() {
        if (isContextDead()) return;
        if (settingsMenuDialog != null && settingsMenuDialog.isShowing()) {
            focusMenuRow(menuRows, PlayerSettingsCatalog.indexOfCategory(
                    PlayerSettingsCatalog.categories(host.isLive()), lastCategoryId));
            return;
        }
        final int[] ids = PlayerSettingsCatalog.categories(host.isLive());
        final String[] labels = new String[ids.length];
        for (int i = 0; i < ids.length; i++) {
            labels[i] = PlayerSettingsCatalog.categoryLabel(ids[i]);
        }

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
                // 背景和播放列表用同一份半透明底色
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
                            focusMenuRow(rows, PlayerSettingsCatalog.indexOfCategory(ids, lastCategoryId));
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
        // 播放 / 直播界面零动画：不设窗口动画
        if (dialog.getWindow() != null) {
            WindowManager.LayoutParams dlp = dialog.getWindow().getAttributes();
            dlp.windowAnimations = 0;
            dialog.getWindow().setAttributes(dlp);
        }
        dialog.show();
    }

    /** 打开某个分类的子面板 */
    private void openCategory(int catId) {
        if (settingsPanelDialog != null && settingsPanelDialog.isShowing()) return;
        final PlayerSubPanel spec;
        switch (catId) {
            case PlayerSettingsCatalog.CAT_QUALITY:
                spec = PlayerQualityPanel.build(context, host);
                break;
            case PlayerSettingsCatalog.CAT_ASPECT:
                spec = PlayerPlaybackSettingsPanels.aspect(context, host);
                break;
            case PlayerSettingsCatalog.CAT_SPEED:
                if (host.isLive()) return;
                spec = PlayerPlaybackSettingsPanels.speed(context, host);
                break;
            case PlayerSettingsCatalog.CAT_LOOP:
                if (host.isLive()) return;
                spec = PlayerPlaybackSettingsPanels.loop(context, host);
                break;
            case PlayerSettingsCatalog.CAT_SUB_TRACK:
                if (host.isLive()) return;
                spec = PlayerPlaybackSettingsPanels.subTrack(context, host);
                break;
            case PlayerSettingsCatalog.CAT_SUB_STYLE:
                if (host.isLive()) return;
                spec = PlayerPlaybackSettingsPanels.subStyle(context, host);
                break;
            case PlayerSettingsCatalog.CAT_DM_DISPLAY:
                spec = PlayerOtherSettingsPanels.dmDisplay(context, host);
                break;
            case PlayerSettingsCatalog.CAT_DM_STYLE:
                spec = PlayerOtherSettingsPanels.dmStyle(context, host);
                break;
            default:
                spec = PlayerOtherSettingsPanels.sleep(context, host);
                break;
        }
        showSubPanel(spec);
    }

    /** 统一显示分类子面板：确定保存 / 取消 / 返回都回到分类菜单 */
    private void showSubPanel(final PlayerSubPanel spec) {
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
                if (f != null && f.getWindowToken() != null
                        && f.getWindowToken() == row.getWindowToken()
                        && f != rows[0]) {
                    return;
                }
                row.requestFocus();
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
