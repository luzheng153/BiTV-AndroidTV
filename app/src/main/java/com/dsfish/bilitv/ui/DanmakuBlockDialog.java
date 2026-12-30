package com.dsfish.bilitv.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.text.InputFilter;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.util.DanmakuBlockSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置在首页「弹幕」与播放中「弹幕」共用的弹幕屏蔽词管理弹窗：
 * 列表支持添加 / 单条删除 / 清空全部；每次修改立即保存并通知调用方刷新界面。
 */
public final class DanmakuBlockDialog {

    private static final int FOCUS_ADD = 0;
    private static final int FOCUS_DELETE = 1;

    private DanmakuBlockDialog() {
    }

    /** 供设置项行显示的摘要文案。 */
    public static String actionLabel() {
        int count = DanmakuBlockSettings.count();
        return count <= 0 ? "弹幕屏蔽词（未设置）" : "弹幕屏蔽词（已设置 " + count + " 个）";
    }

    /** 刷新设置面板里的「弹幕屏蔽词」行文案。 */
    public static void bindActionLabel(TextView row) {
        if (row != null) row.setText("    " + CardAdapter.clean(actionLabel()));
    }

    /**
     * 打开屏蔽词列表。
     *
     * @param onChanged 添加 / 删除 / 清空成功后立即调用（用于更新摘要与刷新正在播放的弹幕）
     */
    public static void show(final Context context, final Runnable onChanged) {
        new ListUi(context, onChanged).open();
    }

    /** 列表弹窗会话：增删后原地重建行，不销毁弹窗，保留焦点位置和滚动位置。 */
    private static final class ListUi {

        private final Context context;
        private final Runnable onChanged;
        private final OptionPanel panel;
        private final AlertDialog dialog;
        private final List<TextView> deleteRows = new ArrayList<>();
        private TextView addRow;

