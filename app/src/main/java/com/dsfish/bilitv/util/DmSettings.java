package com.dsfish.bilitv.util;

/**
 * 弹幕设置（全局，跨播放记住）。
 * 主页「设置」和播放中菜单键面板改的是同一份数据。
 */
public class DmSettings {

    private static final String K_ON = "dm_on";
    private static final String K_SIZE = "dm_size";
    /** 临时测试包曾用过的「默认 30sp」迁移标记，仅用于把它自动迁出的 30sp 收回新默认「小」 */
    private static final String K_SIZE_DEFAULT_30_LEGACY = "dm_size_default_30";
    private static final String K_SIZE_DEFAULT_18 = "dm_size_default_18";
    private static final String K_ALPHA = "dm_alpha";
    /** 透明度默认值改为 40% 的一次性迁移标记 */
    private static final String K_ALPHA_DEFAULT_40 = "dm_alpha_default_40";
    private static final String K_MAX = "dm_max";

    /** 字号候选（sp） */
    public static final int[] SIZES = {14, 18, 22, 26, 30};
    public static final String[] SIZE_NAMES = {"超小（14）", "小（18，默认）", "标准（22）", "大（26）", "特大（30）"};
    /** 透明度候选（百分比） */
    public static final int[] ALPHAS = {100, 80, 60, 40, 20};
    public static final String[] ALPHA_NAMES = {"100%（不透明）", "80%", "60%", "40%（默认）", "20%"};
    /** 同屏条数上限候选 */
    public static final int[] MAXES = {3, 5, 10, 15, 20};
    public static final String[] MAX_NAMES = {"3 条", "5 条", "10 条（默认）", "15 条", "20 条"};

    public static final String[] ON_NAMES = {"开启", "关闭"};

    public static final boolean DEF_ON = true;
    /** v4.7 起弹幕默认字号为「小」（18sp） */
    public static final int DEF_SIZE = 18;
    public static final int OLD_DEF_SIZE = 24;
    /** v4.7.1 起弹幕默认透明度为 40% */
    public static final int DEF_ALPHA = 40;
    public static final int OLD_DEF_ALPHA = 80;
    public static final int DEF_MAX = 10;

    public static boolean on() {
        return Sp.getBool(K_ON, DEF_ON);
    }

    public static int sizeSp() {
        // 一次性迁移到新默认「小（18sp）」：
        // - 没改过字号（未落盘或仍是旧默认 24sp）→ 18sp；
        // - 上一个 4.7 临时包把旧默认自动迁到过 30sp（dm_size_default_30=true 且值为 30）→ 收回 18sp；
        // - 手动选过的其它档位交给下方档位归一处理（旧档位 16 / 24 / 36 就近映射到 14 / 22 / 30）。
        if (!Sp.getBool(K_SIZE_DEFAULT_18, false)) {
            long stored = Sp.getLong(K_SIZE, -1);
            boolean migrate = stored < 0 || stored == OLD_DEF_SIZE
                    || (stored == 30 && Sp.getBool(K_SIZE_DEFAULT_30_LEGACY, false));
            if (migrate) {
                Sp.putLong(K_SIZE, DEF_SIZE);
            }
            Sp.putBool(K_SIZE_DEFAULT_18, true);
        }
        int stored = (int) Sp.getLong(K_SIZE, DEF_SIZE);
        // 档位调整后（14 / 18 / 22 / 26 / 30），把旧版遗留的非当前档位就近归一，并写回避免下次再算
        int normalized = nearestSize(stored);
        if (normalized != stored) {
            Sp.putLong(K_SIZE, normalized);
        }
        return normalized;
    }

    /** 把旧版持久化的字号就近映射到当前档位（等距时取较小档位） */
    static int nearestSize(int sp) {
        int best = SIZES[0];
        int bestDiff = Math.abs(sp - best);
        for (int i = 1; i < SIZES.length; i++) {
            int diff = Math.abs(sp - SIZES[i]);
            if (diff < bestDiff) {
                best = SIZES[i];
                bestDiff = diff;
            }
        }
        return best;
    }

    public static int alpha() {
        // 一次性迁移到新默认 40%：没改过（未落盘）或仍是旧默认 80% 的迁到 40%；
        // 用户手动选过的其它档位保持不变；迁移后再手动选回 80% 不会被再次覆盖。
        if (!Sp.getBool(K_ALPHA_DEFAULT_40, false)) {
            long stored = Sp.getLong(K_ALPHA, -1);
            if (stored < 0 || stored == OLD_DEF_ALPHA) {
                Sp.putLong(K_ALPHA, DEF_ALPHA);
            }
            Sp.putBool(K_ALPHA_DEFAULT_40, true);
        }
        return (int) Sp.getLong(K_ALPHA, DEF_ALPHA);
    }

    public static int max() {
        int m = (int) Sp.getLong(K_MAX, DEF_MAX);
        return m <= 0 ? DEF_MAX : m;
    }

    public static int sizeIndex() {
        return indexOf(SIZES, sizeSp());
    }

    public static int alphaIndex() {
        return indexOf(ALPHAS, alpha());
    }

    public static int maxIndex() {
        return indexOf(MAXES, max());
    }

    public static int onIndex() {
        return on() ? 0 : 1;
    }

    private static int indexOf(int[] arr, int v) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == v) return i;
        }
        return 0;
    }

    /** 一次性保存四项（下标来自 OptionPanel 的选中项） */
    public static void save(int onIdx, int sizeIdx, int alphaIdx, int maxIdx) {
        Sp.putBool(K_ON, onIdx == 0);
        Sp.putLong(K_SIZE, SIZES[clamp(sizeIdx, SIZES.length)]);
        Sp.putBool(K_SIZE_DEFAULT_18, true);
        Sp.putLong(K_ALPHA, ALPHAS[clamp(alphaIdx, ALPHAS.length)]);
        Sp.putBool(K_ALPHA_DEFAULT_40, true);
        Sp.putLong(K_MAX, MAXES[clamp(maxIdx, MAXES.length)]);
    }

    private static int clamp(int idx, int len) {
        if (idx < 0) return 0;
        return idx >= len ? len - 1 : idx;
    }

    /** 一句话摘要，给 HUD 用 */
    public static String summary() {
        if (!on()) return "弹幕关闭";
        return "弹幕 " + sizeSp() + "sp · 透明度 " + alpha() + "% · 上限 " + max() + " 条";
    }
}
