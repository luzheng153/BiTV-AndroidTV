package com.dsfish.bilitv.util;

/**
 * 睡眠定时持久化与纯逻辑计算。
 * 存的是墙钟截止时间戳（System.currentTimeMillis()），因此跨切集、跨 Activity 重建甚至进程重启都继续计时。
 * 从首页「播放」设置里选档位时只保存待生效分钟数（pendingMinutes），进入播放器才真正写入截止时间起算；
 * 在播放器内设置则立即起算。
 */
public final class SleepTimerSettings {

    public static final int[] MINUTES = {0, 15, 30, 45, 60, 90};
    public static final String[] NAMES = {
            "关闭（不定时）", "15 分钟", "30 分钟", "45 分钟", "60 分钟", "90 分钟"
    };

    private static final String K_DEADLINE_MS = "sleep_timer_deadline_ms";
    private static final String K_MINUTES = "sleep_timer_minutes";
    private static final String K_PENDING_MINUTES = "sleep_timer_pending_minutes";
    /** 防御脏数据：正常最长 90 分钟，超过 24 小时的截止时间视为异常直接清掉 */
    private static final long MAX_VALID_AHEAD_MS = 24L * 60 * 60 * 1000;

    private SleepTimerSettings() {
    }

    public static int minutesAt(int index) {
        if (index < 0 || index >= MINUTES.length) return 0;
        return MINUTES[index];
    }

    /** 当前有效定时（或待生效定时）对应的档位下标；无定时或已过期返回 0（关闭）。 */
    public static int index() {
        return indexAt(System.currentTimeMillis());
    }

    static int indexAt(long nowMs) {
        int pending = pendingMinutes();
        if (pending > 0) {
            for (int i = 1; i < MINUTES.length; i++) {
                if (MINUTES[i] == pending) return i;
            }
        }
        long d = deadlineMsAt(nowMs);
        // 已到期但未由播放器清理的残留定时（例如后台到点后未回播放页）一律视为关闭
        if (d <= 0 || nowMs >= d) return 0;
        long saved = Sp.getLong(K_MINUTES, 0L);
        for (int i = 1; i < MINUTES.length; i++) {
            if (MINUTES[i] == saved) return i;
        }
        // 有活跃截止时间但档位字段缺失（如外部写入）：给一个非 0 档，保证用户选「关闭」时一定判定为档位变化而取消
        return 1;
    }

    /**
     * 当前有效截止时间戳；无定时或数据异常返回 0。
     * 注意：到点当刻（now >= d）仍返回 d，供 SleepTimerController 判断到期并执行退出动作；不在此处清盘。
     */
    public static long deadlineMs() {
        return deadlineMsAt(System.currentTimeMillis());
    }

    /** 校验必须使用与调用方相同的 nowMs 基准，不能把 fake now 和真实墙钟混着比。 */
    static long deadlineMsAt(long nowMs) {
        long d = Sp.getLong(K_DEADLINE_MS, 0L);
        if (d <= 0) return 0L;
        if (d - nowMs > MAX_VALID_AHEAD_MS) {
            clear();
            return 0L;
        }
        return d;
    }

    /** 纯数据版截止时间读取（供传 nowMs 的单测与内部判断复用，不触发脏数据清理写盘）。 */
    static long rawDeadlineMs() {
        long d = Sp.getLong(K_DEADLINE_MS, 0L);
        return d > 0 ? d : 0L;
    }

    /** 立即起算倒计时（播放器内设置面板使用）；minutes<=0 同时清除待生效档位。 */
    public static void scheduleMinutes(int minutes, long nowMs) {
        if (minutes <= 0) {
            clear();
            return;
        }
        Sp.putLong(K_PENDING_MINUTES, 0L);
        Sp.putLong(K_DEADLINE_MS, nowMs + minutes * 60_000L);
        Sp.putLong(K_MINUTES, minutes);
    }

    /**
     * 首页设置专用：只记录档位，等用户真正进入播放器时再开始倒计时。
     * 同时清掉旧的活跃截止时间，避免旧定时在首页停留期间误触发或残留显示。
     */
    public static void scheduleOnPlayerEnter(int minutes) {
        clear();
        if (minutes > 0) {
            Sp.putLong(K_PENDING_MINUTES, minutes);
        }
    }

    /** 待生效的分钟数（0 表示无）。 */
    public static int pendingMinutes() {
        long v = Sp.getLong(K_PENDING_MINUTES, 0L);
        for (int i = 1; i < MINUTES.length; i++) {
            if (MINUTES[i] == v) return (int) v;
        }
        return 0;
    }

    /** 进入播放器时调用：若存在首页预设档位，立即转为以 nowMs 起算的正式定时并消费掉 pending。 */
    public static void applyPendingOnPlayerStart(long nowMs) {
        int pending = pendingMinutes();
        if (pending <= 0) return;
        Sp.putLong(K_PENDING_MINUTES, 0L);
        scheduleMinutes(pending, nowMs);
    }

    public static void clear() {
        Sp.putLong(K_DEADLINE_MS, 0L);
        Sp.putLong(K_MINUTES, 0L);
        Sp.putLong(K_PENDING_MINUTES, 0L);
    }

    public static boolean isExpired(long nowMs) {
        long d = rawDeadlineMs();
        return d > 0 && nowMs >= d;
    }

    /** 剩余毫秒；无定时或已到期返回 0。 */
    public static long remainingMs(long nowMs) {
        long d = deadlineMsAt(nowMs);
        if (d <= 0) return 0L;
        return Math.max(0L, d - nowMs);
    }

    /** 给设置页说明用的剩余文案（向上取整分钟，不会出现还剩 30 秒却显示剩余 0 分钟）。 */
    public static String remainingLabel(long nowMs) {
        long rem = remainingMs(nowMs);
        if (rem <= 0) return "";
        long mins = (rem + 59_999L) / 60_000L;
        return "剩余约 " + mins + " 分钟";
    }

    /**
     * 临结束提醒级别：2 = 10 秒提醒未发过且已进入最后 10 秒；1 = 1 分钟提醒未发过且已进入最后 1 分钟；0 = 不需要。
     * 纯函数，提醒标志由调用方维护，保证每轮定时每档只提醒一次。
     */
    public static int warningLevel(long remainingMs, boolean warned60, boolean warned10) {
        if (remainingMs <= 10_000L && !warned10) return 2;
        if (remainingMs <= 60_000L && !warned60) return 1;
        return 0;
    }
}