        ListUi(final Context context, final Runnable onChanged) {
            this.context = context;
            this.onChanged = onChanged;
            this.panel = new OptionPanel(context);
            this.dialog = new AlertDialog.Builder(context)
                    .setTitle(listTitle(0))
                    .setView(panel.view())
                    .setPositiveButton("关闭", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            hideKeyboard(context, panel.view());
                            d.dismiss();
                        }
                    })
                    .create();
            this.dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override
                public void onCancel(DialogInterface d) {
                    hideKeyboard(context, panel.view());
                }
            });
            this.dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface d) {
                    hideKeyboard(context, panel.view());
                }
            });
        }

        private void notifyChanged() {
            if (onChanged != null) onChanged.run();
        }

        private static String listTitle(int count) {
            return "弹幕屏蔽词（" + count + "/" + DanmakuBlockSettings.MAX_KEYWORDS + "）";
        }

        void open() {
            dialog.setOnShowListener(new DialogInterface.OnShowListener() {
                @Override
                public void onShow(DialogInterface d) {
                    applyPanelBackground(dialog);
                    Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
                    styleButtons(context, pos);
                    attachPanelKeyListener(dialog, panel, pos);
                    rebuildRows(FOCUS_ADD, 0, false);
                }
            });
            dialog.show();
        }

        /**
         * 原地重建列表内容。
         *
         * @param focusMode   焦点目标类型
         * @param targetIndex 删除项在列表中的下标（越界自动夹到最近一项）
         * @param postFocus   是否等确认弹窗 / 输入弹窗消失后再拿焦点
         */
        private void rebuildRows(int focusMode, int targetIndex, boolean postFocus) {
            panel.clear();
            deleteRows.clear();
            List<String> keywords = DanmakuBlockSettings.keywords();

            addRow = panel.addAction("＋ 添加屏蔽词", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showAdd();
                }
            });
            for (int i = 0; i < keywords.size(); i++) {
                final String keyword = keywords.get(i);
                final int index = i;
                TextView row = panel.addAction("删除：" + keyword, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmRemove(keyword, index);
                    }
                });
                deleteRows.add(row);
            }
            if (!keywords.isEmpty()) {
                panel.addAction("清空全部屏蔽词", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmClear();
                    }
                });
            }
            panel.addNote("弹幕内容包含任一关键词时会被隐藏，不区分大小写；视频、番剧和直播弹幕都会生效，修改后立即生效。"
                    + "最多 " + DanmakuBlockSettings.MAX_KEYWORDS + " 个，每个不超过 "
                    + DanmakuBlockSettings.MAX_KEYWORD_LENGTH + " 个字。");

            dialog.setTitle(listTitle(keywords.size()));
            panel.setTailNextDownId(android.R.id.button1);

            final TextView target = focusTarget(focusMode, targetIndex);
            if (target == null) return;
            if (postFocus) {
                target.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (dialog.isShowing() && target.isAttachedToWindow()) {
                            target.requestFocus();
                        }
                    }
                }, 60L);
            } else {
                target.requestFocus();
            }
        }

        private TextView focusTarget(int mode, int targetIndex) {
            if (mode == FOCUS_DELETE && !deleteRows.isEmpty()) {
                int idx = Math.max(0, Math.min(targetIndex, deleteRows.size() - 1));
                return deleteRows.get(idx);
            }
            return addRow;
        }

        private void showAdd() {
            final FrameLayout box = new FrameLayout(context);
            final EditText input = new EditText(context);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setHint("输入要屏蔽的关键词");
            input.setTextColor(ContextCompat.getColor(context, R.color.text_primary));
            input.setHintTextColor(ContextCompat.getColor(context, R.color.text_secondary));
            input.setBackgroundResource(R.drawable.bg_tab);
            input.setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9));
            input.setFilters(new InputFilter[]{
                    new InputFilter.LengthFilter(DanmakuBlockSettings.MAX_KEYWORD_LENGTH)
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(context, 22);
            lp.rightMargin = dp(context, 22);
            lp.topMargin = dp(context, 8);
            lp.bottomMargin = dp(context, 4);
            box.addView(input, lp);

            // 焦点落到输入框就主动弹出输入法（电视端只聚焦 EditText 不会自动弹）
            input.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) {
                        showKeyboard(input);
                    } else {
                        hideKeyboard(context, input);
                    }
                }
            });
            input.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showKeyboard(input);
                }
            });

            final AlertDialog addDialog = new AlertDialog.Builder(context)
                    .setTitle("添加弹幕屏蔽词")
                    .setView(box)
                    .setPositiveButton("添加", null)
                    .setNegativeButton("取消", null)
                    .create();
            if (addDialog.getWindow() != null) {
                addDialog.getWindow().setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
            addDialog.setOnShowListener(new DialogInterface.OnShowListener() {
                @Override
                public void onShow(DialogInterface d) {
                    applyPanelBackground(addDialog);
                    final Button pos = addDialog.getButton(DialogInterface.BUTTON_POSITIVE);
                    final Button neg = addDialog.getButton(DialogInterface.BUTTON_NEGATIVE);
                    styleButtons(context, pos, neg);
                    if (pos != null) {
                        pos.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                submitAdd(input, addDialog);
                            }
                        });
                    }
                    if (neg != null) {
                        neg.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                hideKeyboard(context, input);
                                addDialog.dismiss();
                            }
                        });
                    }
                    input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                        @Override
                        public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                            if (actionId == EditorInfo.IME_ACTION_DONE
                                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                                submitAdd(input, addDialog);
                                return true;
                            }
                            return false;
                        }
                    });
                    addDialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
                        @Override
                        public void onCancel(DialogInterface dd) {
                            hideKeyboard(context, input);
                        }
                    });
                    addDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                        @Override
                        public void onDismiss(DialogInterface dd) {
                            // 兜底：任何路径关闭输入弹窗都不让软键盘留在外层列表 / 设置页上
                            hideKeyboard(context, input);
                        }
                    });
                    addDialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
                        @Override
                        public boolean onKey(DialogInterface dd, int keyCode, KeyEvent event) {
                            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                            if (keyCode == KeyEvent.KEYCODE_BACK) {
                                hideKeyboard(context, input);
                                addDialog.dismiss();
                                return true;
                            }
                            View focus = addDialog.getCurrentFocus();
                            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && (focus == pos || focus == neg)) {
                                input.requestFocus();
                                showKeyboard(input);
                                return true;
                            }
                            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && focus == input && pos != null) {
                                hideKeyboard(context, input);
                                pos.requestFocus();
                                return true;
                            }
                            if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                                    || keyCode == KeyEvent.KEYCODE_ENTER
                                    || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                                    && focus == input) {
                                showKeyboard(input);
                                return true;
                            }
                            return false;
                        }
                    });
                    input.requestFocus();
                    input.getViewTreeObserver().addOnWindowFocusChangeListener(
                            new ViewTreeObserver.OnWindowFocusChangeListener() {
                                @Override
                                public void onWindowFocusChanged(boolean hasFocus) {
                                    if (hasFocus && addDialog.isShowing() && input.hasFocus()) {
                                        showKeyboard(input);
                                    }
                                }
                            });
                    input.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (addDialog.isShowing() && input.hasFocus()) {
                                showKeyboard(input);
                            }
                        }
                    }, 220L);
                }
            });
            addDialog.show();
        }

        private void submitAdd(EditText input, AlertDialog addDialog) {
            int result = DanmakuBlockSettings.addKeyword(input.getText().toString());
            if (result == DanmakuBlockSettings.ADD_OK) {
                hideKeyboard(context, input);
                addDialog.dismiss();
                notifyChanged();
                // 焦点落到刚添加的屏蔽词行，列表原地刷新，不再销毁重开
                rebuildRows(FOCUS_DELETE, DanmakuBlockSettings.count() - 1, true);
                return;
            }
            int msg;
            if (result == DanmakuBlockSettings.ADD_EMPTY) {
                msg = R.string.dm_block_empty;
            } else if (result == DanmakuBlockSettings.ADD_TOO_LONG) {
                msg = R.string.dm_block_too_long;
            } else if (result == DanmakuBlockSettings.ADD_DUPLICATE) {
                msg = R.string.dm_block_duplicate;
            } else {
                msg = R.string.dm_block_limit;
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
        }

        private void confirmRemove(final String keyword, final int index) {
            showConfirm("删除屏蔽词", "确定不再屏蔽「" + keyword + "」吗？", "删除",
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            if (DanmakuBlockSettings.removeKeyword(keyword)) {
                                notifyChanged();
                                // 保持焦点在删除项原来的位置（后面的项顶上来了；删最后一项则落到新的最后一项）
                                rebuildRows(FOCUS_DELETE, index, true);
                            }
                        }
                    });
        }

        private void confirmClear() {
            showConfirm("清空屏蔽词", "确定清空全部弹幕屏蔽词吗？", "清空",
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            DanmakuBlockSettings.clear();
                            notifyChanged();
                            rebuildRows(FOCUS_ADD, 0, true);
                        }
                    });
        }

        private void showConfirm(String title, String message, String positiveLabel,
                                 DialogInterface.OnClickListener onPositive) {
            final AlertDialog confirm = new AlertDialog.Builder(context)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(positiveLabel, onPositive)
                    .setNegativeButton("取消", null)
                    .create();
            confirm.setOnShowListener(new DialogInterface.OnShowListener() {
                @Override
                public void onShow(DialogInterface d) {
                    applyPanelBackground(confirm);
                    Button pos = confirm.getButton(DialogInterface.BUTTON_POSITIVE);
                    Button neg = confirm.getButton(DialogInterface.BUTTON_NEGATIVE);
                    styleButtons(context, pos, neg);
                    if (pos != null) pos.requestFocus();
                }
            });
            confirm.show();
        }
    }

    private static void applyPanelBackground(final AlertDialog dialog) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(R.drawable.bg_playlist_panel);
        }
    }

    private static void styleButtons(Context context, Button... buttons) {
        for (int i = 0; i < buttons.length; i++) {
            Button b = buttons[i];
            if (b == null) continue;
            b.setFocusable(true);
            b.setFocusableInTouchMode(true);
            b.setBackgroundResource(R.drawable.bg_tab);
            int padH = dp(context, 16);
            int padV = dp(context, 8);
            b.setPadding(padH, padV, padH, padV);
        }
    }

    private static void attachPanelKeyListener(final AlertDialog dialog, final OptionPanel panel,
                                               final Button pos) {
        dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface d, int keyCode, KeyEvent e) {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                View focus = dialog.getCurrentFocus();
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && focus == pos) {
                    panel.requestLastFocus();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && pos != null && focus != pos) {
                    View next = focus == null ? null : focus.focusSearch(View.FOCUS_DOWN);
                    if (next == null || next == focus) {
                        pos.requestFocus();
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private static void showKeyboard(View view) {
        if (view == null || view.getWindowToken() == null) return;
        InputMethodManager imm = (InputMethodManager)
                view.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return;
        if (!view.hasFocus()) view.requestFocus();
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
    }

    private static void hideKeyboard(Context context, View view) {
        if (context == null || view == null) return;
        InputMethodManager imm = (InputMethodManager)
                context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return;
        if (view.getWindowToken() != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private static int dp(Context context, int v) {
        return (int) (v * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}