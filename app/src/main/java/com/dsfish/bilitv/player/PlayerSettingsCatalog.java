package com.dsfish.bilitv.player;

/** 播放设置分类目录：分类 ID、点播/直播分类列表、统一标签与子面板标题（纯 Java 可单测）。 */
final class PlayerSettingsCatalog {

    static final int CAT_QUALITY = 0;
    static final int CAT_ASPECT = 1;
    static final int CAT_SPEED = 2;
    static final int CAT_LOOP = 3;
    static final int CAT_SUB_TRACK = 4;
    static final int CAT_SUB_STYLE = 5;
    static final int CAT_DM_DISPLAY = 6;
    static final int CAT_DM_STYLE = 7;
    static final int CAT_SLEEP = 8;

    private PlayerSettingsCatalog() {
    }

    /** 直播没有倍速 / 循环 / 字幕分类，画面比例与弹幕、睡眠仍可用 */
    static int[] categories(boolean isLive) {
        if (isLive) {
            return new int[]{CAT_QUALITY, CAT_ASPECT, CAT_DM_DISPLAY, CAT_DM_STYLE, CAT_SLEEP};
        }
        return new int[]{CAT_QUALITY, CAT_ASPECT, CAT_SPEED, CAT_LOOP,
                CAT_SUB_TRACK, CAT_SUB_STYLE, CAT_DM_DISPLAY, CAT_DM_STYLE, CAT_SLEEP};
    }

    static String categoryLabel(int id) {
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

    /** 子面板标题统一为「播放设置 · 分类标签」 */
    static String panelTitle(int id) {
        return "播放设置 · " + categoryLabel(id);
    }

    static int indexOfCategory(int[] ids, int categoryId) {
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == categoryId) return i;
        }
        return 0;
    }
}
