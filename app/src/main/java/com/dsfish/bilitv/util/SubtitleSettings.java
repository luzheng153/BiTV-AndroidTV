package com.dsfish.bilitv.util;

/**
 * 字幕外观设置（全局，跨视频记忆）：
 * 字号与底部边距档位。原布局写死 24sp / 64dp 底边距，客厅观看偏小。
 */
public final class SubtitleSettings {

    private static final String K_SIZE = "sub_size_sp";
    private static final String K_BOTTOM = "sub_bottom_dp";

    public static final int[] SIZES = {20, 24, 28, 34};
    public static final String[] SIZE_NAMES = {"小（20）", "标准（24）", "大（28）", "特大（34）"};
    public static final int DEF_SIZE = 24;

    public static final int[] BOTTOM_DPS = {64, 120, 180};
    public static final String[] BOTTOM_NAMES = {"靠下（默认）", "适中（抬高）", "偏高（避开弹幕）"};
    public static final int DEF_BOTTOM_INDEX = 0;

    private SubtitleSettings() {
    }

    public static int sizeSp() {
        return normalizeSize((int) Sp.getLong(K_SIZE, DEF_SIZE));
    }

    public static int bottomMarginDp() {
        return bottomMarginForIndex(bottomIndex());
    }

    public static int sizeIndex() {
        return indexOf(SIZES, sizeSp());
    }

    public static int bottomIndex() {
        int margin = (int) Sp.getLong(K_BOTTOM, BOTTOM_DPS[DEF_BOTTOM_INDEX]);
        return indexOf(BOTTOM_DPS, margin);
    }

    public static void save(int sizeIdx, int bottomIdx) {
        Sp.putLong(K_SIZE, sizeAt(sizeIdx));
        Sp.putLong(K_BOTTOM, bottomMarginForIndex(bottomIdx));
    }

    public static int sizeAt(int idx) {
        return SIZES[clamp(idx, SIZES.length)];
    }

    public static int bottomMarginForIndex(int idx) {
        return BOTTOM_DPS[clamp(idx, BOTTOM_DPS.length)];
    }

    /** 已落盘数值不在候选表里时退回默认字号，避免被异常值撑爆屏幕。 */
    static int normalizeSize(int sp) {
        for (int s : SIZES) if (s == sp) return sp;
        return DEF_SIZE;
    }

    static int indexOf(int[] arr, int v) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == v) return i;
        }
        return DEF_BOTTOM_INDEX;
    }

    static int clamp(int idx, int len) {
        if (idx < 0) return 0;
        return idx >= len ? len - 1 : idx;
    }

    public static String summary() {
        return "字幕 " + sizeSp() + "sp · 底边距 " + bottomMarginDp() + "dp";
    }
}
