package com.dsfish.bilitv.ui;

import android.view.View;

/** 焦点缩放动画：遥控器选中卡片时放大并加边框 */
public class FocusEffect implements View.OnFocusChangeListener {

    /** 无状态监听器，全局复用一个实例，避免菜单/页面每次创建都分配新对象。 */
    public static final FocusEffect INSTANCE = new FocusEffect();

    /** 只做缩放与抬高、不改 selected；用于 selected 表示「当前选中项」的 Tab / 菜单控件。 */
    public static final View.OnFocusChangeListener SCALE_ONLY = new View.OnFocusChangeListener() {
        @Override
        public void onFocusChange(View v, boolean hasFocus) {
            scale(v, hasFocus);
        }
    };

    private FocusEffect() {
    }

    private static final float SCALE = 1.06f;
    private static final float ELEVATION_DP = 12f;
    private static final long DUR = 160L;
    private static final android.view.animation.Interpolator INTERPOLATOR =
            new android.view.animation.DecelerateInterpolator();

    @Override
    public void onFocusChange(View v, boolean hasFocus) {
        scale(v, hasFocus);
    }

    /** 只做放大与抬高，不改 selected；用于 selected 另作「当前菜单项」含义的控件。 */
    public static void scale(View v, boolean hasFocus) {
        float target = hasFocus ? SCALE : 1.0f;
        v.animate()
                .scaleX(target)
                .scaleY(target)
                .setDuration(DUR)
                .setInterpolator(INTERPOLATOR)
                .start();
        // 放大后需抬高，避免被相邻卡片遮住；12dp 按屏幕密度换算成 px（320dpi 下为 24px）
        float elevation = hasFocus
                ? ELEVATION_DP * v.getResources().getDisplayMetrics().density
                : 0f;
        v.setElevation(elevation);
    }
}
